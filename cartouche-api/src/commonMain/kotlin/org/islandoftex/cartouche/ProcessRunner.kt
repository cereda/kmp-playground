// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche

import kotlin.time.Duration

/**
 * An invocation of an external inspection command.
 *
 * The process runner owns its default physical executable. A command may
 * override that executable, which lets one runner serve backends that use
 * different tools.
 *
 * @property arguments the command's arguments, without shell quoting.
 * @property executable an optional executable overriding the runner's
 *   default.
 * @property standardInput optional UTF-8 text sent to the command.
 * @property workingDirectory an optional working directory for the
 *   command.
 * @property timeout an optional timeout for the command.
 */
public data class ProcessCommand(
    public val arguments: List<String>,
    public val executable: String? = null,
    public val standardInput: String? = null,
    public val workingDirectory: String? = null,
    public val timeout: Duration? = null,
)

/**
 * The complete result of an external command.
 *
 * @property exitCode the command's exit code.
 * @property standardOutput the command's standard output.
 * @property standardError the command's standard error.
 */
public data class ProcessResult(
    public val exitCode: Int,
    public val standardOutput: String,
    public val standardError: String,
)

/**
 * The process boundary used by Cartouche.
 *
 * Implementations receive the command's arguments separately; no shell is
 * involved. A command can override the runner's default executable.
 */
public fun interface ProcessRunner {
    /**
     * Runs one external command and captures its complete answer.
     *
     * @param command the command to run.
     * @return the command's exit code and captured streams.
     * @throws ProcessUnavailableException when the command cannot be launched.
     * @throws ProcessException when the process boundary itself fails.
     */
    public fun run(command: ProcessCommand): ProcessResult
}
