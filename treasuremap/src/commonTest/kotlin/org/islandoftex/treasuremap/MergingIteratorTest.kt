// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap

import org.islandoftex.treasuremap.internal.ArrayRun
import org.islandoftex.treasuremap.internal.Entry
import org.islandoftex.treasuremap.internal.MergingIterator
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/** The merge picks the newest version of each key and drops the shadowed ones; tombstones (null values) pass through. */
class MergingIteratorTest {
    private fun child(entries: Map<String, String?>) =
        ArrayRun(
            entries.entries.sortedBy { it.key }.map { Entry(it.key.encodeToByteArray(), it.value?.encodeToByteArray()) },
        ).iterator(null)

    @Test fun newestChildWinsAndEveryKeyAppearsOnce() {
        val rnd = Random(21)
        repeat(300) { round ->
            val childCount = rnd.nextInt(1, 7)
            val maps =
                List(childCount) { c ->
                    val m = HashMap<String, String?>()
                    repeat(rnd.nextInt(0, 60)) {
                        val k = "k" + rnd.nextInt(80).toString().padStart(3, '0')
                        m[k] = if (rnd.nextInt(6) == 0) null else "c$c-$k"
                    }
                    m
                }
            // children are given newest first, so the lowest index wins
            val newestWins = HashMap<String, String?>()
            for (m in maps.asReversed()) newestWins.putAll(m)
            val expected = newestWins.entries.sortedBy { it.key }.map { it.key to it.value }
            val merged = MergingIterator(maps.map { child(it) })
            val actual = ArrayList<Pair<String, String?>>()
            while (merged.valid) {
                actual.add(merged.key.decodeToString() to merged.value?.decodeToString())
                merged.next()
            }
            assertEquals(expected, actual, "round $round with $childCount children")
        }
    }

    @Test fun emptyAndExhaustedChildrenAreHarmless() {
        val merged =
            MergingIterator(
                listOf(
                    child(emptyMap()),
                    child(mapOf("a" to "1")),
                    child(emptyMap()),
                    child(
                        mapOf(
                            "a" to "0",
                            "b" to "2",
                        ),
                    ),
                ),
            )
        val out = ArrayList<String>()
        while (merged.valid) {
            out.add(merged.key.decodeToString() + "=" + merged.value?.decodeToString())
            merged.next()
        }
        assertEquals(listOf("a=1", "b=2"), out)
    }
}
