// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap

import org.islandoftex.treasuremap.internal.compareBytes
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

internal class ByteKey(
    val bytes: ByteArray,
) {
    override fun equals(other: Any?) = other is ByteKey && bytes.contentEquals(other.bytes)

    override fun hashCode() = bytes.contentHashCode()
}

/**
 * Handle of a running [TreasureMapDb.transaction]. It is also a coroutine context element: every
 * `db`/collection call made inside the transaction block automatically joins it, so you rarely
 * need to touch this object directly.
 */
public class Transaction internal constructor(
    internal val db: TreasureMapDb,
) : AbstractCoroutineContextElement(Key) {
    /** The coroutine-context key under which the running transaction is found. */
    public companion object Key : CoroutineContext.Key<Transaction>

    internal val staged = HashMap<ByteKey, ByteArray?>()

    /** Collections already synchronized with the catalog inside this transaction. */
    internal val initialized = HashSet<Any>()

    /** Callbacks that run after the OUTERMOST transaction committed (never on rollback). */
    internal val onCommit = ArrayList<() -> Unit>()

    internal fun stage(batch: WriteBatch) {
        for (op in batch.ops) staged[ByteKey(op.key)] = op.value
    }

    internal fun toBatch(): WriteBatch {
        val b = WriteBatch()
        for ((k, v) in staged) if (v == null) b.delete(k.bytes) else b.put(k.bytes, v)
        return b
    }
}

/** Merges committed rows (sorted) with a transaction's staged writes for a scan. */
internal fun mergeOverlay(
    base: List<KeyValue>,
    tx: Transaction,
    start: ByteArray?,
    end: ByteArray?,
): List<KeyValue> {
    val inRange =
        tx.staged.entries
            .filter { (k, _) ->
                (start == null || compareBytes(k.bytes, start) >= 0) && (end == null || compareBytes(k.bytes, end) < 0)
            }.sortedWith { a, b -> compareBytes(a.key.bytes, b.key.bytes) }
    val out = ArrayList<KeyValue>(base.size + inRange.size)
    var i = 0
    var j = 0
    while (i < base.size || j < inRange.size) {
        val c =
            when {
                i >= base.size -> 1
                j >= inRange.size -> -1
                else -> compareBytes(base[i].key, inRange[j].key.bytes)
            }
        if (c < 0) {
            out.add(base[i])
            i++
        } else {
            val e = inRange[j]
            if (c == 0) i++ // staged write shadows the committed row
            val v = e.value
            if (v != null) out.add(KeyValue(e.key.bytes, v))
            j++
        }
    }
    return out
}
