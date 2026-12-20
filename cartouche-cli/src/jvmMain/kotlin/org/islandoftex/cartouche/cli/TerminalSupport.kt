// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cli

import com.sun.jna.Library
import com.sun.jna.Native
import java.io.FileDescriptor
import java.io.FileOutputStream
import java.io.PrintStream
import java.nio.charset.Charset

/** JVM terminal encoding backed by a [Charset]. */
internal class CharsetTerminalEncoding(
    private val charset: Charset,
) : TerminalEncoding {
    override fun canEncode(text: String): Boolean =
        runCatching {
            charset.newEncoder().canEncode(text)
        }.getOrDefault(false)
}

/**
 * Encoding-based Unicode capability detection for the JVM terminal.
 *
 * Font coverage cannot be probed reliably, so auto mode combines the terminal
 * interactivity and `TERM` state with the output encoding's ability to carry
 * Cartouche's complete glyph vocabulary. A stream adapted to UTF-8 on Windows
 * is treated as Unicode-capable without consulting the platform code page.
 */
internal object TerminalUnicodeSupport {
    /** Returns whether [charset] can encode every Cartouche glyph. */
    fun supportsGlyphs(charset: Charset): Boolean = TerminalUnicode.supportsGlyphs(CharsetTerminalEncoding(charset))

    /** Resolves the character set used by the JVM standard output stream. */
    fun defaultOutputCharset(): Charset =
        sequenceOf(
            System.getProperty("stdout.encoding"),
            System.getProperty("sun.stdout.encoding"),
        ).mapNotNull { name -> name?.let { runCatching { Charset.forName(it) }.getOrNull() } }
            .firstOrNull()
            ?: Charset.defaultCharset()

    /** Resolves whether auto mode may emit Unicode glyphs. */
    @Suppress("LongParameterList")
    fun autoUnicodeAvailable(
        interactive: Boolean,
        term: String?,
        outputCharset: Charset,
        streamsAdapted: Boolean,
    ): Boolean =
        TerminalUnicode.autoUnicodeAvailable(
            interactive = interactive,
            term = term,
            outputEncoding = CharsetTerminalEncoding(outputCharset),
            streamsAdapted = streamsAdapted,
        )
}

/** Native Windows console codepage borrowing used by the UTF-8 stream setup. */
internal interface ConsoleCodepage {
    /** Reads the current console output codepage, or zero on refusal. */
    fun getOutputCodepage(): Int

    /** Sets the console output codepage, returning non-zero on success. */
    fun setOutputCodepage(codepage: Int): Int
}

/** Best-effort JNA access to the Windows console output codepage. */
internal object JnaConsoleCodepage : ConsoleCodepage {
    override fun getOutputCodepage(): Int = runCatching { kernel32().GetConsoleOutputCP() }.getOrDefault(0)

    override fun setOutputCodepage(codepage: Int): Int =
        runCatching {
            kernel32().SetConsoleOutputCP(codepage)
        }.getOrDefault(0)

    private fun kernel32(): Kernel32 = Native.load("kernel32", Kernel32::class.java)

    @Suppress("FunctionName")
    private interface Kernel32 : Library {
        fun GetConsoleOutputCP(): Int

        fun SetConsoleOutputCP(codepage: Int): Int
    }
}

/**
 * Adapts Windows standard streams to UTF-8 behind a Unix-style terminal claim.
 *
 * The adaptation follows Arara's conservative pattern: it only triggers when
 * the JVM reports Windows and the environment carries `TERM`; attached
 * consoles borrow codepage 65001 and restore it through a shutdown hook; any
 * refusal leaves the JVM streams untouched.
 */
internal object WindowsTerminalStreams {
    /** The platform UTF-8 output codepage. */
    const val UTF8_CODEPAGE: Int = 65001

    /** Returns whether the Windows stream adaptation should run. */
    fun shouldSpeakUtf8(
        osName: String,
        term: String?,
    ): Boolean = osName.contains("win", ignoreCase = true) && term != null

    /**
     * Adapts standard output and error when running behind a Windows terminal
     * claim. Returns true only when both streams were replaced.
     */
    @Suppress("LongParameterList")
    fun adaptForTerminal(
        osName: String = System.getProperty("os.name").orEmpty(),
        term: String? = System.getenv("TERM"),
        consoleAttached: Boolean = System.console() != null,
        codepage: ConsoleCodepage = JnaConsoleCodepage,
        setOut: (PrintStream) -> Unit = System::setOut,
        setErr: (PrintStream) -> Unit = System::setErr,
        addShutdownHook: (Thread) -> Unit = { hook -> Runtime.getRuntime().addShutdownHook(hook) },
        openOut: () -> PrintStream = { utf8Stream(FileDescriptor.out) },
        openErr: () -> PrintStream = { utf8Stream(FileDescriptor.err) },
    ): Boolean =
        shouldSpeakUtf8(osName, term) &&
            adaptClaimedStreams(
                consoleAttached = consoleAttached,
                codepage = codepage,
                setOut = setOut,
                setErr = setErr,
                addShutdownHook = addShutdownHook,
                openOut = openOut,
                openErr = openErr,
            )

    @Suppress("LongParameterList")
    private fun adaptClaimedStreams(
        consoleAttached: Boolean,
        codepage: ConsoleCodepage,
        setOut: (PrintStream) -> Unit,
        setErr: (PrintStream) -> Unit,
        addShutdownHook: (Thread) -> Unit,
        openOut: () -> PrintStream,
        openErr: () -> PrintStream,
    ): Boolean {
        val previous =
            if (consoleAttached) {
                borrowConsoleCodepage(codepage) ?: return false
            } else {
                null
            }
        if (previous != null) {
            addShutdownHook(
                Thread {
                    runCatching { codepage.setOutputCodepage(previous) }
                },
            )
        }
        setOut(openOut())
        setErr(openErr())
        return true
    }

    private fun borrowConsoleCodepage(codepage: ConsoleCodepage): Int? =
        runCatching {
            val previous = codepage.getOutputCodepage()
            if (previous == 0 || codepage.setOutputCodepage(UTF8_CODEPAGE) == 0) {
                null
            } else {
                previous
            }
        }.getOrNull()

    private fun utf8Stream(descriptor: FileDescriptor): PrintStream =
        PrintStream(
            FileOutputStream(descriptor),
            true,
            Charsets.UTF_8,
        )
}
