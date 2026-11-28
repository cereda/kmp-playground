// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.wayfinder

/**
 * Runs external commands and captures their output. The process
 * boundary of the library lives here; everything above it speaks
 * ports, so the kpsewhich output parsing stays testable without
 * spawning processes. The single abstract method makes the fakes
 * lambdas (the fun interface idiom).
 */
public fun interface ProcessRunner {
    /**
     * Gets the command output based on the provided [command].
     * @return a list of strings denoting the execution output.
     * @throws ProcessException when the command cannot spawn or the
     * pipeline fails; the command's own failure (a non-zero exit)
     * is not an error of the boundary.
     */
    public fun getCommandOutput(command: List<String>): List<String>
}

/**
 * The process boundary's failure: the spawn itself failed (the
 * command is missing, the platform refused the call), as opposed
 * to the command running and answering badly.
 */
public class ProcessException(
    message: String,
    cause: Throwable? = null,
) : RuntimeException(message, cause)
