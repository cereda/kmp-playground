// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap

import org.islandoftex.treasuremap.internal.BloomBuilder
import org.islandoftex.treasuremap.internal.BloomFilter
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * The SSTable bloom filters: a key that was added is never reported missing, the false-positive rate behaves as
 * configured, and mis-sized (over- or under-estimated) filters stay correct.
 */
class BloomFilterTest {
    private fun key(
        prefix: String,
        i: Int,
    ) = "$prefix-$i".encodeToByteArray()

    private fun build(
        n: Int,
        bitsPerKey: Int,
        expected: Long = n.toLong(),
    ): BloomFilter {
        val b = BloomBuilder(expected, bitsPerKey)
        for (i in 0 until n) b.add(BloomFilter.hash(key("in", i)))
        return b.build()
    }

    @Test fun neverReportsAMissingKeyForAKeyThatWasAdded() {
        val f = build(20_000, 10)
        for (i in 0 until 20_000) assertTrue(f.mayContain(key("in", i)), "false negative for $i")
    }

    @Test fun falsePositiveRateIsLowAtTenBitsPerKey() {
        val f = build(20_000, 10)
        var fp = 0
        val probes = 200_000
        for (i in 0 until probes) if (f.mayContain(key("out", i))) fp++
        // theory for the blocked layout: about 1% at 10 bits/key (0.83% for a standard filter); leave headroom so the test is never flaky
        assertTrue(fp < probes * 0.02, "false positive rate too high: $fp / $probes")
    }

    @Test fun moreBitsPerKeyMeansFewerFalsePositives() {
        fun rate(bitsPerKey: Int): Int {
            val f = build(20_000, bitsPerKey)
            var fp = 0
            for (i in 0 until 100_000) if (f.mayContain(key("out", i))) fp++
            return fp
        }
        assertTrue(rate(14) < rate(8), "14 bits per key must beat 8")
    }

    @Test fun anOverestimatedSizeStaysCorrect() {
        // compaction sizes the filter from the inputs' entry counts, which drop duplicates, so it is often too large
        val f = build(5_000, 10, expected = 50_000)
        for (i in 0 until 5_000) assertTrue(f.mayContain(key("in", i)))
    }

    @Test fun anUnderestimatedSizeNeverLosesKeys() {
        // only the false-positive rate may suffer
        val f = build(20_000, 10, expected = 1_000)
        for (i in 0 until 20_000) assertTrue(f.mayContain(key("in", i)))
    }

    @Test fun anEmptyFilterIsValid() {
        val f = BloomBuilder(0, 10).build()
        assertTrue(!f.mayContain(key("x", 1)), "an empty filter must answer no")
        assertTrue(f.serialize().isNotEmpty())
    }

    @Test fun survivesSerialization() {
        val f = BloomFilter.parse(build(10_000, 10).serialize())
        for (i in 0 until 10_000) assertTrue(f.mayContain(key("in", i)))
    }

    /**
     * The probes are part of the on-disk format, so pin them to the documented layout: the hash picks one 64-byte block,
     * `((h >>> 32) * blocks) >>> 32`, and the k probes are the top 9 bits of `x *= 0x9e3779b9` (x = low 32 bits of the hash)
     * inside that block.
     */
    @Test fun probesAreExactlyTheDocumentedBlockedLayout() {
        val rnd = Random(5)
        for (expectedKeys in longArrayOf(0, 1, 7, 100, 12_345, 1_000_003)) {
            for (bitsPerKey in intArrayOf(1, 4, 10, 14)) {
                val builder = BloomBuilder(expectedKeys, bitsPerKey)
                val hashes = LongArray(200) { rnd.nextLong() }
                for (h in hashes) builder.add(h)
                val serialized = builder.build().serialize()
                assertEquals(BloomFilter.FORMAT, serialized[0].toInt())
                val k = serialized[1].toInt()
                val blocks = serialized.copyOfRange(2, serialized.size)
                assertEquals(0, blocks.size % 64, "the filter is a whole number of 64-byte blocks")
                val n = blocks.size / 64
                val expected = ByteArray(blocks.size)
                for (h in hashes) {
                    val block = (((h ushr 32) * n) ushr 32).toInt()
                    var x = h.toInt()
                    repeat(k) {
                        x *= -1640531527 // 0x9e3779b9
                        val bit = x ushr 23
                        val at = block * 64 + (bit ushr 3)
                        expected[at] = (expected[at].toInt() or (1 shl (bit and 7))).toByte()
                    }
                }
                assertContentEquals(expected, blocks, "expectedKeys=$expectedKeys bitsPerKey=$bitsPerKey")
            }
        }
    }

    @Test fun aKeyOnlyEverTouchesOneBlock() {
        val rnd = Random(3)
        repeat(200) {
            val builder = BloomBuilder(10_000, 10)
            builder.add(rnd.nextLong())
            val serialized = builder.build().serialize()
            val blocks = serialized.copyOfRange(2, serialized.size)
            val touched = (0 until blocks.size / 64).count { b -> (0 until 64).any { blocks[b * 64 + it].toInt() != 0 } }
            assertEquals(1, touched, "all of a key's probes must land in one 64-byte block")
        }
    }

    @Test fun parseRejectsDamagedFilters() {
        val good = build(1_000, 10).serialize()
        assertFailsWith<TreasureMapCorruptionException> { BloomFilter.parse(ByteArray(10)) }
        assertFailsWith<TreasureMapCorruptionException> { BloomFilter.parse(good.copyOf().also { it[0] = 9 }) } // unknown format
        assertFailsWith<TreasureMapCorruptionException> { BloomFilter.parse(good.copyOf().also { it[1] = 0 }) } // no probes
        assertFailsWith<TreasureMapCorruptionException> { BloomFilter.parse(good.copyOfRange(0, good.size - 1)) } // not whole blocks
    }
}
