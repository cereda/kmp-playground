// SPDX-License-Identifier: BSD-3-Clause
@file:OptIn(kotlin.concurrent.atomics.ExperimentalAtomicApi::class)

package org.islandoftex.cartouche.cache

import io.github.charlietap.cachemap.CacheMap
import io.github.charlietap.cachemap.cacheMapOf
import kotlin.concurrent.atomics.AtomicLong

internal class CacheTable<V>(
    private val maxBytes: Long,
) {
    private class Entry<V>(
        val value: V,
        val bytes: Long,
        val stamp: AtomicLong,
    )

    private val entries: CacheMap<InspectionCacheKey, Entry<V>> = cacheMapOf()
    private val sequence = AtomicLong(0L)

    fun put(
        key: InspectionCacheKey,
        value: V,
        bytes: Long,
    ) {
        entries.put(key, Entry(value, bytes, AtomicLong(sequence.addAndFetch(1L))))
    }

    fun get(key: InspectionCacheKey): V? {
        val entry = entries[key] ?: return null
        entry.stamp.store(sequence.addAndFetch(1L))
        return entry.value
    }

    fun remove(
        key: InspectionCacheKey,
        value: V,
    ): Boolean {
        val entry = entries[key] ?: return false
        return if (entry.value !== value) {
            false
        } else {
            entries.remove(key, entry)
        }
    }

    fun clear() {
        entries.clear()
    }

    val size: Int
        get() = entries.size

    val bytes: Long
        get() {
            var total = 0L
            entries.forEach { _, entry -> total += entry.bytes }
            return total
        }

    fun forEach(action: (InspectionCacheKey, V) -> Unit) {
        entries.forEach { key, entry -> action(key, entry.value) }
    }

    fun evict(doomed: (V) -> Boolean = { false }) {
        if (bytes <= maxBytes) {
            return
        }
        val held = mutableListOf<Pair<InspectionCacheKey, Entry<V>>>()
        entries.forEach { key, entry -> held += key to entry }
        val (dead, live) = held.partition { (_, entry) -> doomed(entry.value) }
        for ((key, entry) in dead) {
            remove(key, entry.value)
        }
        if (bytes <= maxBytes) {
            return
        }
        val target = maxBytes.lowWaterMark()
        val victims = mutableListOf<Pair<InspectionCacheKey, V>>()
        var freed = 0L
        val current = bytes
        for ((key, entry) in live.sortedBy { (_, entry) -> entry.stamp.load() }) {
            if (current - freed <= target) {
                break
            }
            victims += key to entry.value
            freed += entry.bytes
        }
        for ((key, value) in victims) {
            remove(key, value)
        }
    }
}

internal fun Long.lowWaterMark(): Long = this - this / LOW_WATER_MARK_DIVISOR

private const val LOW_WATER_MARK_DIVISOR: Long = 10L
