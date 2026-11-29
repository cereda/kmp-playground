// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap.internal

import org.islandoftex.treasuremap.TreasureMapCorruptionException

/** Pure-Kotlin LZ4 block compression (standard LZ4 block format, greedy single-probe matcher). */
internal object Lz4 {
    private const val HASH_BITS = 13
    private const val MIN_MATCH = 4
    private const val MF_LIMIT = 12 // last match must start at least this far from the end
    private const val LAST_LITERALS = 5 // last bytes are always literals
    private const val MAX_OFFSET = 65535
    private const val REBASE_THRESHOLD = 1 shl 30
    private const val HASH_MULTIPLIER = -1640531535

    private fun read32(
        b: ByteArray,
        i: Int,
    ): Int =
        (b[i].toInt() and 0xFF) or ((b[i + 1].toInt() and 0xFF) shl 8) or
            ((b[i + 2].toInt() and 0xFF) shl 16) or ((b[i + 3].toInt() and 0xFF) shl 24)

    fun maxCompressedSize(n: Int) = n + n / 255 + 16

    /** One-shot compression (allocates). Table writers use a reusable [Compressor] instead. */
    fun compress(src: ByteArray): ByteArray {
        val dst = ByteArray(maxCompressedSize(src.size))
        val len = Compressor().compress(src, src.size, dst, 0)
        return dst.copyOf(len)
    }

    /**
     * A reusable compressor. One hash table serves every block, and a moving base offset stands in for clearing it, so
     * compressing a 4 KiB block no longer allocates and zeroes a 32 KiB table (that alone was more than half of the time).
     * It produces exactly the same bytes as a fresh table would. Not thread-safe: keep one per table writer.
     */
    class Compressor {
        private val table = IntArray(1 shl Lz4.HASH_BITS) // stores base + position + 1; anything below base + 1 is stale or empty
        private var base = 0

        /**
         * Compresses `src[0, n)` into [dst] starting at [dstOff] ([dst] needs [maxCompressedSize] bytes from there)
         * and returns the number of bytes written.
         */
        fun compress(
            src: ByteArray,
            n: Int,
            dst: ByteArray,
            dstOff: Int,
        ): Int {
            if (base > Lz4.REBASE_THRESHOLD) {
                table.fill(0)
                base = 0
            }
            val b = base
            base += n + 1 // positions stored for earlier blocks are now below b + 1, so they read as empty
            var op = dstOff
            var anchor = 0
            if (n > Lz4.MF_LIMIT) {
                val mfLimit = n - Lz4.MF_LIMIT
                val matchLimit = n - Lz4.LAST_LITERALS
                var ip = 0
                while (ip < mfLimit) {
                    val seq = Lz4.read32(src, ip)
                    val h = (seq * Lz4.HASH_MULTIPLIER) ushr (32 - Lz4.HASH_BITS)
                    val ref = table[h] - 1 - b
                    table[h] = b + ip + 1
                    if (ref >= 0 && ip - ref <= Lz4.MAX_OFFSET && Lz4.read32(src, ref) == seq) {
                        val mlen = Lz4.matchLength(src, ref, ip, matchLimit)
                        op = Lz4.emitLiterals(dst, op, src, anchor, ip - anchor, mlen - Lz4.MIN_MATCH)
                        op = Lz4.emitMatch(dst, op, ip - ref, mlen - Lz4.MIN_MATCH)
                        ip += mlen
                        anchor = ip
                    } else {
                        ip++
                    }
                }
            }
            // Trailing literals (a sequence with no match part).
            op = Lz4.emitLiterals(dst, op, src, anchor, n - anchor, 0)
            return op - dstOff
        }
    }

    /** Length of the match at [ip] against the earlier occurrence at [ref], starting from the [MIN_MATCH] bytes already known to agree. */
    private fun matchLength(
        src: ByteArray,
        ref: Int,
        ip: Int,
        matchLimit: Int,
    ): Int {
        var mlen = MIN_MATCH
        while (ip + mlen < matchLimit && src[ref + mlen] == src[ip + mlen]) mlen++
        return mlen
    }

