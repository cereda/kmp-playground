// SPDX-License-Identifier: BSD-3-Clause
@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package org.islandoftex.cartouche.cli

import com.github.ajalt.mordant.platform.MultiplatformSystem
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.cstr
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.set
import kotlinx.cinterop.value
import platform.posix.EINTR
import platform.posix.FILE
import platform.posix.X_OK
import platform.posix._exit
import platform.posix.access
import platform.posix.closedir
import platform.posix.execv
import platform.posix.fclose
import platform.posix.ferror
import platform.posix.fgetc
import platform.posix.fopen
import platform.posix.fork
import platform.posix.fread
import platform.posix.isatty
import platform.posix.opendir
import platform.posix.posix_errno
import platform.posix.waitpid
import kotlin.experimental.ExperimentalNativeApi

internal actual fun platformRequestFileSystem(): RequestFileSystem = PosixRequestFileSystem

internal actual fun platformEditorLauncher(): EditorLauncher = PosixEditorLauncher()

internal actual fun platformReplInput(): ReplInput = PosixReplInput()

internal actual fun preparePlatformCliRuntime(): PlatformCliRuntime =
    PlatformCliRuntime(
        environment = platformCliEnvironment,
        streamsAdapted = false,
        outputEncoding = defaultTerminalEncoding(),
    )

internal actual fun defaultTerminalEncoding(): TerminalEncoding =
    TerminalUnicode.encodingForLocale(
        lcAll = MultiplatformSystem.readEnvironmentVariable("LC_ALL"),
        lcCtype = MultiplatformSystem.readEnvironmentVariable("LC_CTYPE"),
        lang = MultiplatformSystem.readEnvironmentVariable("LANG"),
    )

internal object PosixRequestFileSystem : RequestFileSystem {
    @Suppress("ReturnCount")
    override fun readFile(path: String): RequestFileRead {
        if (path.any { character -> character == '\u0000' }) {
            return RequestFileRead.Failed(RequestReadFailure.INVALID_PATH)
        }
        val file = fopen(path, "rb") ?: return RequestFileRead.Failed(RequestReadFailure.UNREADABLE)
        return try {
            val bytes = readStream(file) ?: return RequestFileRead.Failed(RequestReadFailure.UNREADABLE)
            RequestFileRead.Bytes(bytes)
        } finally {
            fclose(file)
        }
    }

    override fun readStdin(): ByteArray? = readStream(platform.posix.stdin)

    @Suppress("ReturnCount")
    private fun readStream(stream: CPointer<FILE>?): ByteArray? {
        if (stream == null) {
            return null
        }
        val bytes = mutableListOf<Byte>()
        memScoped {
            val buffer = allocArray<ByteVar>(READ_BUFFER_SIZE)
            while (true) {
                val count = fread(buffer, 1uL, READ_BUFFER_SIZE.toULong(), stream).toInt()
                if (count <= 0) {
                    if (ferror(stream) != 0) {
                        return null
                    }
                    break
                }
                repeat(count) { index -> bytes += buffer[index] }
            }
        }
        return bytes.toByteArray()
    }

    private const val READ_BUFFER_SIZE = 8192
}

internal class PosixReplInput : ReplInput {
    private val delegate =
        BufferedLineReplInput {
            val value = fgetc(platform.posix.stdin)
            when {
                value >= 0 -> value
                ferror(platform.posix.stdin) != 0 -> REPL_READ_FAILURE
                else -> REPL_READ_EOF
            }
        }
    private val interactiveFlag = isatty(STDIN_FD) != 0 && isatty(STDOUT_FD) != 0
    private val editor =
        if (interactiveFlag) {
            platformReplTerminal()?.let { terminal -> ReplLineEditor(terminal) }
        } else {
            null
        }

    override val interactive: Boolean = interactiveFlag

    override val supportsLineEditing: Boolean
        get() = editor != null

    override fun readLine(): ReplRead = delegate.readLine()

    override fun readEditedLine(prompt: String): ReplRead = editor?.edit(prompt) ?: delegate.readLine()

    private companion object {
        const val STDIN_FD: Int = 0
        const val STDOUT_FD: Int = 1
    }
}

internal class PosixEditorLauncher : EditorLauncher {
    override fun launch(
        executable: String,
        arguments: List<String>,
    ): Int {
        val resolved =
            resolveExecutable(executable)
                ?: throw CliFailureException(
                    ExitCode.MISSING_ASSET,
                    "The editor '$executable' could not be started.",
                )
        val status =
            memScoped {
                val cArguments = (listOf(resolved) + arguments).map { argument -> argument.cstr.ptr }
                val argv = allocArray<CPointerVar<ByteVar>>(cArguments.size + 1)
                cArguments.forEachIndexed { index, pointer -> argv[index] = pointer }
                argv[cArguments.size] = null
                val pid = fork()
                if (pid < 0) {
                    throw CliFailureException(
                        ExitCode.MISSING_ASSET,
                        "The editor '$executable' could not be started.",
                    )
                }
                if (pid == 0) {
                    execv(resolved, argv)
                    _exit(CHILD_EXEC_FAILURE_STATUS)
                }
                waitForChild(pid, executable)
            }
        return exitStatus(status)
    }

    private fun waitForChild(
        pid: Int,
        executable: String,
    ): Int =
        memScoped {
            val status = alloc<IntVar>()
            while (true) {
                val result = waitpid(pid, status.ptr, 0)
                if (result == -1) {
                    if (posix_errno() == EINTR) {
                        continue
                    }
                    throw CliFailureException(
                        ExitCode.TOOL_FAILURE,
                        "The editor '$executable' could not be waited for.",
                    )
                }
                return@memScoped status.value
            }
            @Suppress("UNREACHABLE_CODE")
            error("unreachable")
        }

    private fun exitStatus(status: Int): Int {
        val signal = status and SIGNAL_MASK
        return if (signal == 0) {
            (status shr EXIT_SHIFT) and EXIT_MASK
        } else {
            SIGNAL_EXIT_BASE + signal
        }
    }

    @Suppress("ReturnCount")
    private fun resolveExecutable(executable: String): String? {
        if (executable.isEmpty() || '\u0000' in executable) {
            return null
        }
        if ('/' in executable) {
            return executable.takeIf(::isExecutable)
        }
        val path = MultiplatformSystem.readEnvironmentVariable("PATH").orEmpty()
        return path
            .split(':')
            .asSequence()
            .map { directory -> if (directory.isEmpty()) executable else "$directory/$executable" }
            .firstOrNull(::isExecutable)
    }

    private fun isExecutable(path: String): Boolean = access(path, X_OK) == 0 && !isDirectory(path)

    private fun isDirectory(path: String): Boolean {
        val directory = opendir(path) ?: return false
        closedir(directory)
        return true
    }

    private companion object {
        const val SIGNAL_MASK = 0x7F
        const val EXIT_SHIFT = 8
        const val EXIT_MASK = 0xFF
        const val SIGNAL_EXIT_BASE = 128
        const val CHILD_EXEC_FAILURE_STATUS = 127
    }
}
