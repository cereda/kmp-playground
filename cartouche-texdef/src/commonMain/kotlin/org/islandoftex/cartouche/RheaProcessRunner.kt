// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche

import org.islandoftex.rhea.Rhea
import org.islandoftex.rhea.RunOptions
import org.islandoftex.rhea.Stdin
import kotlin.time.Duration
import org.islandoftex.rhea.ProcessException as RheaProcessException
import org.islandoftex.rhea.ProcessResult as RheaProcessResult

/**
 * The default process runner, backed by Rhea.
 *
 * The configured [executable] is the physical command used when a
 * [ProcessCommand] does not override it. This keeps a custom executable
 * path useful while allowing future backends to invoke other tools.
 *
 * @property executable the runner's default executable name or path.
 */
public class RheaProcessRunner internal constructor(
    public val executable: String,
    private val launcher: RheaLauncher,
) : ProcessRunner {
    /**
     * Creates a runner for external commands.
     *
     * @param executable the runner's default executable name or path.
     */
    public constructor(executable: String = "texdef") :
        this(executable, DefaultRheaLauncher)

    /**
     * Runs one command through the configured process boundary.
     *
     * @param command the command and its launch details.
     * @return the command's exit code and captured streams.
     * @throws ProcessUnavailableException when the command cannot be launched.
     * @throws ProcessException when the process boundary fails after launch or
     *   destroys the command.
     */
    override fun run(command: ProcessCommand): ProcessResult {
        val launch =
            ProcessLaunch(
                executable = command.executable ?: executable,
                arguments = command.arguments,
                standardInput = command.standardInput,
                workingDirectory = command.workingDirectory,
                timeout = command.timeout,
            )
        if (launch.executable.isBlank()) {
            throw ProcessUnavailableException("The command executable is blank.")
        }
        val result =
            try {
                launcher.run(launch)
            } catch (failure: RheaLaunchException) {
                throw ProcessUnavailableException(
                    "The command ${launch.executable} could not run: ${failure.message}",
                    failure.cause ?: failure,
                )
            } catch (failure: RheaProcessException) {
                throw ProcessException(
                    "The process boundary failed while running ${launch.executable}: " +
                        failure.message.orEmpty(),
                    failure,
                )
            }
        return when (result) {
            is RheaProcessResult.Completed -> {
                ProcessResult(
                    exitCode = result.exitCode,
                    standardOutput = result.stdout ?: result.output,
                    standardError = result.stderr.orEmpty(),
                )
            }

            is RheaProcessResult.Destroyed -> {
                throw ProcessException(
                    "The command ${launch.executable} was destroyed by the process boundary: " +
                        result.reason.name,
                )
            }
        }
    }
}

/** One normalized process launch passed across the Rhea boundary. */
internal data class ProcessLaunch(
    val executable: String,
    val arguments: List<String>,
    val standardInput: String?,
    val workingDirectory: String?,
    val timeout: Duration?,
)

/** The Rhea boundary behind the public runner, kept injectable for tests. */
internal fun interface RheaLauncher {
    /**
     * Runs one command through Rhea.
     *
     * @throws RheaLaunchException when the command cannot be launched.
     */
    public fun run(launch: ProcessLaunch): RheaProcessResult
}

/** The production Rhea launcher. */
internal object DefaultRheaLauncher : RheaLauncher {
    override fun run(launch: ProcessLaunch): RheaProcessResult =
        try {
            Rhea.run(
                executable = launch.executable,
                args = launch.arguments,
                options = rheaOptions(launch),
            )
        } catch (failure: RheaProcessException) {
            throw failure.cartoucheFailure(hasWorkingDirectory = launch.workingDirectory != null)
        }
}

/**
 * Classifies one Rhea boundary failure.
 *
 * Rhea 0.2.3 deliberately uses one exception type for launch refusals and
 * for failures after the child boundary has started. Its platform messages
 * are the only phase information exposed by that API, so Cartouche keeps
 * the recognition narrow and maps every unrecognized failure to the
 * ordinary process-boundary taxonomy. A configured working directory also
 * makes JVM and Windows launch diagnostics ambiguous, so those failures stay
 * ordinary boundary failures.
 */
internal fun RheaProcessException.cartoucheFailure(hasWorkingDirectory: Boolean = false): Exception =
    if (isLaunchRefusal(hasWorkingDirectory)) {
        RheaLaunchException(this)
    } else {
        this
    }

private fun RheaProcessException.isLaunchRefusal(hasWorkingDirectory: Boolean): Boolean {
    val message = message.orEmpty()
    return message.startsWith("The executable is blank") ||
        message.contains("could not execute (is it in the system path?)") ||
        (!hasWorkingDirectory && message.contains(" could not run:")) ||
        (!hasWorkingDirectory && message.startsWith("CreateProcessW failed for "))
}

/** A Rhea failure that occurred before the command could be launched. */
internal class RheaLaunchException(
    cause: RheaProcessException,
) : Exception(cause.message, cause)

/** Maps Cartouche's launch details to Rhea's process options. */
internal fun rheaOptions(launch: ProcessLaunch): RunOptions =
    RunOptions(
        stdin =
            launch.standardInput?.let {
                Stdin.From(it.encodeToByteArray())
            } ?: Stdin.Closed,
        directory = launch.workingDirectory,
        timeout = launch.timeout,
    )
