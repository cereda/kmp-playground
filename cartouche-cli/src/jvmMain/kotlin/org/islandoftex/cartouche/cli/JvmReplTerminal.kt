// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cli

import java.io.FileDescriptor
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

internal class JvmReplTerminal(
    private val stty: (String) -> String? = ::runJvmStty,
    private val input: () -> Int = { System.`in`.read() },
    private val writeBytes: (ByteArray) -> Unit = { bytes ->
        val output = FileOutputStream(FileDescriptor.out)
        output.write(bytes)
        output.flush()
    },
) : ReplTerminal {
    override fun enableRawMode(): ReplRawState? {
        val saved = stty("-g")?.takeIf { it.isNotEmpty() }
        return if (saved != null && stty("raw -echo") != null) ReplRawState(saved) else null
    }

    override fun restore(state: ReplRawState) {
        val saved = state.handle as? String ?: return
        stty(saved)
    }

    override fun readByte(): Int =
        try {
            val value = input()
            if (value < 0) REPL_READ_EOF else value and BYTE_MASK
        } catch (_: IOException) {
            REPL_READ_FAILURE
        }

    override fun write(bytes: ByteArray) {
        try {
            writeBytes(bytes)
        } catch (_: IOException) {
            // A failed repaint has no recovery path; read failures still surface through readByte.
        }
    }

    override fun width(): Int =
        stty("size")
            ?.split(' ')
            ?.getOrNull(1)
            ?.toIntOrNull()
            ?.takeIf { columns -> columns > 0 }
            ?: DEFAULT_WIDTH

    private companion object {
        const val BYTE_MASK = 0xFF
        const val DEFAULT_WIDTH = 80
    }
}

internal fun runJvmStty(
    command: String,
    start: (String) -> Process = { commandLine ->
        ProcessBuilder("sh", "-c", commandLine)
            .redirectErrorStream(true)
            .start()
    },
): String? =
    try {
        val process = start("stty $command < /dev/tty 2>/dev/null")
        if (!process.waitFor(STTY_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            process.waitFor(STTY_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            null
        } else {
            val outputText =
                process.inputStream
                    .readBytes()
                    .decodeToString()
                    .trim()
            if (process.exitValue() == 0) outputText else null
        }
    } catch (_: IOException) {
        null
    } catch (_: InterruptedException) {
        Thread.currentThread().interrupt()
        null
    }

internal fun selectJvmReplTerminal(
    interactive: Boolean,
    terminal: ReplTerminal,
): ReplTerminal? = if (interactive) terminal else null

internal actual fun platformReplTerminal(): ReplTerminal? =
    selectJvmReplTerminal(
        jvmConsoleInteractive(System.console()),
        JvmReplTerminal(),
    )

private const val STTY_TIMEOUT_SECONDS = 5L
