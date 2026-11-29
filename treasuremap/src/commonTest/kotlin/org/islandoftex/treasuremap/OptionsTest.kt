// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap

import kotlin.test.Test
import kotlin.test.assertFailsWith

/** Options that cannot work (a stall the compaction rules can never prevent, sizes below the format's floor) must fail the builder. */
class OptionsTest {
    private fun ok(block: TreasureMapOptions.() -> Unit) = TreasureMapOptions().apply(block).validate()

    @Test fun theDefaultsAreValid() {
        TreasureMapOptions().validate() // no exception
    }

    @Test fun thresholdsMustFireInTheRightOrder() {
        // compaction must be FORCED (below the stall line) before writers stall, or they stall forever
        assertFailsWith<IllegalArgumentException> {
            ok {
                writeStallAt = 40
                forceCompactionAt = 40
            }
        }
        assertFailsWith<IllegalArgumentException> {
            ok {
                writeStallAt = 10
                forceCompactionAt = 20
            }
        }
        // ... and the forced rule needs the merge size to be able to claim anything
        assertFailsWith<IllegalArgumentException> {
            ok {
                forceCompactionAt = 3
                compactionMinMerge = 4
            }
        }
        assertFailsWith<IllegalArgumentException> {
            ok {
                compactionMaxMerge = 3
                compactionMinMerge = 4
            }
        }
    }

    @Test fun sizesAndParallelismsHaveFloors() {
        assertFailsWith<IllegalArgumentException> { ok { memTableBytes = 512 } }
        assertFailsWith<IllegalArgumentException> { ok { blockBytes = 8 } }
        assertFailsWith<IllegalArgumentException> { ok { bloomBitsPerKey = 0 } }
        assertFailsWith<IllegalArgumentException> { ok { bloomBitsPerKey = 64 } }
        assertFailsWith<IllegalArgumentException> { ok { maxImmutableMemTables = 0 } }
        assertFailsWith<IllegalArgumentException> { ok { flushParallelism = 0 } }
        assertFailsWith<IllegalArgumentException> { ok { compactionParallelism = 0 } }
        assertFailsWith<IllegalArgumentException> { ok { compactionMinMerge = 1 } }
    }
}
