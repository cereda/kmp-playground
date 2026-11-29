// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap.internal

import kotlin.random.Random

internal class Entry(
    val key: ByteArray,
    val value: ByteArray?,
) {
    /** Estimated heap cost, used to decide when to flush (includes skip-list node overhead). */
    val weight: Int get() = key.size + (value?.size ?: 0) + 64
}

/** A sorted, read-only-or-frozen collection of entries that can be looked up and iterated. */
internal interface SortedEntries {
    val size: Int
    val bytes: Long

    fun find(key: ByteArray): Entry?

    /**
     * Iterator over the entries. Ascending ([descending] = false): positioned at the first entry with key >= [start]
     * and stops at [endExclusive] (the caller's job: forward iterators ignore it). Descending: positioned at the
     * last entry with key < [endExclusive] (or the last entry overall) and the caller stops below [start]; the
     * bounds apply in either mode exactly as in the database's `scan`: keys in `[start, endExclusive)` are reachable.
     */
    fun iterator(
        start: ByteArray?,
        endExclusive: ByteArray? = null,
        descending: Boolean = false,
    ): EntryIterator
}

/**
 * The write buffer: a skip list, so inserting in any key order costs O(log n) (the sorted array it replaces
 * shifted half of its entries on every random insert).
 *
 * Not thread-safe: the database mutates the active table only under its state lock, and iterates or reads it only
 * under that lock (readers use [copyRange]); frozen tables are never mutated again, so they can be read freely.
 */
internal class MemTable(
    val walId: Long,
) : SortedEntries {
    private class Node(
        var entry: Entry,
        height: Int,
    ) {
        val key: ByteArray = entry.key // kept here too: one pointer less to chase for every comparison of a search
        val next = arrayOfNulls<Node>(height)
    }

    private val head = Node(Entry(EMPTY_BYTES, null), MAX_HEIGHT)
    private var height = 1

    // tails[i] = the last node of level i (head while the level is empty): where a key larger than everything so far is linked in.
    private val tails = Array(MAX_HEIGHT) { head }
    private var count = 0
    private val rnd = Random(RANDOM_SEED)

    override var bytes = 0L
        private set
    override val size: Int get() = count

    private fun randomHeight(): Int {
        var h = 1
        while (h < MAX_HEIGHT && rnd.nextInt(4) == 0) h++
        return h
    }

    /**
     * First node with key >= [key]; when [prev] is given, fills it with the predecessor at every level.
     *
     * Keys usually share a long prefix (`user:0000...`), and every probe used to re-compare it from byte 0. Instead the search
     * remembers how much of [key] it shares with the current predecessor (`lcpX`) and with the closest larger key seen so far
     * (`lcpU`). Every key between those two shares at least `min(lcpX, lcpU)` bytes with [key], so each comparison starts there.
     *
     * All state is local: frozen memtables are searched by many readers at once, so nothing here may be a field.
     */
    private fun findGreaterOrEqual(
        key: ByteArray,
        prev: Array<Node?>?,
    ): Node? {
        var x = head
        var level = height - 1
        var lcpX = 0 // bytes shared by key and x.key
        var lcpU = 0 // bytes shared by key and the smallest larger key seen so far (0 while there is none)
        while (true) {
            val next = x.next[level]
            if (next != null) {
                val nk = next.key
                val n = minOf(nk.size, key.size)
                val i = sharedPrefixLength(nk, key, minOf(lcpX, lcpU), n) // both keys are known to agree up to the start index
                // Equal over the common length: the shorter key is the smaller.
                val c = if (i < n) (nk[i].toInt() and 0xFF) - (key[i].toInt() and 0xFF) else nk.size - key.size
                if (c < 0) {
                    x = next
                    lcpX = i
                    continue
                }
                lcpU = i
            }
            if (prev != null) prev[level] = x
            if (level == 0) return next
            level--
        }
    }

    /** The first index in `[from, limit)` at which [a] and [b] differ, or [limit] if they agree throughout. */
    private fun sharedPrefixLength(
        a: ByteArray,
        b: ByteArray,
        from: Int,
        limit: Int,
    ): Int {
        var i = from
        while (i < limit && a[i] == b[i]) i++
        return i
    }

    override fun find(key: ByteArray): Entry? {
        val n = findGreaterOrEqual(key, null)
        return if (n != null && compareBytes(n.key, key) == 0) n.entry else null
    }

    fun put(
        key: ByteArray,
        value: ByteArray?,
    ) {
        // Ascending keys (bulk loads, sequential ids) need no search at all: one comparison with the largest key so far.
        val last = tails[0]
        if (last !== head && compareBytes(last.key, key) < 0) {
            val e = Entry(key, value)
            val h = randomHeight()
            if (h > height) height = h // the levels above the old height are empty: their tail is head
            val node = Node(e, h)
            for (i in 0 until h) {
                tails[i].next[i] = node
                tails[i] = node
            }
            count++
            bytes += e.weight
            return
        }
        val prev = arrayOfNulls<Node>(MAX_HEIGHT)
        val n = findGreaterOrEqual(key, prev)
        val e = Entry(key, value)
        if (n != null && compareBytes(n.key, key) == 0) {
            bytes += e.weight - n.entry.weight
            n.entry = e
            return
        }
        val h = randomHeight()
        if (h > height) {
            for (i in height until h) prev[i] = head
            height = h
        }
        val node = Node(e, h)
        for (i in 0 until h) {
            val p = prev[i]!!
            node.next[i] = p.next[i]
            p.next[i] = node
            if (node.next[i] == null) tails[i] = node
        }
        count++
        bytes += e.weight
    }

    override fun iterator(
        start: ByteArray?,
        endExclusive: ByteArray?,
        descending: Boolean,
    ): EntryIterator =
        if (!descending) {
            Iter(if (start == null) head.next[0] else findGreaterOrEqual(start, null))
        } else {
            // tails[0] is always the largest key (kept current by every insert), so no synthetic +infinity key is needed
            DescendingIter(start, if (endExclusive == null) tails[0] else findLastLess(endExclusive))
        }

    private class Iter(
        private var node: Node?,
    ) : EntryIterator() {
        override val valid: Boolean get() = node != null
        override val key: ByteArray get() = node!!.entry.key
        override val value: ByteArray? get() = node!!.entry.value

        override fun next() {
            node = node!!.next[0]
        }
    }

    /** The last node with key < [key] — the mirror of [findGreaterOrEqual]: the predecessor walk of a descending scan. */
    private fun findLastLess(key: ByteArray): Node? {
        var x = head
        var level = height - 1
        while (true) {
            val next = x.next[level]
            if (next != null && compareBytes(next.key, key) < 0) {
                x = next
                continue // every node after `next` is larger: keep chasing this level
            }
            if (level == 0) return if (x === head) null else x // nothing between x and `next` can be < key any more
            level--
        }
    }

    /**
     * Walks the largest key downwards; [lowerLimit] is the range's start, and the walk stops before anything
     * below it — the same `[start, endExclusive)` bounds as a forward scan (see [SortedEntries]).
     */
    private inner class DescendingIter(
        private val lowerLimit: ByteArray?,
        top: Node?,
    ) : EntryIterator() {
        private var node: Node? = top

        init {
            // before the range entirely? (the walk only goes DOWN from here, so the limit applies exactly once)
            if (node != null && lowerLimit != null && compareBytes(node!!.entry.key, lowerLimit) < 0) node = null
        }

        override val valid: Boolean
            get() = node != null && (lowerLimit == null || compareBytes(node!!.entry.key, lowerLimit) >= 0)

        override val key: ByteArray get() = node!!.entry.key

        override val value: ByteArray? get() = node!!.entry.value

        override fun next() {
            node = findLastLess(node!!.entry.key)
        }
    }

    /** Shallow, immutable copy of the entries in [start, end); entries themselves are immutable. */
    fun copyRange(
        start: ByteArray?,
        end: ByteArray?,
    ): SortedEntries {
        val out = ArrayList<Entry>()
        var n = if (start == null) head.next[0] else findGreaterOrEqual(start, null)
        while (n != null && (end == null || compareBytes(n.entry.key, end) < 0)) {
            out.add(n.entry)
            n = n.next[0]
        }
        return ArrayRun(out)
    }

    private companion object {
        const val RANDOM_SEED = 0x5EED
        const val MAX_HEIGHT = 12 // with p = 1/4 this comfortably covers millions of entries
    }
}

