// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cli

import org.islandoftex.cartouche.engine.EngineProbeCache
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ProbeWarmupTest {
    private class RecordingProbeCache : EngineProbeCache {
        val loads = mutableListOf<Pair<String, Map<String, String>>>()
        val stores = mutableListOf<StoredCall>()

        override fun load(
            key: String,
            environment: Map<String, String>,
        ): String? {
            loads += key to environment
            return null
        }

        override fun store(
            key: String,
            value: String,
            files: List<String>,
            environment: Map<String, String>,
        ) {
            stores += StoredCall(key, value, files, environment)
        }
    }

    private data class StoredCall(
        val key: String,
        val value: String,
        val files: List<String>,
        val environment: Map<String, String>,
    )

    @Test
    fun `stores persist after preparation finishes and flush is idempotent`() {
        val delegate = RecordingProbeCache()
        var prepared = 0
        val cache =
            WarmingProbeCache(delegate) {
                prepared += 1
                true
            }
        val environment = mapOf("PATH" to "/bin")

        cache.store("first", "one", listOf("/a"), environment)
        cache.store("second", "two", listOf("/b"), environment)
        cache.store("second", "three", listOf("/b"), environment)
        cache.flush()

        assertEquals(1, prepared)
        assertEquals(
            listOf(
                StoredCall("first", "one", listOf("/a"), environment),
                StoredCall("second", "two", listOf("/b"), environment),
                StoredCall("second", "three", listOf("/b"), environment),
            ),
            delegate.stores,
        )
        cache.flush()
        assertEquals(3, delegate.stores.size)
    }

    @Test
    fun `close drains queued stores and writes later stores synchronously`() {
        val delegate = RecordingProbeCache()
        val cache = WarmingProbeCache(delegate) { true }
        val environment = mapOf("PATH" to "/bin")

        cache.store("queued", "one", listOf("/a"), environment)
        cache.close()
        cache.store("late", "two", listOf("/b"), environment)
        cache.close()
        cache.flush()

        assertEquals(
            listOf(
                StoredCall("queued", "one", listOf("/a"), environment),
                StoredCall("late", "two", listOf("/b"), environment),
            ),
            delegate.stores,
        )
    }

    @Test
    fun `loads after close delegate directly`() {
        val delegate = RecordingProbeCache()
        val cache = WarmingProbeCache(delegate) { true }
        cache.store("key", "value", listOf("/a"), emptyMap())
        cache.close()

        assertNull(cache.load("again", mapOf("PATH" to "/bin")))

        assertEquals(listOf("again" to mapOf("PATH" to "/bin")), delegate.loads)
    }

    @Test
    fun `blank keys and values neither start preparation nor store`() {
        val delegate = RecordingProbeCache()
        var prepared = 0
        val cache =
            WarmingProbeCache(delegate) {
                prepared += 1
                true
            }

        cache.store(" ", "value", listOf("/a"), emptyMap())
        cache.store("key", " ", listOf("/a"), emptyMap())
        cache.flush()

        assertEquals(0, prepared)
        assertTrue(delegate.stores.isEmpty())
    }

    @Test
    fun `loads delegate directly before preparation starts`() {
        val delegate = RecordingProbeCache()
        val cache = WarmingProbeCache(delegate) { true }
        val environment = mapOf("PATH" to "/bin")

        assertNull(cache.load("key", environment))

        assertEquals(listOf("key" to environment), delegate.loads)
    }
}
