// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cache

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.islandoftex.cartouche.ControlSequence
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.QueryResult
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertNotNull

class FileInspectionCacheJvmTest {
    @Test
    fun `file cache supports concurrent reads and writes on the platform filesystem`() {
        val directory = Files.createTempDirectory("cartouche-cache-jvm")
        try {
            val cache = FileInspectionCache(directory.toString())
            val keys =
                (1..12).map { index ->
                    InspectionCacheKey(
                        "engine",
                        plainSession(),
                        Query.Meaning(ControlSequence("q$index")),
                    )
                }
            runBlocking {
                coroutineScope {
                    keys
                        .map { current ->
                            async(Dispatchers.Default) {
                                val meaningQuery = current.query as Query.Meaning
                                val answer = QueryResult.Meaning(meaningQuery, "answer")
                                cache.put(current, answer)
                                cache.get(current)
                            }
                        }.awaitAll()
                }
            }
            keys.forEach { current -> assertNotNull(cache.get(current)) }
        } finally {
            deleteRecursively(directory)
        }
    }

    private fun deleteRecursively(directory: Path) {
        if (!Files.exists(directory)) {
            return
        }
        Files.walk(directory).use { paths ->
            paths
                .sorted(Comparator.reverseOrder())
                .forEach { path -> Files.deleteIfExists(path) }
        }
    }
}
