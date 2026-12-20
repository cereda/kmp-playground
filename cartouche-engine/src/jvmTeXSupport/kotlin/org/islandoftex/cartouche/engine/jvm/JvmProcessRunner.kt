// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine.jvm

import org.islandoftex.cartouche.ProcessCommand
import org.islandoftex.cartouche.ProcessException
import org.islandoftex.cartouche.ProcessResult
import org.islandoftex.cartouche.ProcessRunner
import org.islandoftex.cartouche.ProcessUnavailableException
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.Path
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.nanoseconds

/** Runs one host process while preserving its two output streams. */
internal object JvmProcessRunner : ProcessRunner {
    private val inspectionDeadline = ThreadLocal<Long?>()

    fun <T> withinInspection(
        timeout: Duration,
        block: () -> T,
    ): T {
        val previous = inspectionDeadline.get()
        val deadline = System.nanoTime() + timeout.inWholeNanoseconds
        inspectionDeadline.set(deadline)
        return try {
            val result = block()
            if (System.nanoTime() >= deadline) {
                throw ProcessException("The inspection exceeded its $timeout budget.")
            }
            result
        } finally {
            if (previous == null) {
                inspectionDeadline.remove()
            } else {
                inspectionDeadline.set(previous)
            }
        }
    }

    override fun run(command: ProcessCommand): ProcessResult {
        val executable =
            command.executable
                ?: throw ProcessUnavailableException("The command has no executable.")
        var output: Path? = null
        var error: Path? = null
        var process: Process? = null
        var workingDirectoryPath: Path? = null
        var phase = ProcessPhase.PREPARING
        try {
            output = Files.createTempFile("cartouche-tex-output", ".txt")
            error = Files.createTempFile("cartouche-tex-error", ".txt")
            val workingDirectory =
                command.workingDirectory?.let { directory ->
                    val candidate = Path.of(directory)
                    if (!Files.isDirectory(candidate)) {
                        throw ProcessException(
                            "The command has an invalid working directory: '$directory'.",
                        )
                    }
                    workingDirectoryPath = candidate
                    candidate.toFile()
                }
            val builder =
                ProcessBuilder(listOf(executable) + command.arguments)
                    .directory(workingDirectory)
                    .redirectOutput(output.toFile())
                    .redirectError(error.toFile())
            phase = ProcessPhase.LAUNCHING
            process = builder.start()
            phase = ProcessPhase.RUNNING
            process.outputStream.close()
            val timeout = effectiveTimeout(command.timeout)
            val completed = process.waitFor(timeout.inWholeMilliseconds, TimeUnit.MILLISECONDS)
            if (!completed) {
                terminate(process)
                throw ProcessException("The command timed out after $timeout.")
            }
            return ProcessResult(
                exitCode = process.exitValue(),
                standardOutput = Files.readString(output, StandardCharsets.UTF_8),
                standardError = Files.readString(error, StandardCharsets.UTF_8),
            )
        } catch (invalid: InvalidPathException) {
            throw ProcessException("The command has an invalid working directory.", invalid)
        } catch (failure: IOException) {
            throw failure.forPhase(phase, executable, workingDirectoryPath)
        } catch (failure: InterruptedException) {
            process?.let(::terminate)
            Thread.currentThread().interrupt()
            throw ProcessException("The command was interrupted.", failure)
        } finally {
            output?.let(::deleteQuietly)
            error?.let(::deleteQuietly)
        }
    }

    private fun IOException.forPhase(
        phase: ProcessPhase,
        executable: String,
        workingDirectory: Path?,
    ): ProcessException =
        when (phase) {
            ProcessPhase.PREPARING -> {
                ProcessException(
                    "Could not prepare the process output files for '$executable'.",
                    this,
                )
            }

            ProcessPhase.LAUNCHING -> {
                if (workingDirectory != null && !Files.isDirectory(workingDirectory)) {
                    ProcessException(
                        "The command has an invalid working directory: " +
                            "'$workingDirectory'.",
                        this,
                    )
                } else {
                    ProcessUnavailableException("Could not run '$executable'.", this)
                }
            }

            ProcessPhase.RUNNING -> {
                ProcessException(
                    "The process boundary failed while handling '$executable'.",
                    this,
                )
            }
        }

    private fun deleteQuietly(path: Path) {
        try {
            Files.deleteIfExists(path)
        } catch (_: IOException) {
            // Cleanup must not replace the command's primary result or failure.
        }
    }

    private fun effectiveTimeout(requested: Duration?): Duration {
        val configured = requested ?: DEFAULT_TIMEOUT
        val deadline = inspectionDeadline.get() ?: return configured
        val remaining = (deadline - System.nanoTime()).coerceAtLeast(0L).nanoseconds
        return minOf(configured, remaining)
    }
}

private fun terminate(process: Process) {
    val deadline = System.nanoTime() + TERMINATION_TIMEOUT_NANOS
    val descendants = mutableSetOf<ProcessHandle>()
    repeat(TERMINATION_ROUNDS) {
        descendants += process.currentDescendants()
        descendants.filter { descendant -> descendant.isAlive }.forEach { descendant ->
            descendant.destroyForcibly()
        }
        process.destroyForcibly()
        awaitTermination(process, deadline)
        descendants.forEach { descendant -> awaitTermination(descendant, deadline) }
    }
}

private fun Process.currentDescendants(): List<ProcessHandle> =
    descendants()
        .iterator()
        .asSequence()
        .toList()

private fun awaitTermination(
    process: Process,
    deadline: Long,
) {
    val remaining = (deadline - System.nanoTime()).coerceAtLeast(0L)
    try {
        process.waitFor(remaining, TimeUnit.NANOSECONDS)
    } catch (_: InterruptedException) {
        Thread.currentThread().interrupt()
    }
}

private fun awaitTermination(
    handle: ProcessHandle,
    deadline: Long,
) {
    val remaining = (deadline - System.nanoTime()).coerceAtLeast(0L)
    try {
        handle.onExit().get(remaining, TimeUnit.NANOSECONDS)
    } catch (_: TimeoutException) {
        return
    } catch (_: ExecutionException) {
        return
    } catch (_: InterruptedException) {
        Thread.currentThread().interrupt()
    }
}

private enum class ProcessPhase {
    PREPARING,
    LAUNCHING,
    RUNNING,
}

private val DEFAULT_TIMEOUT: Duration = 1.minutes
private const val TERMINATION_ROUNDS = 3
private const val TERMINATION_TIMEOUT_NANOS = 10_000_000_000L
