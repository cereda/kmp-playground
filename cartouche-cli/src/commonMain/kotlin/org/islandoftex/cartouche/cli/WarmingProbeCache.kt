// SPDX-License-Identifier: BSD-3-Clause
@file:OptIn(kotlin.concurrent.atomics.ExperimentalAtomicApi::class)

package org.islandoftex.cartouche.cli

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.islandoftex.cartouche.cache.TreasureMapProbeCache
import org.islandoftex.cartouche.engine.EngineProbeCache
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.update

/**
 * A CLI-scoped probe cache decorator that prepares a cold cache and persists
 * probe stores on background workers.
 *
 * The first queued store starts [TreasureMapProbeCache.prepare] on
 * [Dispatchers.Default], overlapping cache-directory creation with engine
 * and Kpathsea processes. Reads while that preparation is in flight miss
 * instead of racing the new database. Stores are queued and written in order
 * once preparation completes, so later engine processes overlap the writes as
 * well. [flush] joins preparation and every draining pass before returning;
 * concurrent flushes and background drains share one writer lock so writes
 * never contend for the store's single-writer claim. [close] flushes, then
 * cancels the background scope so no worker outlives the owning invocation;
 * stores arriving after that point are written synchronously instead of being
 * queued.
 */
internal class WarmingProbeCache(
    private val delegate: EngineProbeCache,
    private val prepare: () -> Boolean,
) : EngineProbeCache {
    constructor(cache: TreasureMapProbeCache) : this(cache, cache::prepare)

    private val workerScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val warmup: Job =
        workerScope.launch(start = CoroutineStart.LAZY) {
            try {
                prepare()
            } catch (_: Exception) {
                // Cache preparation is best effort and never changes an inspection.
            }
        }
    private val warmupStarted = AtomicBoolean(false)
    private val drainScheduled = AtomicBoolean(false)
    private val closed = AtomicBoolean(false)
    private val drainMutex = Mutex()
    private val pending = AtomicReference<List<PendingProbeStore>>(emptyList())

    override fun load(
        key: String,
        environment: Map<String, String>,
    ): String? {
        if (warmupStarted.load() && !warmup.isCompleted) {
            return null
        }
        return try {
            delegate.load(key, environment)
        } catch (_: Exception) {
            null
        }
    }

    override fun store(
        key: String,
        value: String,
        files: List<String>,
        environment: Map<String, String>,
    ) {
        if (key.isBlank() || value.isBlank()) {
            return
        }
        startWarmup()
        val entry =
            PendingProbeStore(
                key = key,
                value = value,
                files = files.toList(),
                environment = environment.toMap(),
            )
        pending.update { current -> current + entry }
        if (closed.load()) {
            runBlocking { drainMutex.withLock { drainPending() } }
        } else {
            scheduleDrain()
        }
    }

    /** Waits for preparation and persists every queued probe store. */
    fun flush() {
        if (!warmupStarted.load() && pending.load().isEmpty()) {
            return
        }
        runBlocking {
            if (warmupStarted.load()) {
                warmup.join()
            }
            drainMutex.withLock { drainPending() }
        }
    }

    /**
     * Persists queued stores and releases the background scope.
     *
     * Subsequent stores are written synchronously, so a late write still lands
     * instead of being dropped with the cancelled scope. Closing is idempotent.
     */
    fun close() {
        if (closed.compareAndSet(false, true)) {
            flush()
            warmup.cancel()
            workerScope.cancel()
        }
    }

    private fun startWarmup() {
        if (warmupStarted.compareAndSet(false, true)) {
            warmup.start()
        }
    }

    private fun scheduleDrain() {
        if (closed.load()) {
            return
        }
        if (drainScheduled.compareAndSet(false, true)) {
            workerScope.launch {
                try {
                    if (warmupStarted.load()) {
                        warmup.join()
                    }
                    drainMutex.withLock { drainPending() }
                } finally {
                    drainScheduled.store(false)
                    if (pending.load().isNotEmpty()) {
                        scheduleDrain()
                    }
                }
            }
        }
    }

    private fun drainPending() {
        while (true) {
            val batch = pending.load()
            if (batch.isEmpty()) {
                return
            }
            if (pending.compareAndSet(batch, emptyList())) {
                batch.forEach(::persist)
            }
        }
    }

    private fun persist(entry: PendingProbeStore) {
        try {
            delegate.store(entry.key, entry.value, entry.files, entry.environment)
        } catch (_: Exception) {
            // Cache writes are best effort and never change an inspection.
        }
    }
}

private class PendingProbeStore(
    val key: String,
    val value: String,
    val files: List<String>,
    val environment: Map<String, String>,
)
