// SPDX-License-Identifier: BSD-3-Clause
@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package org.islandoftex.cartouche.cli

import kotlinx.cinterop.CPointed
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.posix._read
import platform.posix._write
import platform.posix.isatty
import platform.windows.CONSOLE_SCREEN_BUFFER_INFO
import platform.windows.DWORDVar
import platform.windows.ENABLE_ECHO_INPUT
import platform.windows.ENABLE_LINE_INPUT
import platform.windows.ENABLE_PROCESSED_INPUT
import platform.windows.GetConsoleMode
import platform.windows.GetConsoleScreenBufferInfo
import platform.windows.GetStdHandle
import platform.windows.STD_INPUT_HANDLE
import platform.windows.STD_OUTPUT_HANDLE
import platform.windows.SetConsoleMode

internal fun windowsRawInputMode(original: UInt): UInt =
    (
        original and
            (ENABLE_ECHO_INPUT or ENABLE_LINE_INPUT or ENABLE_PROCESSED_INPUT)
                .toUInt()
                .inv()
    ) or ENABLE_VIRTUAL_TERMINAL_INPUT_MODE

internal fun windowsVtOutputMode(original: UInt): UInt = original or ENABLE_VIRTUAL_TERMINAL_PROCESSING_MODE

private class SavedConsoleModes(
    val input: UInt,
    val output: UInt,
)

private object MingwReplTerminal : ReplTerminal {
    override fun enableRawMode(): ReplRawState? =
        memScoped {
            val inputMode = alloc<DWORDVar>()
            val outputMode = alloc<DWORDVar>()
            if (GetConsoleMode(stdInput(), inputMode.ptr) == 0) {
                return null
            }
            if (GetConsoleMode(stdOutput(), outputMode.ptr) == 0) {
                return null
            }
            val originalInput = inputMode.value
            val originalOutput = outputMode.value
            if (SetConsoleMode(stdInput(), windowsRawInputMode(originalInput)) == 0) {
                return null
            }
            if (SetConsoleMode(stdOutput(), windowsVtOutputMode(originalOutput)) == 0) {
                SetConsoleMode(stdInput(), originalInput)
                return null
            }
            ReplRawState(SavedConsoleModes(originalInput, originalOutput))
        }

    override fun restore(state: ReplRawState) {
        val saved = state.handle as? SavedConsoleModes ?: return
        SetConsoleMode(stdInput(), saved.input)
        SetConsoleMode(stdOutput(), saved.output)
    }

    override fun readByte(): Int {
        val buffer = ByteArray(1)
        val count = buffer.usePinned { pinned -> _read(0, pinned.addressOf(0), 1u) }
        return when {
            count > 0 -> buffer[0].toInt() and BYTE_MASK
            count == 0 -> REPL_READ_EOF
            else -> REPL_READ_FAILURE
        }
    }

    override fun write(bytes: ByteArray) {
        if (bytes.isEmpty()) {
            return
        }
        bytes.usePinned { pinned -> _write(1, pinned.addressOf(0), bytes.size.convert()) }
    }

    override fun width(): Int =
        memScoped {
            val info = alloc<CONSOLE_SCREEN_BUFFER_INFO>()
            if (GetConsoleScreenBufferInfo(stdOutput(), info.ptr) != 0) {
                val columns = info.srWindow.Right - info.srWindow.Left + 1
                if (columns > 0) {
                    return columns
                }
            }
            DEFAULT_WIDTH
        }

    private const val BYTE_MASK = 0xFF
    private const val DEFAULT_WIDTH = 80
}

private const val ENABLE_VIRTUAL_TERMINAL_PROCESSING_MODE: UInt = 0x0004u
private const val ENABLE_VIRTUAL_TERMINAL_INPUT_MODE: UInt = 0x0200u

private fun stdInput(): CPointer<out CPointed>? = GetStdHandle(STD_INPUT_HANDLE)

private fun stdOutput(): CPointer<out CPointed>? = GetStdHandle(STD_OUTPUT_HANDLE)

internal actual fun platformReplTerminal(): ReplTerminal? =
    if (isatty(0) == 1 && isatty(1) == 1) {
        MingwReplTerminal
    } else {
        null
    }
