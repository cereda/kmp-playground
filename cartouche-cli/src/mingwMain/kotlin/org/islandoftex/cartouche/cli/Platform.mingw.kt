// SPDX-License-Identifier: BSD-3-Clause
@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package org.islandoftex.cartouche.cli

import com.github.ajalt.mordant.platform.MultiplatformSystem
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.UIntVar
import kotlinx.cinterop.UShortVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.set
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.value
import platform.windows.CloseHandle
import platform.windows.CreateFileW
import platform.windows.CreateProcessW
import platform.windows.ERROR_BROKEN_PIPE
import platform.windows.ERROR_HANDLE_EOF
import platform.windows.FILE_ATTRIBUTE_NORMAL
import platform.windows.FILE_SHARE_DELETE
import platform.windows.FILE_SHARE_READ
import platform.windows.FILE_SHARE_WRITE
import platform.windows.GENERIC_READ
import platform.windows.GetConsoleMode
import platform.windows.GetConsoleOutputCP
import platform.windows.GetExitCodeProcess
import platform.windows.GetLastError
import platform.windows.GetStdHandle
import platform.windows.INFINITE
import platform.windows.INVALID_HANDLE_VALUE
import platform.windows.OPEN_EXISTING
import platform.windows.PROCESS_INFORMATION
import platform.windows.ReadFile
import platform.windows.STARTF_USESTDHANDLES
import platform.windows.STARTUPINFOW
import platform.windows.STD_ERROR_HANDLE
import platform.windows.STD_INPUT_HANDLE
import platform.windows.STD_OUTPUT_HANDLE
import platform.windows.WaitForSingleObject

internal actual fun platformRequestFileSystem(): RequestFileSystem = MingwRequestFileSystem

internal actual fun platformEditorLauncher(): EditorLauncher = MingwEditorLauncher()

internal actual fun platformReplInput(): ReplInput = MingwReplInput()

internal actual fun preparePlatformCliRuntime(): PlatformCliRuntime =
    PlatformCliRuntime(
        environment = platformCliEnvironment,
        streamsAdapted = false,
        outputEncoding = defaultTerminalEncoding(),
    )

internal actual fun defaultTerminalEncoding(): TerminalEncoding {
    val codepage = GetConsoleOutputCP()
    if (codepage != 0u && codepage != UTF8_CODEPAGE.toUInt()) {
        return AsciiTerminalEncoding
    }
    return TerminalUnicode.encodingForLocale(
        lcAll = MultiplatformSystem.readEnvironmentVariable("LC_ALL"),
        lcCtype = MultiplatformSystem.readEnvironmentVariable("LC_CTYPE"),
        lang = MultiplatformSystem.readEnvironmentVariable("LANG"),
    )
}

internal object MingwRequestFileSystem : RequestFileSystem {
    @Suppress("ReturnCount")
    override fun readFile(path: String): RequestFileRead {
        if (path.any { character -> character == '\u0000' }) {
            return RequestFileRead.Failed(RequestReadFailure.INVALID_PATH)
        }
        val handle =
            CreateFileW(
                path,
                GENERIC_READ,
                FILE_SHARE_READ.toUInt() or FILE_SHARE_WRITE.toUInt() or FILE_SHARE_DELETE.toUInt(),
                null,
                OPEN_EXISTING.toUInt(),
                FILE_ATTRIBUTE_NORMAL.toUInt(),
                null,
            )
        if (handle == null || handle == INVALID_HANDLE_VALUE) {
            return RequestFileRead.Failed(RequestReadFailure.UNREADABLE)
        }
        return try {
            val bytes = readHandle(handle) ?: return RequestFileRead.Failed(RequestReadFailure.UNREADABLE)
            RequestFileRead.Bytes(bytes)
        } finally {
            CloseHandle(handle)
        }
    }

    override fun readStdin(): ByteArray? {
        val handle = GetStdHandle(STD_INPUT_HANDLE)
        if (handle == null || handle == INVALID_HANDLE_VALUE) {
            return null
        }
        return readHandle(handle)
    }

    @Suppress("ReturnCount")
    private fun readHandle(handle: platform.windows.HANDLE?): ByteArray? {
        val bytes = mutableListOf<Byte>()
        memScoped {
            val buffer = allocArray<ByteVar>(READ_BUFFER_SIZE)
            val count = alloc<UIntVar>()
            var done = false
            while (!done) {
                val read = ReadFile(handle, buffer, READ_BUFFER_SIZE.toUInt(), count.ptr, null)
                if (read == 0) {
                    val error = GetLastError()
                    done = error == ERROR_BROKEN_PIPE.toUInt() || error == ERROR_HANDLE_EOF.toUInt()
                    if (!done) {
                        return null
                    }
                } else {
                    val size = count.value.toInt()
                    if (size == 0) {
                        done = true
                    } else {
                        repeat(size) { index -> bytes += buffer[index] }
                    }
                }
            }
        }
        return bytes.toByteArray()
    }

    private const val READ_BUFFER_SIZE = 8192
}

