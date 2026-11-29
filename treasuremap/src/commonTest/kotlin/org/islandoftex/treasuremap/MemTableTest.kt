// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap

import org.islandoftex.treasuremap.internal.Entry
import org.islandoftex.treasuremap.internal.EntryIterator
import org.islandoftex.treasuremap.internal.MemTable
import org.islandoftex.treasuremap.internal.compareBytes
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The memtable's ordered core: sorted-map behavior under random inserts and overwrites, descending iteration that
 * mirrors the ascending one, immutable range copies, and exact search on long-shared-prefix and benchmark-shaped keys.
 */
class MemTableTest {
    private fun keys(
        it: EntryIterator,
        limit: Int = Int.MAX_VALUE,
    ): List<String> {
        val out = ArrayList<String>()
        while (it.valid && out.size < limit) {
            out.add(it.key.decodeToString())
            it.next()
        }
        return out
    }

    @Test fun behavesLikeASortedMapUnderRandomInsertsAndOverwrites() {
        val m = MemTable(1)
        val model = HashMap<String, ByteArray?>()
        val rnd = Random(3)
        repeat(30_000) {
            val k = "k${rnd.nextInt(4000).toString().padStart(5, '0')}"
            val v = if (rnd.nextInt(5) == 0) null else rnd.nextBytes(rnd.nextInt(0, 30)) // null = tombstone
            m.put(k.encodeToByteArray(), v)
            model[k] = v
        }
        val sorted = model.keys.sorted()

        assertEquals(model.size, m.size)
        assertEquals(model.entries.sumOf { Entry(it.key.encodeToByteArray(), it.value).weight.toLong() }, m.bytes, "byte accounting")

        // full ordered iteration, with values
        val it = m.iterator(null)
        val seen = ArrayList<String>()
        while (it.valid) {
            val k = it.key.decodeToString()
            seen.add(k)
            assertContentEquals(model[k], it.value, "value of $k")
            it.next()
        }
        assertEquals(sorted, seen)

        // point lookups, including absent keys
        for (k in sorted.take(300)) assertContentEquals(model[k], m.find(k.encodeToByteArray())!!.value)
        assertNull(m.find("absent".encodeToByteArray()))
        assertNull(m.find("k99999".encodeToByteArray()))

        // seeking: exact key and a key between two entries
        assertEquals(sorted.drop(1000).take(5), keys(m.iterator(sorted[1000].encodeToByteArray()), 5))
        val probe = sorted[500] + "~" // sorts after sorted[500] and before sorted[501]
        assertEquals(sorted.drop(501).take(3), keys(m.iterator(probe.encodeToByteArray()), 3))
        assertTrue(keys(m.iterator("zzz".encodeToByteArray())).isEmpty())
    }

    /** The descending walk must be exactly the ascending one in reverse — same keys, same values, same bounds. */
    @Test fun descendingIterationMirrorsTheAscendingOneUnderRandomInsertsAndOverwrites() {
        val m = MemTable(1)
        val rnd = Random(3)
        val model = HashMap<String, ByteArray?>()
        repeat(30_000) {
            val k = "k${rnd.nextInt(4000).toString().padStart(5, '0')}"
            val v = if (rnd.nextInt(5) == 0) null else rnd.nextBytes(rnd.nextInt(0, 30))
            m.put(k.encodeToByteArray(), v)
            model[k] = v
        }
        val sorted = model.keys.sorted()

        // the full walk, with values
        val it = m.iterator(null, null, true)
        val seen = ArrayList<String>()
        while (it.valid) {
            val k = it.key.decodeToString()
            seen.add(k)
            assertContentEquals(model[k], it.value, "value of $k")
            it.next()
        }
        assertEquals(sorted.asReversed(), seen)

        // a bounded slice [lo, hi) walked downwards is the same slice reversed
        val down = keys(m.iterator(sorted[1000].encodeToByteArray(), sorted[1500].encodeToByteArray(), true))
        assertEquals(sorted.slice(1000 until 1500).asReversed(), down)

        // lower bound only: the walk starts at the TOP of the whole keyspace and stops at (and above) the limit
        assertEquals(
            sorted.drop(1000).asReversed(),
            keys(m.iterator(sorted[1000].encodeToByteArray(), null, true)),
        )

        // ArrayRun (the immutable sorted copy a flush leaves behind) walks down the same way
        val run = m.copyRange(sorted[2000].encodeToByteArray(), sorted[2100].encodeToByteArray())
        val runDown = keys(run.iterator(null, null, true))
        assertEquals(sorted.slice(2000 until 2100).asReversed(), runDown)
        assertEquals(
            sorted.slice(2000 until 2099).asReversed(),
            keys(run.iterator(sorted[2000].encodeToByteArray(), sorted[2099].encodeToByteArray(), true)),
        )

        // nothing under the upper limit: the walk below the smallest two names nothing beyond them
        val under = sorted.takeWhile { it < "k00002" }.asReversed()
        assertEquals(under, keys(m.iterator(null, "k00002".encodeToByteArray(), true)))
    }

