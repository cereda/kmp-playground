// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap.internal

import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized

/**
 * Thread-safe byte-capacity cache of decoded, checksum-verified blocks, with CLOCK ("second chance") eviction:
 * a hit just sets a flag (no re-ordering, no allocation), and eviction gives flagged entries one more round.
 * Split into independent shards (own lock) so concurrent readers rarely contend; tiny caches use one shard.
 */
internal class BlockCache(
    capacity: Long,
) {
    private class Key(
        val table: Long,
        val block: Int,
    ) {
        override fun equals(other: Any?): Boolean = other is Key && other.table == table && other.block == block

        override fun hashCode(): Int = mix(table, block)
    }

    private companion object {
        const val MIX_A = -7046029254386353131L
        const val MIX_B = -4658895280553007687L
        const val MIX_SHIFT = 29
        const val SHARDING_THRESHOLD = 2L * 1024 * 1024

        /** Table ids and block numbers are small and dense: 31*t+b would give thousands of keys the same hash (long bins in the map). */
        fun mix(
            table: Long,
            block: Int,
        ): Int {
            var h = table * MIX_A + block.toLong() * MIX_B
            h = h xor (h ushr 32)
            h *= MIX_A
            return (h xor (h ushr MIX_SHIFT)).toInt()
        }
    }

    private class Slot(
        val data: ByteArray,
    ) {
        var referenced = false
    }

    private class Shard(
        val capacity: Long,
    ) {
        val lock = SynchronizedObject()
        val map = LinkedHashMap<Key, Slot>() // insertion order = clock order
        var used = 0L
        var hits = 0L
        var misses = 0L
    }

    private val shardCount = if (capacity >= SHARDING_THRESHOLD) 8 else 1
    private val shards = Array(shardCount) { Shard(capacity / shardCount) }

    private fun shardOf(
        table: Long,
        block: Int,
    ): Shard = shards[((mix(table, block) ushr 16) and Int.MAX_VALUE) % shardCount] // other bits than the map uses, so shards fill evenly

    fun get(
        table: Long,
        block: Int,
    ): ByteArray? {
        val s = shardOf(table, block)
        return synchronized(s.lock) {
            val slot = s.map[Key(table, block)]
            if (slot == null) {
                s.misses++
                null
            } else {
                slot.referenced = true
                s.hits++
                slot.data
            }
        }
    }

    fun put(
        table: Long,
        block: Int,
        data: ByteArray,
    ) {
        val s = shardOf(table, block)
        if (data.size > s.capacity) return
        synchronized(s.lock) {
            val k = Key(table, block)
            if (s.map.containsKey(k)) return
            s.map[k] = Slot(data)
            s.used += data.size
            while (s.used > s.capacity && s.map.isNotEmpty()) {
                val iter = s.map.entries.iterator()
                val e = iter.next() // the oldest entry
                // Read the entry BEFORE removing it: off the JVM, a removed entry can no longer be read.
                val key = e.key
                val slot = e.value
                iter.remove()
                if (slot.referenced) {
                    slot.referenced = false // second chance: back to the end of the clock
                    s.map[key] = slot
                } else {
                    s.used -= slot.data.size
                }
            }
        }
    }

    fun hits(): Long = shards.sumOf { synchronized(it.lock) { it.hits } }

    fun misses(): Long = shards.sumOf { synchronized(it.lock) { it.misses } }
}
