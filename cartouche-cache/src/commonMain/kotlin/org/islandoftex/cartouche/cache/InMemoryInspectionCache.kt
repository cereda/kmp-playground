// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cache

import org.islandoftex.cartouche.ControlSequence
import org.islandoftex.cartouche.QueryResult
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** The default time a memory-cached inspection answer is served. */
public val DEFAULT_TIME_TO_LIVE: Duration = 1.hours

/** The default byte budget for cached inspection answers. */
public const val DEFAULT_MAX_BYTES: Long = 64L * 1024 * 1024

/**
 * An in-memory [InspectionCache] with TTL and byte-budget eviction.
 *
 * @property timeToLive how long an answer is served.
 * @property maxBytes how many payload bytes the cache may retain.
 * @property timeSource the monotonic time source used for ages.
 */
public class InMemoryInspectionCache(
    public val timeToLive: Duration = DEFAULT_TIME_TO_LIVE,
    public val maxBytes: Long = DEFAULT_MAX_BYTES,
    private val timeSource: TimeSource = TimeSource.Monotonic,
) : InspectionCache {
    init {
        require(timeToLive > Duration.ZERO) {
            "The time to live is $timeToLive: it must be longer than nothing."
        }
        require(maxBytes > 0L) {
            "The budget is $maxBytes bytes: it must hold something."
        }
    }

    private class Entry(
        val result: QueryResult,
        val writtenAt: TimeMark,
        val names: Set<String>,
    )

    private val table = CacheTable<Entry>(maxBytes)

    override fun get(key: InspectionCacheKey): QueryResult? {
        val entry = table.get(key) ?: return null
        return if (entry.writtenAt.elapsedNow() >= timeToLive) {
            table.remove(key, entry)
            null
        } else {
            entry.result
        }
    }

    override fun put(
        key: InspectionCacheKey,
        result: QueryResult,
    ) {
        val bytes = encodeResult(result).size.toLong()
        if (bytes > maxBytes) {
            return
        }
        table.put(
            key,
            Entry(
                result = result,
                writtenAt = timeSource.markNow(),
                names = key.names(),
            ),
            bytes,
        )
        table.evict { entry -> entry.writtenAt.elapsedNow() >= timeToLive }
    }

    override fun contains(controlSequence: ControlSequence): Boolean {
        var contained = false
        table.forEach { _, entry ->
            if (
                !contained &&
                controlSequence.name in entry.names &&
                entry.writtenAt.elapsedNow() < timeToLive
            ) {
                contained = true
            }
        }
        return contained
    }

    override fun invalidate(controlSequence: ControlSequence): Int {
        val victims = mutableListOf<Pair<InspectionCacheKey, Entry>>()
        table.forEach { key, entry ->
            if (controlSequence.name in entry.names) {
                victims += key to entry
            }
        }
        var dropped = 0
        for ((key, entry) in victims) {
            if (table.remove(key, entry)) {
                dropped++
            }
        }
        return dropped
    }

    override fun invalidateAll() {
        table.clear()
    }

    override val size: Int
        get() {
            var count = 0
            table.forEach { _, entry ->
                if (entry.writtenAt.elapsedNow() < timeToLive) {
                    count++
                }
            }
            return count
        }
}
