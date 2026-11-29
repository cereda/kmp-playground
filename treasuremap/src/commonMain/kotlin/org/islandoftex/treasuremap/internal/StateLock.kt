// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap.internal

import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized

/**
 * A striped reader/writer lock for the database's in-memory state.
 *
 *  - [read] takes ONE stripe (chosen by the record's hash); it excludes writers but not readers on other stripes, so readers
 *    of different keys do not contend. Use it for anything that only looks at the state.
 *  - [write] takes EVERY stripe, in order; it excludes all readers and all other writers, exactly like a single lock.
 *    Use it for anything that changes the state.
 *
 * A single global monitor made parallel reads collapse on Kotlin/Native (8 readers were slower than 1).
 * Never call [read] or [write] from inside another [read]/[write] block.
 */
internal class StateLock(
    stripes: Int = 16,
) {
    private val locks = Array(stripes) { SynchronizedObject() }

    fun stripe(hash: Int): SynchronizedObject = locks[(hash and Int.MAX_VALUE) % locks.size]

    inline fun <T> read(
        hash: Int,
        block: () -> T,
    ): T = synchronized(stripe(hash)) { block() }

    fun <T> write(block: () -> T): T = lockFrom(0, block)

    private fun <T> lockFrom(
        i: Int,
        block: () -> T,
    ): T = if (i == locks.size) block() else synchronized(locks[i]) { lockFrom(i + 1, block) }
}
