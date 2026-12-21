// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cli

import org.islandoftex.cartouche.ProcessCommand
import org.islandoftex.cartouche.ProcessResult
import org.islandoftex.cartouche.ProcessRunner
import org.islandoftex.cartouche.cache.TreasureMapProbeCache
import org.islandoftex.cartouche.engine.TeXEngineBackend
import org.islandoftex.cartouche.engine.TeXEngineConfiguration
import org.islandoftex.cartouche.engine.TeXEngineExecutables
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class EngineProbeReuseJvmTest {
    @Test
    fun `warm engine availability reuses persisted probes without launching subprocesses`() {
        val root = Files.createTempDirectory("cartouche-engine-probe-reuse")
        try {
            val kpseWhich = createExecutable(root.resolve("kpsewhich"))
            val pdfTeX = createExecutable(root.resolve("pdftex"))
            val workingDirectory = Files.createDirectory(root.resolve("work"))
            val configuration =
                TeXEngineConfiguration(
                    executables =
                        TeXEngineExecutables(
                            pdfTeX = pdfTeX.toString(),
                            luaTeX = pdfTeX.toString(),
                            xeTeX = pdfTeX.toString(),
                            context = pdfTeX.toString(),
                        ),
                    kpseWhich = kpseWhich.toString(),
                    workingDirectory = workingDirectory.toString(),
                )
            val cacheRoot = root.resolve("cache").toString()

            val firstRunner = VersionOnlyRunner()
            val firstBackend =
                TeXEngineBackend(
                    runner = firstRunner,
                    configuration = configuration,
                    probeCache = TreasureMapProbeCache(cacheRoot),
                )
            assertTrue(firstBackend.isAvailable())
            assertEquals(2, firstRunner.calls.size)
            assertTrue(firstRunner.calls.all { command -> command.arguments == listOf("--version") })

            val secondRunner = VersionOnlyRunner()
            val secondBackend =
                TeXEngineBackend(
                    runner = secondRunner,
                    configuration = configuration,
                    probeCache = TreasureMapProbeCache(cacheRoot),
                )
            assertTrue(secondBackend.isAvailable())
            assertTrue(secondRunner.calls.isEmpty())
            assertTrue(secondBackend.version().isNotBlank())
            assertTrue(secondRunner.calls.isEmpty())
        } finally {
            deleteRecursively(root)
        }
    }

    private class VersionOnlyRunner : ProcessRunner {
        val calls: MutableList<ProcessCommand> = mutableListOf()

        override fun run(command: ProcessCommand): ProcessResult {
            calls += command
            check(command.arguments == listOf("--version")) {
                "Unexpected warm-path process invocation: ${command.arguments}"
            }
            return ProcessResult(
                exitCode = 0,
                standardOutput = "version of ${command.executable.orEmpty()}",
                standardError = "",
            )
        }
    }

    private fun createExecutable(path: Path): Path {
        Files.writeString(path, "#!/bin/sh\nexit 0\n")
        path.toFile().setExecutable(true)
        return path
    }

    private fun deleteRecursively(root: Path) {
        if (!Files.exists(root)) {
            return
        }
        Files.walk(root).use { paths ->
            paths
                .sorted(Comparator.reverseOrder())
                .forEach { path -> Files.deleteIfExists(path) }
        }
    }
}
