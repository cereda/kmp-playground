// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/**
 * Several frozen memtables are turned into tables at the same time but must still be published oldest first. If a newer
 * memtable's table ever ended up below an older one, an overwritten key would read as its older value, so these tests
 * overwrite the same keys over and over across hundreds of memtables and check that the newest value always wins, both
 * while the database runs and after a reopen (with and without a final flush).
 */
class ParallelFlushTest {
    private val fs = SyncFileSystem(FakeFileSystem())
    private val keys = 150
    private val generations = 60

    private fun key(i: Int) = "key-${i.toString().padStart(5, '0')}".encodeToByteArray()

    private suspend fun open(dir: String) =
        treasureMap(Storage.directory(fs, dir)) {
            memTable = 2.kb
            blockBytes = 256
            flushParallelism = 4
            maxImmutableMemTables = 8
            compactionMinMerge = 3
        }

    private suspend fun check(
        d: TreasureMapDb,
        where: String,
    ) {
        for (i in 0 until keys) assertEquals("g${generations - 1}-$i", d.get(key(i))?.decodeToString(), "$where: key $i")
        val all = d.scan().toList()
        assertEquals(keys, all.size, "$where: number of keys")
        for (kv in all) {
            val i =
                kv.key
                    .decodeToString()
                    .removePrefix("key-")
                    .toInt()
            assertEquals("g${generations - 1}-$i", kv.value.decodeToString(), "$where: scanned key $i")
        }
    }

    private suspend fun fill(d: TreasureMapDb) {
        repeat(generations) { gen -> for (i in 0 until keys) d.put(key(i), "g$gen-$i".encodeToByteArray()) }
    }

    @Test fun newestWritesWinWhenSeveralMemtablesAreFlushedAtOnce() =
        runTest(timeout = 5.minutes) {
            val d = open("/pf-flush")
            fill(d)
            check(d, "while running")
            d.flush()
            assertEquals(0, d.stats().immutableMemTables)
            assertTrue(d.stats().bytesFlushed > 0)
            check(d, "after flush")
            d.close()

            val again = open("/pf-flush")
            check(again, "after reopen")
            again.close()
        }

    @Test fun nothingIsLostWhenClosedWithoutAFinalFlush() =
        runTest(timeout = 5.minutes) {
            val d = open("/pf-noflush")
            fill(d)
            d.close() // frozen memtables may still be waiting; their write-ahead logs must bring everything back

            val again = open("/pf-noflush")
            check(again, "after reopen without flush")
            again.close()
        }

    @Test fun oneAtATimeGivesTheSameAnswers() =
        runTest(timeout = 5.minutes) {
            val d =
                treasureMap(Storage.directory(fs, "/pf-one")) {
                    memTable = 2.kb
                    blockBytes = 256
                    flushParallelism = 1
                    maxImmutableMemTables = 8
                    compactionMinMerge = 3
                }
            fill(d)
            d.flush()
            check(d, "flushParallelism = 1")
            d.close()
        }
}
