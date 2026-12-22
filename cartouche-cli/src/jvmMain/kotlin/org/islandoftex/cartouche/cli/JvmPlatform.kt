// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cli

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import java.io.BufferedInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.Path
import kotlin.system.exitProcess

internal actual val platformIoDispatcher: CoroutineDispatcher = Dispatchers.IO

internal actual fun platformCliVersion(): String = JvmCliVersion.current

internal actual val platformCliEnvironment: CliEnvironment = JvmCliEnvironment

internal actual fun platformRequestFileSystem(): RequestFileSystem = JvmRequestFileSystem

internal actual fun platformEditorLauncher(): EditorLauncher = JvmEditorLauncher()

internal actual fun platformReplInput(): ReplInput = JvmReplInput()

internal actual fun platformCliPresentation(environment: CliEnvironment): CliPresentation =
    MordantCliPresentation(environment = environment)

internal actual fun preparePlatformCliRuntime(): PlatformCliRuntime {
    val streamsAdapted = WindowsTerminalStreams.adaptForTerminal()
    return PlatformCliRuntime(
        environment = JvmCliEnvironment,
        streamsAdapted = streamsAdapted,
        outputEncoding = defaultTerminalEncoding(),
    )
}

internal actual fun exitCliProcess(status: Int): Nothing = exitProcess(status)

internal actual fun defaultTerminalEncoding(): TerminalEncoding {
    val charset = TerminalUnicodeSupport.defaultOutputCharset()
    return CharsetTerminalEncoding(charset)
}

private object JvmCliVersion {
    val current: String =
        CartoucheCli::class.java.`package`?.implementationVersion ?: "development"
}

internal object JvmCliEnvironment : CliEnvironment {
    override fun variable(name: String): String? = System.getenv(name)
}

internal class JvmRequestLoader(
    private val fileSystem: RequestFileSystem = JvmRequestFileSystem,
) : RequestLoader by HostRequestLoader(fileSystem)

internal object JvmRequestFileSystem : RequestFileSystem {
    override fun readFile(path: String): RequestFileRead =
        try {
            RequestFileRead.Bytes(Files.readAllBytes(Path.of(path)))
        } catch (_: InvalidPathException) {
            RequestFileRead.Failed(RequestReadFailure.INVALID_PATH)
        } catch (_: IOException) {
            RequestFileRead.Failed(RequestReadFailure.UNREADABLE)
        } catch (_: SecurityException) {
            RequestFileRead.Failed(RequestReadFailure.UNREADABLE)
        }

    override fun readStdin(): ByteArray? =
        try {
            System.`in`.readBytes()
        } catch (_: IOException) {
            null
        }
}

internal class JvmReplInput(
    input: InputStream = System.`in`,
    terminal: ReplTerminal? = null,
) : ReplInput {
    private val buffered = BufferedInputStream(input)
    private val delegate =
        BufferedLineReplInput {
            try {
                buffered.read()
            } catch (_: IOException) {
                REPL_READ_FAILURE
            }
        }
    private val consoleInteractive = input === System.`in` && jvmConsoleInteractive(System.console())
    private val editingTerminal = terminal ?: if (consoleInteractive) platformReplTerminal() else null
    private val editor = editingTerminal?.let { terminal -> ReplLineEditor(terminal) }

    override val interactive: Boolean = consoleInteractive || terminal != null

    override val supportsLineEditing: Boolean
        get() = editor != null

    override fun readLine(): ReplRead = delegate.readLine()

    override fun readEditedLine(prompt: String): ReplRead = editor?.edit(prompt) ?: delegate.readLine()
}

/**
 * Returns whether the JVM console is attached to a terminal.
 *
 * JDK 22 and newer expose `Console.isTerminal()` because the console may be
 * present even when its streams are redirected; older JDKs only return a
 * console when a terminal is attached.
 */
internal fun jvmConsoleInteractive(console: Any?): Boolean {
    if (console == null) {
        return false
    }
    val terminal =
        try {
            console.javaClass.getMethod("isTerminal").invoke(console) as? Boolean
        } catch (_: ReflectiveOperationException) {
            null
        } catch (_: SecurityException) {
            null
        }
    return terminal ?: true
}

internal class JvmEditorLauncher : EditorLauncher {
    override fun launch(
        executable: String,
        arguments: List<String>,
    ): Int =
        try {
            val process =
                ProcessBuilder(listOf(executable) + arguments)
                    .inheritIO()
                    .start()
            process.waitFor()
        } catch (failure: IOException) {
            throw CliFailureException(
                ExitCode.MISSING_ASSET,
                "The editor '$executable' could not be started.",
                failure,
            )
        } catch (failure: InterruptedException) {
            Thread.currentThread().interrupt()
            throw CliFailureException(
                ExitCode.TOOL_FAILURE,
                "The editor '$executable' was interrupted.",
                failure,
            )
        }
}
