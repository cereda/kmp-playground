// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import okio.fakefilesystem.FakeFileSystem
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A descending scan must be exactly the ascending one walked the other way — through every storage tier, bounds, stages. */
class ReverseScanTest {
    private val fs = SyncFileSystem(FakeFileSystem())

    private suspend fun db() =
        treasureMap(Storage.directory(fs, "/r")) {
            memTable = 4.kb // many rotations: every tier mix the walkers can see
            blockBytes = 512 // small blocks: the downward walk crosses block boundaries constantly
        }

    private fun List<KeyValue>.asText(): List<Pair<String, String>> = map { it.key.decodeToString() to it.value.decodeToString() }

    @Test fun theWholeKeyspaceWalksDownThroughEveryTier() =
        runTest {
            val d = db()
            val rnd = Random(9)
            val live = HashMap<String, String>()

            suspend fun flip(
                k: String,
                del: Boolean,
            ) {
                if (del) {
                    d.delete(k.encodeToByteArray())
                    live.remove(k)
                } else {
                    val v = "v-$k"
                    d.put(k.encodeToByteArray(), v.encodeToByteArray())
                    live[k] = v
                }
            }

            fun model(
                lo: String?,
                hi: String?,
            ): List<Pair<String, String>> =
                live.entries
                    .map { it.key to it.value }
                    .filter { (lo == null || it.first >= lo) && (hi == null || it.first < hi) }
                    .sortedBy { it.first }

            suspend fun check(
                label: String,
                lo: String?,
                hi: String?,
            ) {
                val s = lo?.encodeToByteArray()
                val e = hi?.encodeToByteArray()
                val down = d.scan(s, e, true).toList().asText()
                assertEquals(model(lo, hi).asReversed(), down, "$label [$lo,$hi) downwards")
                assertTrue(
                    down.zipWithNext().all { (a, b) -> a.first > b.first },
                    "$label: the downward walk must be strictly downward",
                )
            }

            // 1) everything in memory
            repeat(250) { flip("k${rnd.nextInt(400).toString().padStart(4, '0')}", rnd.nextInt(6) == 0) }
            check("memtable", null, null)
            check("memtable", "k0107", null)
            check("memtable", null, "k0311")
            check("memtable", "k0107", "k0311")

            // 2) tables, then a second tier, then compaction (a fresh descending merge of what survived)
            d.flush()
            repeat(80) { flip("k${rnd.nextInt(400).toString().padStart(4, '0')}", rnd.nextInt(6) == 0) }
            check("mem+tables", null, null)
            d.flush()
            check("tables", null, null)
            check("tables", "k0219", "k0389")
            d.compactAll()
            check("compacted", null, null)
            check("compacted", "k0053", "k0141")

            // 3) a frozen view walks down and stays frozen
            val before = d.scan(null, null).toList().asText()
            d.withSnapshot { snap ->
                assertEquals(
                    before.asReversed(),
                    snap.scan(null, null, true).toList().asText(),
                    "the snapshot's downward walk",
                )
                d.put("k0001".encodeToByteArray(), "post".encodeToByteArray()) // a write after the snapshot stays invisible...
                assertTrue(snap.scan().toList().none { it.key.decodeToString() == "k0001" }, "...or it does not")
            }
            d.close()
        }

    @Test fun aTransactionSeesItsStagedWritesBackwardsToo() =
        runTest {
            val d = db()
            repeat(60) { d.put("k${it.toString().padStart(4, '0')}".encodeToByteArray(), "v$it".encodeToByteArray()) }
            d.flush()

            d.transaction {
                repeat(10) { d.delete("k${(3 * it).toString().padStart(4, '0')}".encodeToByteArray()) } // tombstones staged
                d.put("k0075".encodeToByteArray(), "v75".encodeToByteArray())
                d.put("k0071".encodeToByteArray(), "v71".encodeToByteArray())
                // the transactional scan sees staged tombstones and puts — downwards as well
                val down = d.scan(null, null, true).toList().map { it.key.decodeToString() }
                val expected = d.scan(null, null).toList().map { it.key.decodeToString() }
                assertEquals(expected.asReversed(), down, "the downward transactional overlay is the upward one reversed")
                assertTrue(!down.contains("k0003") && down.contains("k0075"), "staged changes are inside: $down")

                // ... and bounded, where staged tombstones shape the reversed walk too
                val bounded =
                    d
                        .scan(
                            "k0000".encodeToByteArray(),
                            "k0011".encodeToByteArray(),
                            true,
                        ).toList()
                        .map { it.key.decodeToString() }
                assertEquals(listOf("k0010", "k0008", "k0007", "k0005", "k0004", "k0002", "k0001"), bounded)
            }

            // after the commit, the committed scanner agrees
            val committed = d.scan(null, null, true).toList().map { it.key.decodeToString() }
            assertTrue(committed.zipWithNext().all { (a, b) -> a > b }, "not strictly downward: $committed")
            d.close()
        }
}
