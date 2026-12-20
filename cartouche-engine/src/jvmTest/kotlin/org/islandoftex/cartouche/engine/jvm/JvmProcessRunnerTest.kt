// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine.jvm

import org.islandoftex.cartouche.ProcessCommand
import org.islandoftex.cartouche.ProcessException
import org.islandoftex.cartouche.ProcessUnavailableException
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.BeforeEach
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** Tests the bounded JVM process boundary used by installed-TeX checks. */
class JvmProcessRunnerTest {
    @BeforeEach
    fun assumeUnixShell() {
        assumeTrue(
            !System.getProperty("os.name").startsWith("Windows", ignoreCase = true),
            "These process-tree tests require a POSIX shell.",
        )
    }

    @Test
    fun `a command preserves its exit code and output streams`() {
        val result =
            JvmProcessRunner.run(
                ProcessCommand(
                    arguments = listOf("-c", "printf out; printf err >&2; exit 7"),
                    executable = "/bin/sh",
                    timeout = PROCESS_TIMEOUT,
                ),
            )

        assertEquals(7, result.exitCode)
        assertEquals("out", result.standardOutput)
        assertEquals("err", result.standardError)
    }

    @Test
    fun `a missing executable is reported as an unavailable process`() {
        val failure =
            assertFailsWith<ProcessUnavailableException> {
                JvmProcessRunner.run(
                    ProcessCommand(
                        arguments = emptyList(),
                        executable = "/cartouche-command-that-does-not-exist",
                        timeout = PROCESS_TIMEOUT,
                    ),
                )
            }

        assertContains(failure.message.orEmpty(), "Could not run")
        assertIs<IOException>(failure.cause)
    }

    @Test
    fun `an invalid working directory is not an unavailable executable`() {
        val missingDirectory =
            Files.createTempDirectory("cartouche-missing-directory").resolve("missing")
        val failure =
            assertFailsWith<ProcessException> {
                JvmProcessRunner.run(
                    ProcessCommand(
                        arguments = emptyList(),
                        executable = "/bin/sh",
                        workingDirectory = missingDirectory.toString(),
                        timeout = PROCESS_TIMEOUT,
                    ),
                )
            }

        assertContains(failure.message.orEmpty(), "working directory")
        assertFalse(failure is ProcessUnavailableException)
    }

    @Test
    fun `an inspection deadline bounds a longer process timeout`() {
        val failure =
            assertFailsWith<ProcessException> {
                JvmProcessRunner.withinInspection(INSPECTION_TIMEOUT) {
                    JvmProcessRunner.run(
                        ProcessCommand(
                            arguments = listOf("-c", "sleep 30"),
                            executable = "/bin/sh",
                            timeout = PROCESS_TIMEOUT,
                        ),
                    )
                }
            }

        assertContains(failure.message.orEmpty(), "timed out")
        assertFalse(failure is ProcessUnavailableException)
    }

    @Test
    fun `an interrupted command is terminated and reported`() {
        val wasInterrupted = AtomicBoolean(false)
        val failure =
            assertFailsWith<ProcessException> {
                val inspectedThread = Thread.currentThread()
                val interrupter =
                    Thread {
                        Thread.sleep(INTERRUPT_DELAY_MILLIS)
                        inspectedThread.interrupt()
                    }
                interrupter.start()
                try {
                    JvmProcessRunner.run(
                        ProcessCommand(
                            arguments = listOf("-c", "sleep 30"),
                            executable = "/bin/sh",
                            timeout = PROCESS_TIMEOUT,
                        ),
                    )
                } finally {
                    wasInterrupted.set(Thread.interrupted())
                    interrupter.join()
                }
            }

        assertContains(failure.message.orEmpty(), "interrupted")
        assertFalse(failure is ProcessUnavailableException)
        assertTrue(wasInterrupted.get())
    }

    @Test
    fun `a timeout terminates and waits for descendant processes`() {
        val pidFile = Files.createTempFile("cartouche-process-tree", ".pid")
        val childPid =
            try {
                val failure =
                    assertFailsWith<ProcessException> {
                        JvmProcessRunner.run(
                            ProcessCommand(
                                arguments =
                                    listOf(
                                        "-c",
                                        "sleep 30 & child=\$!; printf '%s' \"\$child\" > " +
                                            "'${pidFile.toAbsolutePath()}'; wait",
                                    ),
                                executable = "/bin/sh",
                                timeout = PROCESS_TIMEOUT,
                            ),
                        )
                    }
                assertContains(failure.message.orEmpty(), "timed out")
                assertFalse(failure is ProcessUnavailableException)
                val pid = Files.readString(pidFile).trim().toLong()
                val handle = ProcessHandle.of(pid)
                assertFalse(handle.isPresent && handle.get().isAlive, "The descendant survived its timeout.")
                pid
            } finally {
                Files.deleteIfExists(pidFile)
            }

        assertTrue(childPid > 0)
    }

    private companion object {
        const val INTERRUPT_DELAY_MILLIS = 200L
        val INSPECTION_TIMEOUT = 250.milliseconds
        val PROCESS_TIMEOUT = 1.seconds
    }
}
