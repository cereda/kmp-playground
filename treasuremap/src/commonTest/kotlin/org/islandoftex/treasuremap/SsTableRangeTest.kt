// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap

import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import org.islandoftex.treasuremap.internal.SsTable
import org.islandoftex.treasuremap.internal.SsTableWriter
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A table knows its smallest and largest key; reads and scans use that to skip it. The boundaries must be exact. */
class SsTableRangeTest {
    private val fs = FakeFileSystem().also { it.createDirectories("/r".toPath()) }

    private fun key(i: Int) = "user:${i.toString().padStart(8, '0')}".encodeToByteArray()

    private fun write(
        from: Int,
        to: Int,
        step: Int = 1,
    ): SsTable {
        val path = "/r/t$from-$to-$step.sst".toPath()
        val w = SsTableWriter(fs, path, 256, 10, true, (to - from).toLong())
        var i = from
        while (i < to) {
            w.add(key(i), "v$i".encodeToByteArray())
            i += step
        }
        w.finish()
        return SsTable.load(fs, path, 1, 1, null)
    }

    @Test fun knowsItsSmallestAndLargestKey() {
        val t = write(100, 200)
        assertContentEquals(key(100), t.minKey)
        assertContentEquals(key(199), t.maxKey)
        t.close()
    }

    @Test fun aSingleKeyTableHasEqualBounds() {
        val t = write(7, 8)
        assertContentEquals(key(7), t.minKey)
        assertContentEquals(key(7), t.maxKey)
        assertEquals("v7", t.get(key(7))!!.value!!.decodeToString())
        assertNull(t.get(key(6)))
        assertNull(t.get(key(8)))
        t.close()
    }

    @Test fun getSkipsKeysOutsideItsRangeAndStillFindsEveryKeyInside() {
        val t = write(100, 200, 2) // the even keys 100..198
        for (i in 100 until 200) {
            val e = t.get(key(i))
            if (i % 2 == 0) assertEquals("v$i", e!!.value!!.decodeToString(), "key $i") else assertNull(e, "key $i is absent")
        }
        assertNull(t.get(key(99)))
        assertNull(t.get(key(200)))
        assertNull(t.get(key(0)))
        assertNull(t.get("zzz".encodeToByteArray()))
        assertNull(t.get(ByteArray(0)))
        t.close()
    }

    @Test fun overlapsIsExactAtTheBoundaries() {
        val t = write(100, 200) // keys 100..199
        assertTrue(t.overlaps(null, null))
        assertTrue(t.overlaps(key(199), null), "start equal to the largest key still includes it")
        assertFalse(t.overlaps(key(200), null))
        assertTrue(t.overlaps(null, key(101)), "the end is exclusive, key 100 is below it")
        assertFalse(t.overlaps(null, key(100)), "an end equal to the smallest key leaves nothing of the table")
        assertTrue(t.overlaps(key(150), key(151)))
        assertFalse(t.overlaps(key(0), key(50)))
        assertFalse(t.overlaps(key(300), key(400)))
        t.close()
    }

    @Test fun anIteratorPastTheLargestKeyIsEmptyAndOneBeforeTheSmallestIsComplete() {
        val t = write(100, 200)
        assertFalse(t.iterator(key(200)).valid)
        assertFalse(t.iterator("zzz".encodeToByteArray()).valid)
        val all = t.iterator(key(0))
        var n = 0
        while (all.valid) {
            n++
            all.next()
        }
        assertEquals(100, n)
        val last = t.iterator(key(199))
        assertTrue(last.valid)
        assertContentEquals(key(199), last.key)
        last.next()
        assertFalse(last.valid)
        t.close()
    }

    /**
     * The downward walk must be the upward one in reverse — across several blocks (256-byte blocks), with
     * bounds that do not name existing keys, and with every value.
     */
    @Test fun descendingIterationMirrorsTheAscendingOneWithinAndAcrossBlocks() {
        val t = write(100, 205, 3) // keys 100,103,...,202

        fun drain(
            ascending: Boolean,
            lo: Int?,
            hi: Int?,
        ): List<Pair<String, String>> {
            val i = t.iterator(lo?.let { key(it) }, hi?.let { key(it) }, !ascending)
            val out = ArrayList<Pair<String, String>>()
            while (i.valid) {
                out.add(i.key.decodeToString() to i.value!!.decodeToString())
                i.next()
            }
            return out
        }

        fun segment(
            lo: Int?,
            hi: Int?,
        ): List<Pair<String, String>> {
            fun first(v: String) = v.removePrefix("user:").toInt()
            val up = drain(ascending = true, lo = null, hi = null)
            return up.filter { (lo == null || first(it.first) >= lo) && (hi == null || first(it.first) < hi) }
        }

        assertEquals(segment(null, null).asReversed(), drain(false, null, null), "the whole table, downwards")
        assertEquals(segment(136, 167).asReversed(), drain(false, 136, 167), "a slice crossing block boundaries")
        assertEquals(segment(101, null).asReversed(), drain(false, 101, null), "lower bound that names no key")
        assertEquals(segment(null, 137).asReversed(), drain(false, null, 137), "upper bound that names no key")
        assertEquals(segment(165, null).asReversed(), drain(false, 165, null), "from the last key itself downwards")
        assertEquals(emptyList(), drain(false, 210, null), "below everything")
        assertEquals(emptyList(), drain(false, null, 100), "above everything")
        assertEquals(emptyList(), drain(false, 150, 150), "an empty range")
        t.close()
    }
}
