// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche

/** A recording process boundary whose answers are supplied by a test. */
internal class FakeProcessRunner(
    private val answer: (ProcessCommand) -> ProcessResult,
) : ProcessRunner {
    /** Every command the boundary received, in call order. */
    val commands: MutableList<ProcessCommand> = mutableListOf()

    override fun run(command: ProcessCommand): ProcessResult {
        commands += command
        return answer(command)
    }
}

/** Creates a runner that always answers with [result]. */
internal fun fakeRunner(result: ProcessResult = success()): FakeProcessRunner = FakeProcessRunner { result }

/** Creates a successful process result. */
internal fun success(
    standardOutput: String = "",
    standardError: String = "",
    exitCode: Int = 0,
): ProcessResult =
    ProcessResult(
        exitCode = exitCode,
        standardOutput = standardOutput,
        standardError = standardError,
    )
