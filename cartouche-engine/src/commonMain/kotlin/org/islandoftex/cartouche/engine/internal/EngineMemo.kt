// SPDX-License-Identifier: BSD-3-Clause
@file:OptIn(kotlin.concurrent.atomics.ExperimentalAtomicApi::class)

package org.islandoftex.cartouche.engine.internal

import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.update

/**
 * A small thread-safe memo scoped to one engine backend instance.
 *
 * The cached values are immutable and deterministic for a single invocation.
 * Concurrent callers may compute the same missing value more than once, but
 * the published map always contains a complete value for every observed key.
 */
internal class EngineMemo<K : Any, V : Any> {
    private val values = AtomicReference<Map<K, V>>(emptyMap())

    /** Returns the memoized value for [key], computing it on a miss. */
    fun getOrCompute(
        key: K,
        compute: () -> V,
    ): V {
        val snapshot = values.load()
        snapshot[key]?.let { cached -> return cached }
        val computed = compute()
        values.update { current -> current + (key to computed) }
        return computed
    }
}
