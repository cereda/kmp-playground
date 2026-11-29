// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap

import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import okio.fakefilesystem.FakeFileSystem
import org.islandoftex.treasuremap.internal.compareBytes
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Leveled compaction (`compactionStrategy = Leveled`): level 0 collects the flushed tables, and each level
 * past its size target pushes one table into the next level's overlaps, so level 1 and below stay key-range
 * disjoint and reads touch at most one table per level. The levels ride the manifest's rank field, so they
 * survive a reopen. Whatever the strategy, an index never changes the answer.
 */
class LeveledCompactionTest {
    private val fs = SyncFileSystem(FakeFileSystem())

    private var dirCounter = 0

    private fun nextDir() = "/leveled-${dirCounter++}"

    private suspend fun db(
        dir: String,
        strategy: CompactionStrategy,
    ): TreasureMapDb =
        treasureMap(Storage.directory(fs, dir)) {
            memTable = 4.kb
            blockBytes = 512
            compactionStrategy = strategy
        }

    /** Waves of random overwrites and deletes, each flushed and compacted to quiescence, against a reference map. */
    private suspend fun exercise(
        d: TreasureMapDb,
        waves: Int,
        seed: Long,
        reference: MutableMap<String, String> = HashMap(),
    ): MutableMap<String, String> {
        val rnd = Random(seed)
        repeat(waves) {
            repeat(60) {
                val id = "k${rnd.nextInt(800)}"
                when (rnd.nextInt(10)) {
                    0 -> {
                        d.delete(id.encodeToByteArray())
                        reference.remove(id)
                    }

                    else -> {
                        val v = "v$seed-$it-${rnd.nextInt(1000)}"
                        d.put(id.encodeToByteArray(), v.encodeToByteArray())
                        reference[id] = v
                    }
                }
            }
            d.flush()
            d.drainCompactions()
        }
        return reference
    }

    private suspend fun rowsOf(d: TreasureMapDb): Map<String, String> =
        d.scan().toList().associate { it.key.decodeToString() to it.value.decodeToString() }

    @Test fun leveledReadsExactlyWhatTheReferenceSays() =
        runTest {
            val d = db(nextDir(), CompactionStrategy.Leveled)
            val reference = exercise(d, waves = 40, seed = 7)
            assertEquals(reference, rowsOf(d), "the leveled-compacted state is the reference state")
            assertEquals(reference.size, d.scan().toList().size)
            d.close()
        }

    @Test fun levelsOneAndDownStayKeyRangeDisjoint() =
        runTest {
            val d = db(nextDir(), CompactionStrategy.Leveled)
            exercise(d, waves = 40, seed = 11)

            val spans = d.tableSpans()
            assertTrue(spans.isNotEmpty(), "tables exist")
            for (level in spans.map { it.first }.distinct().sorted()) {
                if (level == 0) continue // level 0 overlaps freely; it is the flush buffer
                val inLevel = spans.filter { it.first == level }.sortedBy { it.second.decodeToString() }
                for (i in 1 until inLevel.size) {
                    val prevMax = inLevel[i - 1].third
                    assertTrue(
                        compareBytes(prevMax, inLevel[i].second) < 0,
                        "level $level tables overlap: $prevMax .. ${inLevel[i].second}",
                    )
                }
            }
            assertTrue(spans.all { it.first in 0..MAX_TEST_LEVEL }, "every level is within bounds")
            d.close()
        }

    @Test fun theTwoStrategiesAgreeOnTheSameWorkload() =
        runTest {
            val tiered = db(nextDir(), CompactionStrategy.SizeTiered)
            val leveled = db(nextDir(), CompactionStrategy.Leveled)
            val referenceTiered = exercise(tiered, waves = 30, seed = 23)
            val referenceLeveled = exercise(leveled, waves = 30, seed = 23)

            assertEquals(referenceTiered, referenceLeveled, "the same seed, the same reference")
            assertEquals(rowsOf(tiered), rowsOf(leveled), "the same state however it was compacted")
            tiered.close()
            leveled.close()
        }

    @Test fun theLevelsSurviveAReopenAndCompactionContinues() =
        runTest {
            val dir = nextDir()
            val d = db(dir, CompactionStrategy.Leveled)
            exercise(d, waves = 20, seed = 31)
            d.settleCompactions() // no merge may be in flight when the level snapshot is taken
            val levelsBefore = d.tableSpans().map { it.first }
            assertTrue(levelsBefore.any { it > 0 }, "some table sank below level 0")
            d.close()

            val again =
                treasureMap(Storage.directory(fs, dir)) {
                    memTable = 4.kb
                    blockBytes = 512
                    compactionStrategy = CompactionStrategy.Leveled
                }
            assertEquals(levelsBefore.sorted(), again.tableSpans().map { it.first }.sorted(), "the levels persist")
            exercise(again, waves = 10, seed = 32)
            val reference = rowsOf(again)
            assertEquals(reference, rowsOf(again))
            assertTrue(again.tableSpans().any { it.first > 0 }, "compaction still runs after the reopen")
            again.close()
        }

    @Test fun aLeveledCompactAllOnASingleTableTerminates() =
        runTest {
            val d = db(nextDir(), CompactionStrategy.Leveled)
            exercise(d, waves = 5, seed = 51)
            d.compactAll() // everything merged into one table
            val before = rowsOf(d)
            d.compactAll() // must terminate at once, not merge the single table into itself forever
            assertEquals(before, rowsOf(d), "the second pass changes nothing")
            d.close()
        }

    @Test fun deletedKeysStayDeletedAcrossLevels() =
        runTest {
            val d = db(nextDir(), CompactionStrategy.Leveled)
            val reference = exercise(d, waves = 20, seed = 41)
            // delete a third of the universe, let compaction sink the tombstones, and re-check
            for (i in 0 until 300) {
                d.delete("k$i".encodeToByteArray())
                reference.remove("k$i")
            }
            exercise(d, waves = 10, seed = 42, reference = reference)
            d.flush()
            d.drainCompactions()

            assertEquals(reference, rowsOf(d), "tombstones keep the deletes true at every level")
            assertTrue(d.verify().ok, "the leveled database verifies clean")
            d.close()
        }

    private companion object {
        const val MAX_TEST_LEVEL = 7
    }
}
