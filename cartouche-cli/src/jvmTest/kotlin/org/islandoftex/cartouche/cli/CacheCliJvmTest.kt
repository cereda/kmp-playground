// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cli

import org.islandoftex.cartouche.ControlSequence
import org.islandoftex.cartouche.InputDependency
import org.islandoftex.cartouche.InspectionSession
import org.islandoftex.cartouche.ProcessCommand
import org.islandoftex.cartouche.ProcessResult
import org.islandoftex.cartouche.ProcessRunner
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.QueryResult
import org.islandoftex.cartouche.TeXTarget
import org.islandoftex.cartouche.cache.InspectionCacheKey
import org.islandoftex.cartouche.cache.TreasureMapInspectionCache
import org.islandoftex.cartouche.cache.TreasureMapProbeCache
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CacheCliJvmTest {
    @Test
    @Suppress("LongMethod")
    fun `default TreasureMap cache serves repeated CLI inspections`() {
        val directory = Files.createTempDirectory("cartouche-cache-cli")
        try {
            var inspections = 0
            val runner =
                ProcessRunner { command: ProcessCommand ->
                    when {
                        command.arguments == listOf("--version") -> {
                            ProcessResult(0, "texdef 1.10", "")
                        }

                        command.arguments.firstOrNull() == "--format=tex" -> {
                            ProcessResult(0, "", "")
                        }

                        "--" in command.arguments -> {
                            inspections++
                            val name = command.arguments.last()
                            ProcessResult(0, "\\$name:\nmacro:->$name", "")
                        }

                        else -> {
                            ProcessResult(0, "", "")
                        }
                    }
                }
            val executor = FacadeInspectionExecutor(runnerFactory = { runner }, cacheDirectory = directory.toString())

            testCli(
                "meaning section",
                executor = executor,
            ).requireStatus(0)
            testCli(
                "meaning section",
                executor = executor,
            ).requireStatus(0)

            assertEquals(1, inspections)
            val cached =
                Files.list(directory).use { paths ->
                    paths.iterator().asSequence().toList()
                }
            assertTrue(cached.isNotEmpty())

            val status =
                testCli(
                    "cache status",
                    cacheDirectory = directory.toString(),
                )
            status.requireStatus(0)
            assertContains(status.stdout, "directory: $directory")
            assertContains(status.stdout, "entries: 1")

            val cleared =
                testCli(
                    "--output json cache clear",
                    cacheDirectory = directory.toString(),
                )
            cleared.requireStatus(0)
            assertContains(cleared.stdout, "\"action\":\"clear\"")
            assertContains(cleared.stdout, "\"cleared\":1")

            val afterClear =
                testCli(
                    "cache status",
                    cacheDirectory = directory.toString(),
                )
            afterClear.requireStatus(0)
            assertContains(afterClear.stdout, "entries: 0")
        } finally {
            deleteRecursively(directory)
        }
    }

    @Test
    fun `cache prune removes entries whose stamps changed`() {
        val directory = Files.createTempDirectory("cartouche-cache-prune")
        val input = directory.resolve("input.tex")
        val inputArgument = input.toString().replace('\\', '/')
        Files.writeString(input, "one")
        try {
            var inspections = 0
            val runner =
                ProcessRunner { command: ProcessCommand ->
                    when {
                        command.arguments == listOf("--version") -> {
                            ProcessResult(0, "texdef 1.10", "")
                        }

                        command.arguments.firstOrNull() == "--format=tex" -> {
                            ProcessResult(0, "", "")
                        }

                        "--" in command.arguments -> {
                            inspections++
                            val name = command.arguments.last()
                            ProcessResult(0, "\\$name:\nmacro:->$name", "")
                        }

                        else -> {
                            ProcessResult(0, "", "")
                        }
                    }
                }
            val executor =
                FacadeInspectionExecutor(
                    runnerFactory = { runner },
                    cacheDirectory = directory.resolve("v1").toString(),
                )
            testCli("meaning --input $inputArgument foo", executor = executor).requireStatus(0)
            testCli("meaning --input $inputArgument foo", executor = executor).requireStatus(0)
            assertEquals(1, inspections)

            Files.writeString(input, "two-longer")

            val pruned =
                testCli(
                    "--output json cache prune",
                    cacheDirectory = directory.resolve("v1").toString(),
                )
            pruned.requireStatus(0)
            assertContains(pruned.stdout, "\"action\":\"prune\"")
            assertContains(pruned.stdout, "\"pruned\":1")
        } finally {
            deleteRecursively(directory)
        }
    }

    @Test
    @Suppress("LongMethod")
    fun `cache operations include both inspection and probe collections`() {
        val root = Files.createTempDirectory("cartouche-cache-combined")
        val input = root.resolve("input.tex")
        val executable = root.resolve("tool")
        Files.writeString(input, "one")
        Files.writeString(executable, "tool")
        try {
            val directory = root.resolve("v1").toString()
            val environment = mapOf("PATH" to "/bin")
            val probeCache = TreasureMapProbeCache(directory)
            val inspectionCache = TreasureMapInspectionCache(directory)
            val sequence = ControlSequence("section")
            val session =
                InspectionSession(
                    target = TeXTarget.Plain(),
                    dependencies = listOf(InputDependency(input.toString().replace('\\', '/'))),
                )
            val key = InspectionCacheKey("engine", session, Query.Meaning(sequence))
            val result = QueryResult.Meaning(Query.Meaning(sequence), "macro:->value")
            probeCache.store("probe-key", "probe-value", listOf(executable.toString()), environment)
            inspectionCache.put(key, result, "backend-1")

            val status =
                testCli(
                    "--output json cache status",
                    cacheDirectory = directory,
                )
            status.requireStatus(0)
            assertContains(status.stdout, "\"entries\":2")
            assertContains(status.stdout, "\"available\":true")
            val bytes =
                Regex("\"bytes\":(\\d+)")
                    .find(status.stdout)
                    ?.groupValues
                    ?.get(1)
                    ?.toLong()
            assertTrue((bytes ?: 0L) > 0L)

            Files.writeString(input, "two-longer")
            Files.writeString(executable, "tool-changed")
            val pruned =
                testCli(
                    "--output json cache prune",
                    cacheDirectory = directory,
                )
            pruned.requireStatus(0)
            assertContains(pruned.stdout, "\"pruned\":2")
            val afterPrune =
                testCli(
                    "--output json cache status",
                    cacheDirectory = directory,
                )
            afterPrune.requireStatus(0)
            assertContains(afterPrune.stdout, "\"entries\":0")

            probeCache.store("probe-key", "probe-value", listOf(executable.toString()), environment)
            inspectionCache.put(key, result, "backend-1")
            val cleared =
                testCli(
                    "--output json cache clear",
                    cacheDirectory = directory,
                )
            cleared.requireStatus(0)
            assertContains(cleared.stdout, "\"cleared\":2")
            val afterClear =
                testCli(
                    "cache status",
                    cacheDirectory = directory,
                )
            afterClear.requireStatus(0)
            assertContains(afterClear.stdout, "entries: 0")
            assertFalse(afterClear.stdout.contains("available: false"))
        } finally {
            deleteRecursively(root)
        }
    }

    @Test
    fun `cache status prune and clear account for probe-only entries`() {
        val root = Files.createTempDirectory("cartouche-cache-probe-only")
        val source = root.resolve("source.tex")
        val sourceArgument = source.toString().replace('\\', '/')
        Files.writeString(source, "\\def\\alpha{one}\n")
        try {
            val directory = root.resolve("v1").toString()
            val probeCache = TreasureMapProbeCache(directory)
            val environment = mapOf("PATH" to "/bin")
            val key = "cartouche-engine-probe/1|12:source-index|1:1|20:$sourceArgument"
            val value = "1|4:name|0|0"
            probeCache.store(key, value, listOf(sourceArgument), environment)

            val status =
                testCli(
                    "--output json cache status",
                    cacheDirectory = directory,
                )
            status.requireStatus(0)
            assertContains(status.stdout, "\"entries\":1")
            val bytes =
                Regex("\"bytes\":(\\d+)")
                    .find(status.stdout)
                    ?.groupValues
                    ?.get(1)
                    ?.toLong()
            assertTrue((bytes ?: 0L) > 0L)

            Files.writeString(source, "\\def\\beta{two}\n")
            val pruned =
                testCli(
                    "--output json cache prune",
                    cacheDirectory = directory,
                )
            pruned.requireStatus(0)
            assertContains(pruned.stdout, "\"pruned\":1")

            probeCache.store(key, value, listOf(sourceArgument), environment)
            val cleared =
                testCli(
                    "--output json cache clear",
                    cacheDirectory = directory,
                )
            cleared.requireStatus(0)
            assertContains(cleared.stdout, "\"cleared\":1")
            val afterClear =
                testCli(
                    "--output json cache status",
                    cacheDirectory = directory,
                )
            afterClear.requireStatus(0)
            assertContains(afterClear.stdout, "\"entries\":0")
        } finally {
            deleteRecursively(root)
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
