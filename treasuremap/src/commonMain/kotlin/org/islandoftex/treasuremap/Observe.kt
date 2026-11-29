// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap

import kotlinx.coroutines.channels.Channel
import org.islandoftex.treasuremap.internal.compareBytes

/** A half-open key range `[start, end)`; null bounds are open. */
internal class KeyRange(
    val start: ByteArray?,
    val end: ByteArray?,
) {
    fun contains(key: ByteArray): Boolean = (start == null || compareBytes(key, start) >= 0) && (end == null || compareBytes(key, end) < 0)
}

/**
 * A registered interest in some key ranges. Every commit that touches one of the ranges leaves a signal;
 * signals are conflated, because the observer re-reads the current state when it wakes up, so it can never
 * miss a change, only coalesce several into one re-read. A FEED observer carries [feed] instead: it
 * receives the commit's individual changes, ordered, and fails when its consumer falls behind.
 */
internal class Observer(
    val ranges: List<KeyRange>,
    val feed: Channel<Change>? = null,
) {
    val signal = Channel<Unit>(Channel.CONFLATED)

    fun matches(batch: WriteBatch): Boolean {
        for (op in batch.ops) for (r in ranges) if (r.contains(op.key)) return true
        return false
    }

    /** Whether [key] is inside any of this observer's ranges. */
    fun matches(key: ByteArray): Boolean {
        for (r in ranges) if (r.contains(key)) return true
        return false
    }
}

/** One committed change from [TreasureMapDb.changes]: [value] is null for a delete. */
public class Change(
    /** The raw key the change touched. */
    public val key: ByteArray,
    /** The committed value, or null when the change deleted the key. */
    public val value: ByteArray?,
    /** The commit's number (the same monotonic sequence [TreasureMapDb.sync] waits on), shared by every change of one commit. */
    public val commit: Long,
)
