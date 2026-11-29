// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import okio.fakefilesystem.FakeFileSystem
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.minutes

/**
 * Reads skip tables whose key range cannot matter. This compares every get and a few hundred random scans with a plain map
 * over a database of many tables: first tables with disjoint ranges (keys written in order), then tables that overlap all of
 * them and hold overwrites and tombstones for keys inside older tables' ranges.
 */
class RangeSkippingTest {
    private val fs = SyncFileSystem(FakeFileSystem())

    private fun key(i: Int) = "k${i.toString().padStart(5, '0')}".encodeToByteArray()

    private suspend fun open() =
        treasureMap(Storage.directory(fs, "/rs")) {
            memTable = 64.mb
            blockBytes = 256
            // never merge: the thresholds stay far above any table count this test reaches, so the tables
            // stay exactly as flushed (the validation forces the lines to move together)
            compactionMinMerge = 1000
            compactionMaxMerge = 1000
            forceCompactionAt = 1001
            writeStallAt = 1002
        }

    private suspend fun verify(
        db: TreasureMapDb,
        model: Map<Int, String>,
        rnd: Random,
        where: String,
    ) {
        for (i in -20..830) {
            assertEquals(model[i], db.get(key(i))?.decodeToString(), "$where: get $i")
        }
        repeat(300) {
            val start = if (rnd.nextInt(6) == 0) null else rnd.nextInt(-30, 850)
            val end = if (rnd.nextInt(6) == 0) null else rnd.nextInt(-30, 850)
            val expected =
                model.keys.sorted().filter { (start == null || it >= start) && (end == null || it < end) }.map {
                    "k" +
                        it.toString().padStart(5, '0') +
                        "=" +
                        model[it]
                }
            val actual =
                db.scan(start?.let { key(it) }, end?.let { key(it) }).toList().map {
                    it.key.decodeToString() + "=" +
                        it.value.decodeToString()
                }
            assertEquals(expected, actual, "$where: scan [$start, $end)")
        }
    }

    @Test fun getsAndScansAgreeWithAModelAcrossDisjointAndOverlappingTables() =
        runTest(timeout = 5.minutes) {
            val rnd = Random(17)
            val model = HashMap<Int, String>()
            val db = open()

            // eight tables with disjoint ranges: keys 0..799 written in order, a chunk per table
            for (chunk in 0 until 8) {
                for (i in chunk * 100 until chunk * 100 + 100) {
                    db.put(key(i), "a$i".encodeToByteArray())
                    model[i] = "a$i"
                }
                db.flush()
            }
            // four tables that each span the whole range: overwrites and deletes of keys that live in older tables
            for (round in 0 until 4) {
                repeat(120) {
                    val i = rnd.nextInt(0, 800)
                    if (rnd.nextInt(3) ==
                        0
                    ) {
                        db.delete(key(i))
                        model.remove(i)
                    } else {
                        db.put(key(i), "b$round-$i".encodeToByteArray())
                        model[i] =
                            "b$round-$i"
                    }
                }
                db.flush()
            }
            assertEquals(12, db.stats().tables, "no compaction may have run: the tables stay as flushed")
            verify(db, model, rnd, "as flushed")
            db.close()

            val again = open()
            assertEquals(12, again.stats().tables)
            verify(again, model, rnd, "after reopen")
            assertNull(again.get(key(-5)))
            again.close()
        }
}
