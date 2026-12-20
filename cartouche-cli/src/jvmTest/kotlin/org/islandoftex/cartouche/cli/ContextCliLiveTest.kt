// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cli

import org.islandoftex.cartouche.ProcessCommand
import org.islandoftex.cartouche.ProcessException
import org.islandoftex.cartouche.ProcessRunner
import org.islandoftex.cartouche.RheaProcessRunner
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Timeout
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.time.Duration.Companion.seconds

/** Checks the CLI against an installed ConTeXt LMTX distribution. */
@Timeout(value = 10, unit = TimeUnit.MINUTES)
class ContextCliLiveTest {
    @Test
    fun `live CLI answers ConTeXt meaning value and environment queries`() {
        requireLiveContext()
        val executor = liveExecutor()

        val meaning =
            testCli(
                "--backend engine --output json meaning --target context --engine luametatex section",
                executor = executor,
            )
        meaning.requireStatus(0)
        assertContains(meaning.stdout, "\"format\":\"context\"")
        assertContains(meaning.stdout, "\"engine\":\"luametatex\"")
        assertContains(meaning.stdout, "\"kind\":\"meaning\"")
        assertContains(meaning.stdout, "\"status\":\"success\"")

        val value =
            testCli(
                "--backend engine value --target context --engine luametatex textwidth",
                executor = executor,
            )
        value.requireStatus(0)
        assertContains(value.stdout, "value: ")
        assertContains(value.stdout, "pt")

        val workingDirectory = Path.of("").toAbsolutePath()
        val fixture = writeContextFixture(workingDirectory)
        try {
            val environment =
                testCli(
                    "--backend engine environment --target context --engine luametatex " +
                        "--module ${fixture.moduleName} cartouchecliendpoint",
                    executor = executor,
                )
            environment.requireStatus(0)
            assertContains(environment.stdout, "begin (\\startcartouchecliendpoint):")
            assertContains(environment.stdout, "end (\\stopcartouchecliendpoint):")
        } finally {
            fixture.delete()
        }
    }

    @Test
    fun `live CLI loads ConTeXt modules and environment files`() {
        requireLiveContext()
        val workingDirectory = Path.of("").toAbsolutePath()
        val fixture = writeContextFixture(workingDirectory)
        try {
            val result =
                testCli(
                    "--backend engine --output json meaning --target context --engine luametatex " +
                        "--module ${fixture.moduleName} --environment-file ${fixture.environmentName} " +
                        "cartouchecontextmodulevalue cartouchecontextenvironmentvalue",
                    executor = liveExecutor(),
                )

            result.requireStatus(0)
            assertContains(result.stdout, "module-body")
            assertContains(result.stdout, "environment-body")
            assertContains(result.stdout, "\"kind\":\"module\"")
            assertContains(result.stdout, "\"kind\":\"environment-file\"")
        } finally {
            fixture.delete()
        }
    }

    @Test
    fun `live CLI origin and source report preloaded ConTeXt definitions`() {
        requireLiveContext()
        val origin =
            testCli(
                "--backend engine origin --target context --engine luametatex section",
                executor = liveExecutor(),
            )
        origin.requireStatus(0)
        assertContains(origin.stdout, "origin: ")
        assertContains(origin.stdout, "strc-def.mkxl")

        val source =
            testCli(
                "--backend engine source --target context --engine luametatex section",
                executor = liveExecutor(),
            )
        source.requireStatus(0)
        assertContains(source.stdout, "source (")
        assertContains(source.stdout, "\\definehead")
        assertContains(source.stdout, "\\v!section")
    }

    @Test
    fun `live CLI inspect reports ConTeXt source facts`() {
        requireLiveContext()
        val workingDirectory = Path.of("").toAbsolutePath()
        val fixture = writeContextFixture(workingDirectory)
        try {
            val result =
                testCli(
                    "--backend engine --output json inspect --target context --engine luametatex " +
                        "--module ${fixture.moduleName} cartouchecontextmodulewidth",
                    executor = liveExecutor(),
                )

            result.requireStatus(0)
            assertContains(result.stdout, "\"kind\":\"inspect\"")
            assertContains(result.stdout, "\"status\":\"success\"")
            assertContains(result.stdout, "\"origin\":{\"status\":\"success\"")
            assertContains(result.stdout, "\"source\":{\"status\":\"success\"")
        } finally {
            fixture.delete()
        }
    }