/** An immutable sorted array of entries (what [MemTable.copyRange] returns). */
internal class ArrayRun(
    private val list: List<Entry>,
) : SortedEntries {
    override val size: Int get() = list.size
    override val bytes: Long get() = 0L

    private fun lowerBound(key: ByteArray): Int {
        var lo = 0
        var hi = list.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (compareBytes(list[mid].key, key) < 0) lo = mid + 1 else hi = mid
        }
        return lo
    }

    override fun find(key: ByteArray): Entry? {
        val i = lowerBound(key)
        return if (i < list.size && compareBytes(list[i].key, key) == 0) list[i] else null
    }

    override fun iterator(
        start: ByteArray?,
        endExclusive: ByteArray?,
        descending: Boolean,
    ): EntryIterator =
        if (!descending) {
            RunIterator(list, if (start == null) 0 else lowerBound(start))
        } else {
            // i = last index with key < endExclusive; the walk steps down and never re-enters the upper part
            DescRunIterator(list, if (endExclusive == null) list.size - 1 else upperBound(endExclusive) - 1, start)
        }

    /** First index whose key >= [key] (the exclusive upper bound that [lowerBound] pairs with). */
    private fun upperBound(key: ByteArray): Int {
        var lo = 0
        var hi = list.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (compareBytes(list[mid].key, key) < 0) lo = mid + 1 else hi = mid
        }
        return lo
    }

    private class RunIterator(
        private val list: List<Entry>,
        private var i: Int,
    ) : EntryIterator() {
        override val valid: Boolean get() = i < list.size
        override val key: ByteArray get() = list[i].key
        override val value: ByteArray? get() = list[i].value

        override fun next() {
            i++
        }
    }

    private class DescRunIterator(
        private val list: List<Entry>,
        private var i: Int,
        private val lowerLimit: ByteArray?,
    ) : EntryIterator() {
        override val valid: Boolean get() = i >= 0 && (lowerLimit == null || compareBytes(list[i].key, lowerLimit) >= 0)

        override val key: ByteArray get() = list[i].key

        override val value: ByteArray? get() = list[i].value

        override fun next() {
            i--
        }
    }
}
