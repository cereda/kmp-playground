// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap.internal

/** Forward iterator over sorted entries. A null [value] is a tombstone. */
internal abstract class EntryIterator {
    abstract val valid: Boolean
    abstract val key: ByteArray
    abstract val value: ByteArray?

    abstract fun next()
}

/**
 * K-way merge. [children] must be ordered newest-first: on equal keys the lowest index wins and
 * shadowed duplicates are skipped. Tombstones are passed through (callers decide).
 *
 * With [descending] the merge runs top-down (largest key first); every child must already descend
 * itself. Newest-first child order breaks ties in both directions.
 */
internal class MergingIterator(
    private val children: List<EntryIterator>,
    private val descending: Boolean = false,
) : EntryIterator() {
    private var cur = -1
    private val shadowed = IntArray(children.size) // children positioned on the same key as the winner (older, so shadowed)
    private var shadowedCount = 0

    init {
        pick()
    }

    private fun pick() {
        var best = -1
        shadowedCount = 0
        val towards = if (descending) -1 else 1 // the winning side of compareBytes
        for (i in children.indices) {
            val c = children[i]
            if (!c.valid) continue
            if (best < 0) {
                best = i
            } else {
                val cmp = compareBytes(c.key, children[best].key) * towards
                if (cmp < 0) {
                    best = i
                    shadowedCount = 0
                } else if (cmp == 0) {
                    shadowed[shadowedCount++] = i
                }
            }
        }
        cur = best
    }

    override val valid: Boolean get() = cur >= 0
    override val key: ByteArray get() = children[cur].key
    override val value: ByteArray? get() = children[cur].value

    override fun next() {
        // The winner and every older child that holds the same key move on together (a child never holds a key twice).
        children[cur].next()
        for (i in 0 until shadowedCount) children[shadowed[i]].next()
        pick()
    }
}