    @Test
    fun `live CLI origin source and request queries answer ConTeXt sources`() {
        requireLiveContext()
        val workingDirectory = Path.of("").toAbsolutePath()
        val fixture = writeContextFixture(workingDirectory)
        try {
            val origin =
                testCli(
                    "--backend engine origin --target context --engine luametatex " +
                        "--module ${fixture.moduleName} cartouchecontextmodulevalue",
                    executor = liveExecutor(),
                )
            origin.requireStatus(0)
            assertContains(origin.stdout, "origin: ")
            assertContains(origin.stdout, "t-${fixture.moduleName}.mkxl")

            val source =
                testCli(
                    "--backend engine source --target context --engine luametatex " +
                        "--module ${fixture.moduleName} cartouchecontextmodulevalue",
                    executor = liveExecutor(),
                )
            source.requireStatus(0)
            assertContains(source.stdout, "source (")
            assertContains(source.stdout, "\\def\\cartouchecontextmodulevalue")

            assertContextSourceRequest(fixture)
        } finally {
            fixture.delete()
        }
    }

    private fun assertContextSourceRequest(fixture: ContextFixture) {
        val requestFile = Files.createTempFile("cartouche-context-source-request", ".json")
        try {
            val request =
                """
                {
                  "schemaVersion": 1,
                  "plans": [{
                    "backend": "engine",
                    "session": {
                      "target": {"format": "context", "engine": "luametatex"},
                      "dependencies": [
                        {"kind": "module", "name": "${fixture.moduleName}"},
                        {"kind": "environment-file", "name": "${fixture.environmentName}"}
                      ]
                    },
                    "queries": [
                      {"kind": "origin", "controlSequence": "cartouchecontextmodulevalue"},
                      {"kind": "source", "controlSequence": "cartouchecontextenvironmentvalue"}
                    ]
                  }]
                }
                """.trimIndent()
            Files.writeString(requestFile, request, StandardCharsets.UTF_8)
            val result =
                testCli(
                    "request $requestFile --output json",
                    executor = liveExecutor(),
                    requestLoader = JvmRequestLoader(),
                )
            result.requireStatus(0)
            assertContains(result.stdout, "\"kind\":\"origin\"")
            assertContains(result.stdout, "\"kind\":\"source\"")
            assertContains(result.stdout, "\"status\":\"success\"")
            assertContains(result.stdout, "environment-body")
        } finally {
            Files.deleteIfExists(requestFile)
        }
    }

    @Test
    fun `live CLI definitions reports ConTeXt module and environment definitions`() {
        requireLiveContext()
        val workingDirectory = Path.of("").toAbsolutePath()
        val fixture = writeContextFixture(workingDirectory)
        try {
            val result =
                testCli(
                    "--backend engine definitions --target context --engine luametatex " +
                        "--module ${fixture.moduleName} --environment-file ${fixture.environmentName} " +
                        "--detail full",
                    executor = liveExecutor(),
                )

            result.requireStatus(0)
            assertContains(result.stdout, "cartouchecontextmodulevalue")
            assertContains(result.stdout, "cartouchecontextenvironmentvalue")
            assertContains(result.stdout, "module-body")
            assertContains(result.stdout, "environment-body")
            assertContains(result.stdout, "source (")
        } finally {
            fixture.delete()
        }
    }

    @Test
    fun `live CLI reports missing ConTeXt assets`() {
        requireLiveContext()
        val result =
            testCli(
                "--backend engine meaning --target context --engine luametatex " +
                    "--module cartoucheabsentclimodule --environment-file cartoucheabsentclienv section",
                executor = liveExecutor(),
            )

        result.requireStatus(3)
        assertContains(result.stdout, "failure (missing-asset)")
        assertContains(result.stdout, "ConTeXt module: cartoucheabsentclimodule")
        assertContains(result.stdout, "ConTeXt environment file: cartoucheabsentclienv")
    }

