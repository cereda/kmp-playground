// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche

import org.islandoftex.rhea.DestroyReason
import org.islandoftex.rhea.Stdin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.time.Duration.Companion.seconds
import org.islandoftex.rhea.ProcessException as RheaProcessException
import org.islandoftex.rhea.ProcessResult as RheaProcessResult

class RheaProcessRunnerTest {
    @Test
    fun `the public constructor selects the default executable`() {
        assertEquals("texdef", RheaProcessRunner().executable)
        assertEquals("/opt/texbin/texdef", RheaProcessRunner("/opt/texbin/texdef").executable)
    }

    @Test
    fun `a completed rhea process keeps both streams`() {
        var launch: ProcessLaunch? = null
        val launcher =
            RheaLauncher {
                launch = it
                RheaProcessResult.Completed(
                    exitCode = 0,
                    output = "combined",
                    stdout = "output",
                    stderr = "error",
                )
            }
        val runner = RheaProcessRunner("/opt/texbin/texdef", launcher)

        val result =
            runner.run(
                ProcessCommand(
                    arguments = listOf("--version"),
                ),
            )

        assertEquals("/opt/texbin/texdef", launch?.executable)
        assertEquals(listOf("--version"), launch?.arguments)
        assertEquals(0, result.exitCode)
        assertEquals("output", result.standardOutput)
        assertEquals("error", result.standardError)
    }

    @Test
    fun `a command overrides the runner's executable and launch details`() {
        var launch: ProcessLaunch? = null
        val runner =
            RheaProcessRunner(
                "texdef",
                RheaLauncher {
                    launch = it
                    RheaProcessResult.Completed(
                        exitCode = 0,
                        output = "",
                        stdout = "",
                        stderr = null,
                    )
                },
            )

        runner.run(
            ProcessCommand(
                arguments = listOf("probe.tex"),
                executable = "pdftex",
                standardInput = "\\end",
                workingDirectory = "/tmp/probe",
                timeout = 12.seconds,
            ),
        )

        assertEquals("pdftex", launch?.executable)
        assertEquals(listOf("probe.tex"), launch?.arguments)
        assertEquals("\\end", launch?.standardInput)
        assertEquals("/tmp/probe", launch?.workingDirectory)
        assertEquals(12.seconds, launch?.timeout)
    }

    @Test
    fun `rhea options carry input directory and timeout`() {
        val options =
            rheaOptions(
                ProcessLaunch(
                    executable = "pdftex",
                    arguments = emptyList(),
                    standardInput = "\\end",
                    workingDirectory = "/tmp/probe",
                    timeout = 12.seconds,
                ),
            )

        val stdin = options.stdin as Stdin.From
        assertEquals("\\end".encodeToByteArray().toList(), stdin.bytes.toList())
        assertEquals("/tmp/probe", options.directory)
        assertEquals(12.seconds, options.timeout)
    }

    @Test
    fun `rhea options close input by default`() {
        val options =
            rheaOptions(
                ProcessLaunch(
                    executable = "texdef",
                    arguments = emptyList(),
                    standardInput = null,
                    workingDirectory = null,
                    timeout = null,
                ),
            )

        assertEquals(Stdin.Closed, options.stdin)
        assertEquals(null, options.directory)
        assertEquals(null, options.timeout)
    }

    @Test
    fun `a merged rhea process falls back to its combined output`() {
        val runner =
            RheaProcessRunner(
                "texdef",
                RheaLauncher {
                    RheaProcessResult.Completed(
                        exitCode = 0,
                        output = "combined",
                        stdout = null,
                        stderr = null,
                    )
                },
            )

        val result =
            runner.run(
                ProcessCommand(
                    arguments = emptyList(),
                ),
            )

        assertEquals("combined", result.standardOutput)
        assertEquals("", result.standardError)
    }