    private fun writeLen(
        dst: ByteArray,
        start: Int,
        value: Int,
    ): Int {
        var op = start
        var r = value
        while (r >= 255) {
            dst[op++] = 255.toByte()
            r -= 255
        }
        dst[op++] = r.toByte()
        return op
    }

    /** Writes a token (literal count in the high nibble, match length minus [MIN_MATCH] in the low one) and the literals. */
    private fun emitLiterals(
        dst: ByteArray,
        start: Int,
        src: ByteArray,
        litStart: Int,
        lit: Int,
        ml: Int,
    ): Int {
        var op = start
        dst[op++] = ((minOf(lit, 15) shl 4) or minOf(ml, 15)).toByte()
        if (lit >= 15) op = writeLen(dst, op, lit - 15)
        src.copyInto(dst, op, litStart, litStart + lit)
        return op + lit
    }

    /** Writes the match part of a sequence: the 16-bit [offset], then the length extension when [ml] is 15 or more. */
    private fun emitMatch(
        dst: ByteArray,
        start: Int,
        offset: Int,
        ml: Int,
    ): Int {
        var op = start
        dst[op++] = (offset and 0xFF).toByte()
        dst[op++] = ((offset ushr 8) and 0xFF).toByte()
        if (ml >= 15) op = writeLen(dst, op, ml - 15)
        return op
    }

    fun decompress(
        src: ByteArray,
        srcOff: Int,
        srcLen: Int,
        rawLen: Int,
    ): ByteArray {
        try {
            return Decoder(src, srcOff, srcOff + srcLen, ByteArray(rawLen)).decode()
        } catch (e: IndexOutOfBoundsException) {
            throw TreasureMapCorruptionException("lz4: truncated input")
        }
    }

    /** Decoding state for one block: read position [ip] in the input, write position [op] in the output. */
    private class Decoder(
        private val src: ByteArray,
        private var ip: Int,
        private val end: Int,
        private val dst: ByteArray,
    ) {
        private var op = 0

        fun decode(): ByteArray {
            while (ip < end) {
                val token = src[ip++].toInt() and 0xFF
                copyLiterals(readLength(token ushr 4))
                if (ip >= end) break
                copyMatch(token and 15)
            }
            if (op != dst.size) throw TreasureMapCorruptionException("lz4: length mismatch")
            return dst
        }

        /** [initial] is a 4-bit field; 15 means that more length bytes follow, each added until one is below 255. */
        private fun readLength(initial: Int): Int {
            var len = initial
            if (len == 15) {
                var b: Int
                do {
                    b = src[ip++].toInt() and 0xFF
                    len += b
                } while (b == 255)
            }
            return len
        }

        private fun copyLiterals(lit: Int) {
            if (lit < 0 || op + lit > dst.size || ip + lit > end) throw TreasureMapCorruptionException("lz4: bad literal run")
            src.copyInto(dst, op, ip, ip + lit)
            ip += lit
            op += lit
        }

        private fun copyMatch(lengthField: Int) {
            val offset = (src[ip].toInt() and 0xFF) or ((src[ip + 1].toInt() and 0xFF) shl 8)
            ip += 2
            val ml = readLength(lengthField) + MIN_MATCH
            val from = op - offset
            val validSource = offset != 0 && from >= 0
            val validLength = ml >= 0 && op + ml <= dst.size
            if (!validSource || !validLength) throw TreasureMapCorruptionException("lz4: bad match")
            if (offset >= ml) {
                // ranges cannot overlap: bulk copy
                dst.copyInto(dst, op, from, from + ml)
            } else {
                // overlapping run: byte-wise forward copy
                for (i in 0 until ml) dst[op + i] = dst[from + i]
            }
            op += ml
        }
    }
}
