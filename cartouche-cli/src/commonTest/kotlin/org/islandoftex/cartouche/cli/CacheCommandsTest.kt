// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cli

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse

private class RecordingCacheOperations(
    var status: CacheStatus =
        CacheStatus(
            available = true,
            directory = "/tmp/cartouche-cache",
            entries = 3,
            bytes = 128L,
            schema = 1,
        ),
    var clearResult: Int = 2,
    var pruneResult: Int = 1,
) : CacheOperations {
    var statusCalls: Int = 0
    var clearCalls: Int = 0
    var pruneCalls: Int = 0

    override fun status(): CacheStatus {
        statusCalls += 1
        return status
    }

    override fun clear(): Int {
        clearCalls += 1
        return clearResult
    }

    override fun prune(): Int {
        pruneCalls += 1
        return pruneResult
    }
}

class CacheCommandsTest {
    @Test
    fun `cache status renders text and JSON`() {
        val operations = RecordingCacheOperations()

        val text = testCli("cache status", cacheOperations = operations)
        text.requireStatus(0)
        assertContains(text.stdout, "directory: /tmp/cartouche-cache")
        assertContains(text.stdout, "available: true")
        assertContains(text.stdout, "entries: 3")
        assertContains(text.stdout, "bytes: 128")
        assertContains(text.stdout, "schema: 1")

        val json = testCli("--output json cache status", cacheOperations = operations)
        json.requireStatus(0)
        assertContains(json.stdout, "\"action\":\"status\"")
        assertContains(json.stdout, "\"directory\":\"/tmp/cartouche-cache\"")
        assertContains(json.stdout, "\"entries\":3")
        assertContains(json.stdout, "\"schema\":1")
        assertEquals(2, operations.statusCalls)
    }

    @Test
    fun `cache status handles an unavailable cache root`() {
        val operations =
            RecordingCacheOperations(
                status =
                    CacheStatus(
                        available = false,
                        directory = null,
                        entries = 0,
                        bytes = 0L,
                        schema = 1,
                    ),
            )

        val text = testCli("cache status", cacheOperations = operations)
        text.requireStatus(0)
        assertContains(text.stdout, "directory: <unavailable>")
        assertContains(text.stdout, "available: false")

        val json = testCli("--output json cache status", cacheOperations = operations)
        json.requireStatus(0)
        assertContains(json.stdout, "\"directory\":null")
        assertContains(json.stdout, "\"available\":false")
    }

    @Test
    fun `cache clear and prune report their counts in text and JSON`() {
        val operations = RecordingCacheOperations()

        val clearText = testCli("cache clear", cacheOperations = operations)
        clearText.requireStatus(0)
        assertContains(clearText.stdout, "cleared: 2")
        assertEquals(1, operations.clearCalls)

        val clearJson = testCli("--output json cache clear", cacheOperations = operations)
        clearJson.requireStatus(0)
        assertContains(clearJson.stdout, "\"action\":\"clear\"")
        assertContains(clearJson.stdout, "\"cleared\":2")

        val pruneText = testCli("cache prune", cacheOperations = operations)
        pruneText.requireStatus(0)
        assertContains(pruneText.stdout, "pruned: 1")
        assertEquals(1, operations.pruneCalls)

        val pruneJson = testCli("--output json cache prune", cacheOperations = operations)
        pruneJson.requireStatus(0)
        assertContains(pruneJson.stdout, "\"action\":\"prune\"")
        assertContains(pruneJson.stdout, "\"pruned\":1")
    }

    @Test
    fun `cache actions run through progress presentation`() {
        val presentation = RecordingPresentation()
        val operations = RecordingCacheOperations()

        testCli(
            "--progress always cache status",
            cacheOperations = operations,
            presentation = presentation,
        ).requireStatus(0)
        testCli(
            "--progress always cache clear",
            cacheOperations = operations,
            presentation = presentation,
        ).requireStatus(0)
        testCli(
            "--progress always cache prune",
            cacheOperations = operations,
            presentation = presentation,
        ).requireStatus(0)

        assertEquals(
            listOf("Reading cache...", "Clearing cache...", "Pruning cache..."),
            presentation.progressMessages,
        )
        assertEquals(3, presentation.progressRuns)
        assertEquals(3, presentation.progressFinished)
        assertEquals(
            listOf(ProgressPolicy.ALWAYS, ProgressPolicy.ALWAYS, ProgressPolicy.ALWAYS),
            presentation.progressOptions.map { it.progress },
        )
    }

    @Test
    fun `cache commands reject missing actions and inspection session options`() {
        testCli("cache").requireStatus(2)
        testCli("cache status --package amsmath").requireStatus(2)
        testCli("cache clear --input answers.tex").requireStatus(2)
        testCli("cache prune --module mymodule").requireStatus(2)
    }

    @Test
    fun `cache commands do not emit query results or diagnostics`() {
        val executor = RecordingExecutor()
        val result = testCli("cache status", executor = executor, cacheOperations = RecordingCacheOperations())
        result.requireStatus(0)
        assertEquals(emptyList(), executor.requests)
        assertFalse(result.stderr.contains("failure"))
    }

    @Test
    fun `default cache operations handle an unavailable root`() {
        listOf(null, "", " ").forEach { directory ->
            val operations = DefaultCacheOperations(directory)
            val status = operations.status()
            assertFalse(status.available)
            assertEquals(null, status.directory)
            assertEquals(0, status.entries)
            assertEquals(0L, status.bytes)
            assertEquals(0, operations.clear())
            assertEquals(0, operations.prune())
        }
    }

    @Test
    fun `default cache operations report a resolved nonblank root as available`() {
        val directory = "/cartouche-nonexistent-cache-root"
        val status = DefaultCacheOperations(directory).status()

        assertEquals(true, status.available)
        assertEquals(directory, status.directory)
    }

    @Test
    fun `the cache command appears in root help`() {
        val result = testCli("--help")
        result.requireStatus(0)
        assertContains(result.stdout, "cache")
    }
}