    @Test
    fun `live CLI request document runs a ConTeXt plan`() {
        requireLiveContext()
        val workingDirectory = Path.of("").toAbsolutePath()
        val fixture = writeContextFixture(workingDirectory)
        val requestFile = Files.createTempFile("cartouche-context-request", ".json")
        try {
            val request =
                """
                {
                  "schemaVersion": 1,
                  "plans": [{
                    "backend": "engine",
                    "session": {
                      "target": {"format": "context", "engine": "luametatex"},
                      "dependencies": [
                        {"kind": "module", "name": "${fixture.moduleName}"},
                        {"kind": "environment-file", "name": "${fixture.environmentName}"}
                      ]
                    },
                    "queries": [
                      {"kind": "meaning", "controlSequence": "cartouchecontextmodulevalue"}
                    ]
                  }]
                }
                """.trimIndent()
            Files.writeString(requestFile, request, StandardCharsets.UTF_8)

            val result =
                testCli(
                    "request $requestFile --output json",
                    executor = liveExecutor(),
                    requestLoader = JvmRequestLoader(),
                )

            result.requireStatus(0)
            assertContains(result.stdout, "\"format\":\"context\"")
            assertContains(result.stdout, "module-body")
        } finally {
            Files.deleteIfExists(requestFile)
            fixture.delete()
        }
    }

    private fun requireLiveContext() {
        assumeTrue(
            System.getenv("CARTOUCHE_LIVE_TEX") == "true",
            "Set CARTOUCHE_LIVE_TEX=true to run the installed ConTeXt engine.",
        )
        val runner = liveRunner()
        check(versionOutput(runner, "kpsewhich") != null) {
            "The live ConTeXt CLI check requires kpsewhich."
        }
        val luaMetaTeX = versionOutput(runner, "luametatex")
        check(luaMetaTeX != null && "LuaMetaTeX" in luaMetaTeX) {
            "The live ConTeXt CLI check requires LMTX/LuaMetaTeX; " +
                "luametatex --version reported: ${luaMetaTeX ?: "unavailable"}."
        }
        val context = versionOutput(runner, "context")
        check(context != null && "mkxl" in context) {
            "The live ConTeXt CLI check requires the LMTX (mkxl) target; " +
                "context --version reported: ${context ?: "unavailable"}."
        }
    }

    private fun versionOutput(
        runner: ProcessRunner,
        executable: String,
    ): String? =
        try {
            val result =
                runner.run(
                    ProcessCommand(
                        arguments = listOf("--version"),
                        executable = executable,
                        timeout = AVAILABILITY_TIMEOUT,
                    ),
                )
            if (result.exitCode == 0) {
                result.standardOutput + "\n" + result.standardError
            } else {
                null
            }
        } catch (_: ProcessException) {
            null
        }

    private fun liveRunner(): ProcessRunner =
        ProcessRunner { command ->
            RheaProcessRunner().run(
                command.copy(
                    timeout = command.timeout ?: LIVE_PROCESS_TIMEOUT,
                ),
            )
        }

    private fun liveExecutor(): FacadeInspectionExecutor = FacadeInspectionExecutor { liveRunner() }

    private fun writeContextFixture(directory: Path): ContextFixture {
        val suffix = System.nanoTime().toString(16)
        val moduleName = "cartoucheclicontext$suffix"
        val environmentName = "cartoucheclicontextenv$suffix"
        val modulePath = directory.resolve("t-$moduleName.mkxl")
        val environmentPath = directory.resolve("$environmentName.tex")
        Files.writeString(
            modulePath,
            "\\startmodule[$moduleName]\n" +
                "\\def\\cartouchecontextmodulevalue{module-body}\n" +
                "\\def\\startcartouchecliendpoint{begin}\n" +
                "\\def\\stopcartouchecliendpoint{end}\n" +
                "\\newdimen\\cartouchecontextmodulewidth\n" +
                "\\cartouchecontextmodulewidth=12pt\n" +
                "\\stopmodule\n",
            StandardCharsets.UTF_8,
        )
        Files.writeString(
            environmentPath,
            "\\def\\cartouchecontextenvironmentvalue{environment-body}\n",
            StandardCharsets.UTF_8,
        )
        return ContextFixture(modulePath, environmentPath)
    }

    private data class ContextFixture(
        val modulePath: Path,
        val environmentPath: Path,
    ) {
        val moduleName: String =
            modulePath.fileName
                .toString()
                .removePrefix("t-")
                .removeSuffix(".mkxl")
        val environmentName: String = environmentPath.fileName.toString().removeSuffix(".tex")

        fun delete() {
            Files.deleteIfExists(modulePath)
            Files.deleteIfExists(environmentPath)
        }
    }

    private companion object {
        val AVAILABILITY_TIMEOUT = 10.seconds
        val LIVE_PROCESS_TIMEOUT = 45.seconds
    }
}
