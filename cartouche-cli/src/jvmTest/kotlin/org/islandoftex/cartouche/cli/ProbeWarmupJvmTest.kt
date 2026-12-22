// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cli

import org.islandoftex.cartouche.engine.EngineProbeCache
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ProbeWarmupJvmTest {
    private class BlockingProbeCache : EngineProbeCache {
        val stores = CopyOnWriteArrayList<String>()

        override fun load(
            key: String,
            environment: Map<String, String>,
        ): String? = null

        override fun store(
            key: String,
            value: String,
            files: List<String>,
            environment: Map<String, String>,
        ) {
            stores += key
        }
    }

    @Test
    fun `background drain persists queued stores before flush`() {
        val stored = CountDownLatch(1)
        val cache =
            WarmingProbeCache(
                object : EngineProbeCache {
                    override fun load(
                        key: String,
                        environment: Map<String, String>,
                    ): String? = null

                    override fun store(
                        key: String,
                        value: String,
                        files: List<String>,
                        environment: Map<String, String>,
                    ) {
                        stored.countDown()
                    }
                },
            ) { true }

        cache.store("key", "value", listOf("/a"), mapOf("PATH" to "/bin"))

        assertTrue(stored.await(5, TimeUnit.SECONDS))
        cache.flush()
    }

    @Test
    fun `loads miss while background preparation runs and flush waits for it`() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val delegate = BlockingProbeCache()
        val cache =
            WarmingProbeCache(delegate) {
                started.countDown()
                release.await(5, TimeUnit.SECONDS)
                true
            }

        cache.store("key", "value", listOf("/a"), mapOf("PATH" to "/bin"))
        assertTrue(started.await(5, TimeUnit.SECONDS))
        assertNull(cache.load("key", mapOf("PATH" to "/bin")))

        release.countDown()
        cache.flush()

        assertEquals(listOf("key"), delegate.stores)
    }

    @Test
    fun `close waits for an in-flight background store to finish`() {
        val started = CountDownLatch(1)
        val completed = CountDownLatch(1)
        val cache =
            WarmingProbeCache(
                object : EngineProbeCache {
                    override fun load(
                        key: String,
                        environment: Map<String, String>,
                    ): String? = null

                    override fun store(
                        key: String,
                        value: String,
                        files: List<String>,
                        environment: Map<String, String>,
                    ) {
                        started.countDown()
                        Thread.sleep(STORE_DELAY_MILLIS)
                        completed.countDown()
                    }
                },
            ) { true }

        cache.store("key", "value", listOf("/a"), mapOf("PATH" to "/bin"))
        assertTrue(started.await(5, TimeUnit.SECONDS))
        cache.close()

        assertEquals(0, completed.count)
    }

    private companion object {
        const val STORE_DELAY_MILLIS = 200L
    }

    @Test
    fun `concurrent stores and flushes persist every queued entry`() {
        val entryCount = 64
        val delegate = BlockingProbeCache()
        val cache = WarmingProbeCache(delegate) { true }
        val pool = Executors.newFixedThreadPool(4)
        try {
            val futures =
                (0 until entryCount).map { index ->
                    pool.submit {
                        cache.store("key-$index", "value-$index", listOf("/file"), emptyMap())
                        if (index % 3 == 0) {
                            cache.flush()
                        }
                    }
                }
            futures.forEach { future -> future.get(10, TimeUnit.SECONDS) }
            cache.flush()
        } finally {
            pool.shutdownNow()
        }

        assertEquals(entryCount, delegate.stores.size)
        assertEquals((0 until entryCount).map { "key-$it" }.toSet(), delegate.stores.toSet())
    }
}
