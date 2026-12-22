// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cli

import com.github.ajalt.mordant.rendering.AnsiLevel
import com.github.ajalt.mordant.terminal.TerminalRecorder
import org.islandoftex.cartouche.ProcessCommand
import org.islandoftex.cartouche.ProcessException
import org.islandoftex.cartouche.ProcessRunner
import org.islandoftex.cartouche.RheaProcessRunner
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Timeout
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/** Checks the CLI commands against the installed transitional `texdef` backend. */
@Timeout(value = 10, unit = TimeUnit.MINUTES)
class TexdefCliLiveTest {
    @Test
    fun `live CLI definitions renders a complete ruled table`() {
        requireLiveTexdef()
        val recorder = interactiveRecorder(width = 100)
        val result =
            testCli(
                "--color never --unicode always --progress never --backend texdef " +
                    "definitions --target latex --package amsmath --detail full --search frac",
                executor = liveExecutor(),
                presentation = MordantCliPresentation(terminalInterface = recorder),
            )

        result.requireStatus(0)
        val lines = result.stdout.lines()
        assertTrue(lines.all { line -> line.length <= 100 }, "lines=$lines")
        assertContains(result.stdout, "Control sequence")
        assertContains(result.stdout, "Meaning")
        assertContains(result.stdout, "Source")
        assertContains(result.stdout, "\\frac")
        assertFalse(result.stdout.contains("failure ("))
    }

    @Test
    fun `live CLI inspect renders complete facts within the terminal width cap`() {
        requireLiveTexdef()
        val recorder = interactiveRecorder(width = 140)
        val result =
            testCli(
                "--color never --unicode always --progress never --backend texdef " +
                    "inspect --target latex section",
                executor = liveExecutor(),
                presentation = MordantCliPresentation(terminalInterface = recorder),
            )

        result.requireStatus(0)
        val lines = result.stdout.lines()
        assertTrue(lines.all { line -> line.length <= 100 }, "lines=$lines")
        assertContains(result.stdout, "Inspect: \\section")
        assertContains(result.stdout, "meaning")
        assertContains(result.stdout, "not applicable (control sequence does not define a value.)")
        assertContains(result.stdout, "origin")
        assertContains(result.stdout, "source")
        assertFalse(result.stdout.contains("failure ("))
        assertFalse(result.stderr.contains("failure ("))
    }

    @Test
    fun `live CLI texdef reports par origin and source as not found`() {
        requireLiveTexdef()
        val recorder = interactiveRecorder(width = 100)
        val result =
            testCli(
                "--color never --unicode always --progress never --backend texdef " +
                    "inspect --target latex par",
                executor = liveExecutor(),
                presentation = MordantCliPresentation(terminalInterface = recorder),
            )

        result.requireStatus(1)
        assertContains(result.stdout, "Inspect: \\par")
        assertContains(result.stdout, "failure (not-found): texdef did not report a file origin for 'par'.")
        assertContains(result.stdout, "failure (not-found): texdef did not report source for 'par'.")
        assertFalse(result.stderr.contains("failure ("))
    }

    private fun interactiveRecorder(width: Int): TerminalRecorder =
        TerminalRecorder(
            ansiLevel = AnsiLevel.NONE,
            width = width,
            height = 30,
            hyperlinks = false,
            outputInteractive = true,
            inputInteractive = true,
            supportsAnsiCursor = false,
        )

    private fun requireLiveTexdef() {
        assumeTrue(
            System.getenv("CARTOUCHE_LIVE_TEX") == "true",
            "Set CARTOUCHE_LIVE_TEX=true to run the installed texdef backend.",
        )
        val runner = liveRunner()
        check(versionOutput(runner, "texdef") != null) {
            "The live texdef CLI check requires texdef."
        }
        check(versionOutput(runner, "pdflatex") != null) {
            "The live texdef CLI check requires pdflatex."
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

    private fun liveRunner(): ProcessRunner = RheaProcessRunner()

    private fun liveExecutor(): FacadeInspectionExecutor = FacadeInspectionExecutor { liveRunner() }

    private companion object {
        val AVAILABILITY_TIMEOUT = 30.seconds
    }
}
