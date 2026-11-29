// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap.internal

import org.islandoftex.treasuremap.TreasureMapCorruptionException

/**
 * A cache-line-blocked bloom filter: the filter is an array of 64-byte blocks (512 bits), a key's hash picks ONE block, and all of
 * the key's probes are bits inside that block. A lookup (or an insert while a table is written) therefore touches one cache line
 * instead of one random cache line per probe, which is most of what a standard filter costs on a large table. The price is a
 * slightly higher false-positive rate for the same size: about 0.95% against 0.83% at 10 bits per key.
 *
 * Layout on disk: `[format:1][probes k:1][blocks: n * 64 bytes]`.
 * For a 64-bit key hash `h`: block = `((h >>> 32) * n) >>> 32`; then, with `x = low 32 bits of h` as an Int, probe `i` is
 * `x *= 0x9e3779b9` followed by bit `x >>> 23` (its top 9 bits) of the block.
 */
internal class BloomFilter(
    private val blocks: ByteArray,
    private val k: Int,
) {
    private val numBlocks = blocks.size / BLOCK_BYTES

    fun mayContain(key: ByteArray): Boolean {
        val h = hash(key)
        val base = blockIndex(h, numBlocks) * BLOCK_BYTES
        var x = h.toInt()
        repeat(k) {
            x *= GOLDEN
            val bit = x ushr (32 - BLOCK_BITS_LOG2)
            if ((blocks[base + (bit ushr 3)].toInt() and (1 shl (bit and 7))) == 0) return false
        }
        return true
    }

    fun serialize(): ByteArray {
        val out = ByteArray(2 + blocks.size)
        out[0] = FORMAT.toByte()
        out[1] = k.toByte()
        blocks.copyInto(out, 2)
        return out
    }

    companion object {
        const val BLOCK_BYTES = 64
        const val BLOCK_BITS_LOG2 = 9
        const val FORMAT = 1
        const val GOLDEN = -1640531527 // 0x9e3779b9 as a signed Int
        private const val FNV_PRIME = 1099511628211L
        private const val MIX_SHIFT = 33
        private const val HEADER_BYTES = 2
        private const val MAX_PROBES = 16

        /** Which block a 64-bit hash selects, without a division. */
        fun blockIndex(
            h: Long,
            numBlocks: Int,
        ): Int = (((h ushr 32) * numBlocks) ushr 32).toInt()

        /** FNV-1a 64 followed by the murmur3 finalizer. */
        fun hash(key: ByteArray): Long {
            var h = 0xcbf29ce484222325UL.toLong()
            for (b in key) {
                h = h xor (b.toLong() and 0xFF)
                h *= FNV_PRIME
            }
            h = h xor (h ushr MIX_SHIFT)
            h *= 0xff51afd7ed558ccdUL.toLong()
            h = h xor (h ushr MIX_SHIFT)
            h *= 0xc4ceb9fe1a85ec53UL.toLong()
            h = h xor (h ushr MIX_SHIFT)
            return h
        }

        fun parse(b: ByteArray): BloomFilter {
            val valid = b.size >= HEADER_BYTES + BLOCK_BYTES && (b.size - HEADER_BYTES) % BLOCK_BYTES == 0 && hasValidHeader(b)
            if (!valid) throw TreasureMapCorruptionException("bad bloom filter (${b.size} bytes)")
            return BloomFilter(b.copyOfRange(HEADER_BYTES, b.size), b[1].toInt())
        }

        private fun hasValidHeader(b: ByteArray): Boolean = b[0].toInt() == FORMAT && b[1].toInt() in 1..MAX_PROBES
    }
}

/**
 * Builds a [BloomFilter] incrementally: each key sets its bits as it arrives, so building a table never needs to
 * remember per-key state (memory is the filter itself, ~[bitsPerKey] bits per key, however many keys are written).
 *
 * [expectedKeys] sizes the filter. It is an upper bound for the writer in question (the memtable's size for a flush,
 * the sum of the inputs' entry counts for a compaction). Too small raises the false-positive rate sharply (twice too
 * small is about 12% instead of 1%) but never loses a key.
 */
internal class BloomBuilder(
    expectedKeys: Long,
    bitsPerKey: Int,
) {
    private val blocks: ByteArray
    private val numBlocks: Int
    private val k = (bitsPerKey * LN2_APPROX).toInt().coerceIn(1, MAX_PROBES)

    init {
        val wanted = (expectedKeys * bitsPerKey + BITS_PER_BLOCK - 1) / BITS_PER_BLOCK
        numBlocks = wanted.coerceIn(1L, MAX_BLOCKS.toLong()).toInt()
        blocks = ByteArray(numBlocks * BloomFilter.BLOCK_BYTES)
    }

    fun add(hash: Long) {
        val base = BloomFilter.blockIndex(hash, numBlocks) * BloomFilter.BLOCK_BYTES
        var x = hash.toInt()
        repeat(k) {
            x *= BloomFilter.GOLDEN
            val bit = x ushr (32 - BloomFilter.BLOCK_BITS_LOG2)
            val j = base + (bit ushr 3)
            blocks[j] = (blocks[j].toInt() or (1 shl (bit and 7))).toByte()
        }
    }

    fun build(): BloomFilter = BloomFilter(blocks, k)

    private companion object {
        const val MAX_BLOCKS = 1 shl 24 // 1 GiB of filter: already covers ~800M keys at 10 bits/key
        const val LN2_APPROX = 0.69
        const val MAX_PROBES = 10
        const val BITS_PER_BLOCK = 512
    }
}