    @Test
    fun `a destroyed rhea process becomes a process exception`() {
        val runner =
            RheaProcessRunner(
                "texdef",
                RheaLauncher {
                    RheaProcessResult.Destroyed(
                        output = "partial",
                        reason = DestroyReason.TIMEOUT,
                    )
                },
            )

        val failure =
            assertFailsWith<ProcessException> {
                runner.run(
                    ProcessCommand(
                        arguments = emptyList(),
                    ),
                )
            }

        assertEquals(true, failure.message.orEmpty().contains("TIMEOUT"))
        assertFalse(failure is ProcessUnavailableException)
    }

    @Test
    fun `an rhea launch refusal becomes an unavailable process exception`() {
        val boundary =
            RheaProcessException(
                "the command could not spawn",
                output = "partial output",
            )
        val runner =
            RheaProcessRunner(
                "texdef",
                RheaLauncher { throw RheaLaunchException(boundary) },
            )

        val failure =
            assertFailsWith<ProcessUnavailableException> {
                runner.run(
                    ProcessCommand(
                        arguments = emptyList(),
                    ),
                )
            }

        assertSame(boundary, failure.cause)
        assertEquals(true, failure.message.orEmpty().contains("could not run"))
    }

    @Test
    fun `a classified cartouche process failure from the launcher is preserved`() {
        val boundary = ProcessException("capture failed")
        val runner =
            RheaProcessRunner(
                "texdef",
                RheaLauncher { throw boundary },
            )

        val failure =
            assertFailsWith<ProcessException> {
                runner.run(
                    ProcessCommand(
                        arguments = emptyList(),
                    ),
                )
            }

        assertSame(boundary, failure)
        assertFalse(failure is ProcessUnavailableException)
    }

    @Test
    fun `a raw post-launch rhea failure remains a process exception`() {
        val runner =
            RheaProcessRunner(
                "texdef",
                RheaLauncher { throw RheaProcessException("waitpid failed") },
            )

        val failure =
            assertFailsWith<ProcessException> {
                runner.run(ProcessCommand(arguments = emptyList()))
            }

        assertFalse(failure is ProcessUnavailableException)
        assertEquals(true, failure.message.orEmpty().contains("waitpid failed"))
    }

    @Test
    fun `rhea launch refusals are recognized across platform messages`() {
        listOf(
            "The command texdef could not run: not found",
            "the command could not execute (is it in the system path?)",
            "CreateProcessW failed for texdef (code 2)",
        ).forEach { message ->
            val failure = RheaProcessException(message).cartoucheFailure()

            assertIs<RheaLaunchException>(failure)
        }
    }

    @Test
    fun `a blank executable is rejected before the rhea boundary`() {
        var invoked = false
        val runner =
            RheaProcessRunner(
                " ",
                RheaLauncher {
                    invoked = true
                    error("The blank executable should not reach Rhea.")
                },
            )

        val failure =
            assertFailsWith<ProcessUnavailableException> {
                runner.run(ProcessCommand(arguments = emptyList()))
            }

        assertFalse(invoked)
        assertEquals(true, failure.message.orEmpty().contains("blank"))
    }

    @Test
    fun `an ambiguous launch failure with a working directory remains a boundary failure`() {
        val boundary = RheaProcessException("The command texdef could not run: invalid directory")

        assertSame(boundary, boundary.cartoucheFailure(hasWorkingDirectory = true))
    }

    @Test
    fun `an unrecognized rhea failure remains a boundary failure`() {
        val boundary = RheaProcessException("pipe failed")

        assertSame(boundary, boundary.cartoucheFailure())
    }

    @Test
    fun `the default launcher identifies a rhea launch refusal`() {
        val failure =
            assertFailsWith<RheaLaunchException> {
                DefaultRheaLauncher.run(
                    ProcessLaunch(
                        executable = " ",
                        arguments = emptyList(),
                        standardInput = null,
                        workingDirectory = null,
                        timeout = null,
                    ),
                )
            }

        assertIs<RheaProcessException>(failure.cause)
    }
}