internal class MingwReplInput : ReplInput {
    private val interactiveFlag =
        isConsoleHandle(GetStdHandle(STD_INPUT_HANDLE)) &&
            isConsoleHandle(GetStdHandle(STD_OUTPUT_HANDLE))
    private val editor =
        if (interactiveFlag) {
            platformReplTerminal()?.let { terminal -> ReplLineEditor(terminal) }
        } else {
            null
        }

    override val interactive: Boolean = interactiveFlag

    override val supportsLineEditing: Boolean
        get() = editor != null

    private val delegate =
        BufferedLineReplInput {
            val handle = GetStdHandle(STD_INPUT_HANDLE)
            if (handle == null || handle == INVALID_HANDLE_VALUE) {
                REPL_READ_FAILURE
            } else {
                memScoped {
                    val buffer = allocArray<ByteVar>(1)
                    val count = alloc<UIntVar>()
                    val read = ReadFile(handle, buffer, 1u, count.ptr, null)
                    when {
                        read == 0 -> {
                            val error = GetLastError()
                            if (error == ERROR_BROKEN_PIPE.toUInt() || error == ERROR_HANDLE_EOF.toUInt()) {
                                REPL_READ_EOF
                            } else {
                                REPL_READ_FAILURE
                            }
                        }

                        count.value.toInt() == 0 -> {
                            REPL_READ_EOF
                        }

                        else -> {
                            buffer[0].toInt() and BYTE_MASK
                        }
                    }
                }
            }
        }

    override fun readLine(): ReplRead = delegate.readLine()

    override fun readEditedLine(prompt: String): ReplRead = editor?.edit(prompt) ?: delegate.readLine()

    private fun isConsoleHandle(handle: platform.windows.HANDLE?): Boolean {
        if (handle == null || handle == INVALID_HANDLE_VALUE) {
            return false
        }
        return memScoped {
            val mode = alloc<UIntVar>()
            GetConsoleMode(handle, mode.ptr) != 0
        }
    }

    private companion object {
        const val BYTE_MASK = 0xFF
    }
}

internal class MingwEditorLauncher : EditorLauncher {
    override fun launch(
        executable: String,
        arguments: List<String>,
    ): Int =
        memScoped {
            val commandLine = buildCommandLine(executable, arguments)
            val wideCommandLine = allocArray<UShortVar>(commandLine.length + 1)
            commandLine.forEachIndexed { index, character -> wideCommandLine[index] = character.code.toUShort() }
            wideCommandLine[commandLine.length] = 0u
            val startup = alloc<STARTUPINFOW>()
            startup.cb = sizeOf<STARTUPINFOW>().toUInt()
            startup.dwFlags = STARTF_USESTDHANDLES.toUInt()
            startup.hStdInput = GetStdHandle(STD_INPUT_HANDLE)
            startup.hStdOutput = GetStdHandle(STD_OUTPUT_HANDLE)
            startup.hStdError = GetStdHandle(STD_ERROR_HANDLE)
            val process = alloc<PROCESS_INFORMATION>()
            val applicationName: String? = null
            val currentDirectory: String? = null
            val created =
                CreateProcessW(
                    lpApplicationName = applicationName,
                    lpCommandLine = wideCommandLine,
                    lpProcessAttributes = null,
                    lpThreadAttributes = null,
                    bInheritHandles = 1,
                    dwCreationFlags = 0u,
                    lpEnvironment = null,
                    lpCurrentDirectory = currentDirectory,
                    lpStartupInfo = startup.ptr,
                    lpProcessInformation = process.ptr,
                )
            if (created == 0) {
                throw CliFailureException(
                    ExitCode.MISSING_ASSET,
                    "The editor '$executable' could not be started.",
                )
            }
            try {
                if (WaitForSingleObject(process.hProcess, INFINITE) != 0u) {
                    throw CliFailureException(
                        ExitCode.TOOL_FAILURE,
                        "The editor '$executable' could not be waited for.",
                    )
                }
                val exitCode = alloc<UIntVar>()
                if (GetExitCodeProcess(process.hProcess, exitCode.ptr) == 0) {
                    throw CliFailureException(
                        ExitCode.TOOL_FAILURE,
                        "The editor '$executable' could not be waited for.",
                    )
                }
                exitCode.value.toInt()
            } finally {
                CloseHandle(process.hThread)
                CloseHandle(process.hProcess)
            }
        }

    private fun buildCommandLine(
        executable: String,
        arguments: List<String>,
    ): String = (listOf(executable) + arguments).joinToString(" ") { argument -> quoteArgument(argument) }

    private fun quoteArgument(argument: String): String {
        val needsQuotes =
            argument.isEmpty() ||
                argument.any { character -> character == ' ' || character == '\t' || character == '"' }
        if (!needsQuotes) {
            return argument
        }
        val quoted = StringBuilder("\"")
        var backslashes = 0
        for (character in argument) {
            when (character) {
                '\\' -> {
                    backslashes += 1
                }

                '"' -> {
                    quoted.append("\\".repeat(backslashes * 2 + 1))
                    quoted.append('"')
                    backslashes = 0
                }

                else -> {
                    quoted.append("\\".repeat(backslashes))
                    quoted.append(character)
                    backslashes = 0
                }
            }
        }
        quoted.append("\\".repeat(backslashes * 2))
        quoted.append('"')
        return quoted.toString()
    }
}

private const val UTF8_CODEPAGE = 65001