    @Test fun copyRangeIsAnImmutableSortedSlice() {
        val m = MemTable(1)
        for (i in 0 until 1000) m.put("k${i.toString().padStart(4, '0')}".encodeToByteArray(), byteArrayOf(i.toByte()))
        val slice = m.copyRange("k0100".encodeToByteArray(), "k0110".encodeToByteArray())
        assertEquals((100 until 110).map { "k${it.toString().padStart(4, '0')}" }, keys(slice.iterator(null)))
        assertEquals(10, slice.size)

        m.put("k0105".encodeToByteArray(), byteArrayOf(99)) // later writes do not disturb a copy
        m.put("k0105x".encodeToByteArray(), byteArrayOf(1))
        assertEquals(10, slice.size)
        assertContentEquals(byteArrayOf(105), slice.find("k0105".encodeToByteArray())!!.value)

        assertEquals(1001, m.copyRange(null, null).size) // 1000 original keys + the new "k0105x" (k0105 was overwritten, not added)
        assertEquals(0, m.copyRange("zzz".encodeToByteArray(), null).size)
    }

    @Test fun sequentialAndReverseInsertsStayOrdered() {
        for (reverse in listOf(false, true)) {
            val m = MemTable(1)
            val order = if (reverse) (4999 downTo 0) else (0 until 5000)
            for (i in order) m.put("k${i.toString().padStart(5, '0')}".encodeToByteArray(), byteArrayOf(1))
            assertEquals((0 until 5000).map { "k${it.toString().padStart(5, '0')}" }, keys(m.iterator(null)))
        }
    }

    /**
     * The search skips the prefix it already knows to be shared. That is only valid if the reasoning about the bounds is exactly
     * right, so hammer it with keys that are prefixes of each other, share long prefixes, and contain bytes above 0x7F (unsigned order).
     */
    @Test fun searchIsExactForKeysWithLongSharedPrefixesAndPrefixRelations() {
        val rnd = Random(11)
        val alphabet = byteArrayOf('a'.code.toByte(), 'b'.code.toByte(), 0x80.toByte(), 0xFF.toByte())

        fun randomKey(maxLen: Int) = ByteArray(rnd.nextInt(1, maxLen + 1)) { alphabet[rnd.nextInt(alphabet.size)] }
        repeat(30) { round ->
            val m = MemTable(1)
            val model = ArrayList<ByteArray>()
            repeat(1 + round * 120) {
                val k = randomKey(10)
                if (model.none { it.contentEquals(k) }) model.add(k)
                m.put(k, byteArrayOf(1)) // also overwrites: the key may already be there
            }
            model.sortWith { a, b -> compareBytes(a, b) }
            repeat(400) {
                val q = randomKey(12)
                val want = model.firstOrNull { compareBytes(it, q) >= 0 }
                val seek = m.iterator(q)
                assertContentEquals(want, if (seek.valid) seek.key else null, "first key >= the probe")
                assertContentEquals(want?.takeIf { w -> w.contentEquals(q) }, m.find(q)?.key, "exact lookup")
            }
            assertEquals(model.size, m.size)
        }
    }

    @Test fun searchIsExactForKeysShapedLikeTheBenchmarks() {
        val rnd = Random(4)
        val m = MemTable(1)
        val present = HashSet<String>()
        repeat(20_000) {
            val k =
                "user:" + rnd.nextInt(1_000_000).toString().padStart(10, '0')
            present.add(k)
            m.put(k.encodeToByteArray(), byteArrayOf(0))
        }
        val sorted = present.sorted()
        assertEquals(sorted.size, m.size)
        repeat(3_000) {
            val q = "user:" + rnd.nextInt(1_000_000).toString().padStart(10, '0')
            val want = sorted.firstOrNull { it >= q }
            val seek = m.iterator(q.encodeToByteArray())
            assertEquals(want, if (seek.valid) seek.key.decodeToString() else null)
        }
    }

    @Test fun ascendingAppendsMixedWithLowerInsertsAndOverwritesStayCompleteAndSorted() {
        val m = MemTable(1)
        val model = HashMap<String, ByteArray>()
        val rnd = Random(11)
        var next = 0
        repeat(20_000) {
            val k =
                if (rnd.nextInt(10) < 2) {
                    "k" + rnd.nextInt(next + 1).toString().padStart(7, '0') // at or below the newest key: insert or overwrite
                } else {
                    "k" + (next++).toString().padStart(7, '0') // a new largest key (the append path)
                }
            val v = rnd.nextBytes(rnd.nextInt(0, 20))
            m.put(k.encodeToByteArray(), v)
            model[k] = v
        }
        assertEquals(model.size, m.size)
        assertEquals(model.keys.sorted(), keys(m.iterator(null)))
        for ((k, v) in model) assertContentEquals(v, m.find(k.encodeToByteArray())!!.value, k)
    }

    @Test fun purelyAscendingInsertsThenALowerKeyThenMoreAscendingOnes() {
        val m = MemTable(1)
        for (i in 100 until 200) m.put("k$i".encodeToByteArray(), byteArrayOf(1))
        m.put("k050".encodeToByteArray(), byteArrayOf(2)) // below everything
        for (i in 200 until 300) m.put("k$i".encodeToByteArray(), byteArrayOf(3)) // appends continue after the out-of-order insert
        m.put("k299".encodeToByteArray(), byteArrayOf(4)) // overwrite of the largest key
        assertEquals(201, m.size)
        val all = keys(m.iterator(null))
        assertEquals(all.sorted(), all)
        assertContentEquals(byteArrayOf(4), m.find("k299".encodeToByteArray())!!.value)
        assertContentEquals(byteArrayOf(2), m.find("k050".encodeToByteArray())!!.value)
    }
}
