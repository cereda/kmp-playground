// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cli

/** One line-oriented read from REPL standard input. */
internal sealed interface ReplRead {
    data class Line(
        val text: String,
    ) : ReplRead

    data object End : ReplRead

    data object MalformedUtf8 : ReplRead

    data object Failure : ReplRead
}

/** Host line input for the line-oriented REPL. */
internal interface ReplInput {
    /** Whether both input and output are attached to an interactive terminal. */
    val interactive: Boolean
        get() = false

    fun readLine(): ReplRead
}

/** Lazily creates a REPL input on the first read. */
internal class LazyReplInput(
    private val factory: () -> ReplInput,
) : ReplInput {
    private val delegate: ReplInput by lazy(LazyThreadSafetyMode.NONE) { factory() }

    override val interactive: Boolean
        get() = delegate.interactive

    override fun readLine(): ReplRead = delegate.readLine()
}

internal const val REPL_READ_EOF: Int = -1
internal const val REPL_READ_FAILURE: Int = -2

/** Shared strict-UTF-8 line assembly over a byte source. */
internal class BufferedLineReplInput(
    private val nextByte: () -> Int,
) : ReplInput {
    private val lineBytes = mutableListOf<Byte>()
    private var pendingLineFeed = false
    private var finished = false

    override fun readLine(): ReplRead {
        if (finished) {
            return ReplRead.End
        }
        lineBytes.clear()
        return readLineLoop()
    }

    @Suppress("ReturnCount")
    private fun readLineLoop(): ReplRead {
        while (true) {
            val value = nextByte()
            if (value == REPL_READ_FAILURE) {
                finished = true
                return ReplRead.Failure
            }
            if (value == REPL_READ_EOF) {
                finished = true
                return if (lineBytes.isEmpty()) ReplRead.End else decodeLine()
            }
            if (pendingLineFeed) {
                pendingLineFeed = false
                if (value == LINE_FEED) {
                    continue
                }
            }
            when (value) {
                LINE_FEED -> {
                    return decodeLine()
                }

                CARRIAGE_RETURN -> {
                    pendingLineFeed = true
                    return decodeLine()
                }

                else -> {
                    lineBytes += value.toByte()
                }
            }
        }
    }

    private fun decodeLine(): ReplRead =
        try {
            ReplRead.Line(lineBytes.toByteArray().decodeToString(throwOnInvalidSequence = true))
        } catch (_: CharacterCodingException) {
            ReplRead.MalformedUtf8
        }

    private companion object {
        const val LINE_FEED: Int = 10
        const val CARRIAGE_RETURN: Int = 13
    }
}

/** Result of running a line-oriented REPL session. */
internal sealed interface ReplOutcome {
    data class Completed(
        val exitCode: Int,
    ) : ReplOutcome

    data class Fatal(
        val message: String,
    ) : ReplOutcome
}

/** Headless line loop over injected input and line execution seams. */
internal class ReplSession(
    private val input: ReplInput,
    private val banner: (() -> Unit)? = null,
    private val prompt: (() -> Unit)? = null,
    private val executeLine: (String) -> Int,
) {
    @Suppress("ReturnCount")
    fun run(): ReplOutcome {
        val exitCodes = mutableListOf<Int>()
        banner?.invoke()
        while (true) {
            prompt?.invoke()
            when (val read = input.readLine()) {
                is ReplRead.Line -> {
                    val line = read.text.trim()
                    if (line == "exit" || line == "quit") {
                        return ReplOutcome.Completed(replExitCode(exitCodes))
                    }
                    if (line.isNotEmpty()) {
                        exitCodes += executeLine(line)
                    }
                }

                ReplRead.End -> {
                    return ReplOutcome.Completed(replExitCode(exitCodes))
                }

                ReplRead.MalformedUtf8 -> {
                    return ReplOutcome.Fatal("The repl input is not valid UTF-8.")
                }

                ReplRead.Failure -> {
                    return ReplOutcome.Fatal("The repl input could not be read.")
                }
            }
        }
    }
}

/** Applies the existing CLI batch precedence over REPL line exit codes. */
internal fun replExitCode(lineExitCodes: Iterable<Int>): Int {
    val codes = lineExitCodes.toSet()
    return when {
        ExitCode.USAGE.code in codes -> ExitCode.USAGE.code
        ExitCode.MISSING_ASSET.code in codes -> ExitCode.MISSING_ASSET.code
        ExitCode.TOOL_FAILURE.code in codes -> ExitCode.TOOL_FAILURE.code
        ExitCode.SEMANTIC_FAILURE.code in codes -> ExitCode.SEMANTIC_FAILURE.code
        else -> ExitCode.SUCCESS.code
    }
}
