// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap

import org.islandoftex.treasuremap.internal.BlockCache
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * The in-memory LRU of decoded blocks: capacity is respected, hits and misses are counted, recency gives a block a second
 * chance, and oversize blocks are simply never cached.
 */
class BlockCacheTest {
    private fun block(fill: Int) = ByteArray(300) { fill.toByte() }

    @Test fun storesAndReturnsBlocksAndCountsHitsAndMisses() {
        val c = BlockCache(10_000)
        assertNull(c.get(1, 0))
        c.put(1, 0, block(7))
        assertContentEquals(block(7), c.get(1, 0))
        assertNull(c.get(2, 0)) // same block index, different table
        assertEquals(1, c.hits())
        assertEquals(2, c.misses())
    }

    @Test fun neverExceedsItsCapacity() {
        val c = BlockCache(1000) // room for three 300-byte blocks
        for (i in 0 until 50) c.put(1, i, block(i))
        val present = (0 until 50).count { c.get(1, it) != null }
        assertEquals(3, present)
        assertNotNull(c.get(1, 49)) // the newest survive
    }

    @Test fun aRecentlyUsedBlockGetsASecondChance() {
        val c = BlockCache(1000)
        c.put(1, 0, block(0))
        c.put(1, 1, block(1))
        c.put(1, 2, block(2)) // full: A, B, C
        c.get(1, 0) // A is used
        c.put(1, 3, block(3)) // D forces one eviction
        assertNotNull(c.get(1, 0), "the used block survives")
        assertNull(c.get(1, 1), "the oldest unused block is the one evicted")
        assertNotNull(c.get(1, 2))
        assertNotNull(c.get(1, 3))
    }

    @Test fun blocksLargerThanTheCacheAreSimplyNotCached() {
        val c = BlockCache(100)
        c.put(1, 0, ByteArray(500))
        assertNull(c.get(1, 0))
    }
}
