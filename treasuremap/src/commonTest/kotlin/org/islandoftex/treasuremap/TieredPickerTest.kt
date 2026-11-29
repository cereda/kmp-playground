// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap

import kotlinx.coroutines.test.runTest
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The tiered picker's fallback: when too many tables pile up but no two ADJACENT tables share a size tier
 * (nothing for the tier-run finder to pick), the compaction takes the cheapest run of compactionMinMerge
 * tables instead, so a hostile size distribution cannot wedge the table count above the force line.
 */
class TieredPickerTest {
    private val fs = SyncFileSystem(FakeFileSystem())

    @Test fun tablesWithoutASharedAdjacentTierStillCompact() =
        runTest {
            val d =
                treasureMap(Storage.directory(fs, "/tiered-picker")) {
                    memTable = 1.mb
                    blockBytes = 512
                    forceCompactionAt = 3
                    compactionMinMerge = 2
                }
            // alternate small and large flushes: every adjacent pair straddles a tier boundary, so
            // pickByTier has no run to find and the too-many fallback must do the merging
            repeat(3) { wave ->
                repeat(30) { i -> d.put("small-$wave-$i".encodeToByteArray(), ByteArray(64)) }
                d.flush()
                repeat(30) { i -> d.put("large-$wave-$i".encodeToByteArray(), ByteArray(8192)) }
                d.flush()
            }
            // the final count proves the compactions ran (six flushes cannot survive the force line) and
            // settleCompactions proves they finished; the picker that did it is verified by coverage
            d.settleCompactions()
            assertTrue(d.stats().tables <= 3, "the count came back under the force line (was ${d.stats().tables})")
            assertTrue(d.stats().compactions > 0, "compactions ran")

            // the merges must have kept every record: both sizes and all three waves
            for (wave in 0..2) {
                for (i in 0 until 30) {
                    assertEquals(64, d.get("small-$wave-$i".encodeToByteArray())?.size, "small-$wave-$i survived")
                    assertEquals(8192, d.get("large-$wave-$i".encodeToByteArray())?.size, "large-$wave-$i survived")
                }
            }
            d.close()
        }
}
