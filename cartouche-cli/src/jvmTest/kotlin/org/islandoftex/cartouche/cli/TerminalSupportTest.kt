// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cli

import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.charset.StandardCharsets
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class TerminalSupportTest {
    @Test
    fun `encoding support probes the complete glyph vocabulary`() {
        assertTrue(TerminalUnicodeSupport.supportsGlyphs(StandardCharsets.UTF_8))
        assertFalse(TerminalUnicodeSupport.supportsGlyphs(StandardCharsets.US_ASCII))
        assertFalse(TerminalUnicodeSupport.supportsGlyphs(StandardCharsets.ISO_8859_1))
        val defaultCharset = TerminalUnicodeSupport.defaultOutputCharset()
        assertNotNull(defaultCharset)
        assertEquals(
            TerminalUnicodeSupport.supportsGlyphs(defaultCharset),
            defaultTerminalEncoding().canEncode(TerminalGlyphs.UNICODE_GLYPH_PROBE),
        )
    }

    @Test
    fun `auto unicode requires interactivity a usable TERM and encoding`() {
        assertFalse(
            TerminalUnicodeSupport.autoUnicodeAvailable(
                interactive = false,
                term = "xterm-256color",
                outputCharset = StandardCharsets.UTF_8,
                streamsAdapted = false,
            ),
        )
        assertFalse(
            TerminalUnicodeSupport.autoUnicodeAvailable(
                interactive = true,
                term = "DUMB",
                outputCharset = StandardCharsets.UTF_8,
                streamsAdapted = false,
            ),
        )
        assertTrue(
            TerminalUnicodeSupport.autoUnicodeAvailable(
                interactive = true,
                term = null,
                outputCharset = StandardCharsets.UTF_8,
                streamsAdapted = false,
            ),
        )
        assertTrue(
            TerminalUnicodeSupport.autoUnicodeAvailable(
                interactive = true,
                term = "xterm",
                outputCharset = StandardCharsets.US_ASCII,
                streamsAdapted = true,
            ),
        )
        assertFalse(
            TerminalUnicodeSupport.autoUnicodeAvailable(
                interactive = true,
                term = "xterm",
                outputCharset = StandardCharsets.US_ASCII,
                streamsAdapted = false,
            ),
        )
    }

    @Test
    fun `Windows stream adaptation keys only on Windows with a terminal claim`() {
        assertTrue(WindowsTerminalStreams.shouldSpeakUtf8("Windows 11", "xterm"))
        assertTrue(WindowsTerminalStreams.shouldSpeakUtf8("windows", ""))
        assertFalse(WindowsTerminalStreams.shouldSpeakUtf8("Windows 11", null))
        assertFalse(WindowsTerminalStreams.shouldSpeakUtf8("Linux", "xterm"))
        assertFalse(WindowsTerminalStreams.shouldSpeakUtf8("macOS", "xterm"))
    }

    @Test
    fun `non-Windows or unterminated streams stay untouched`() {
        val calls = mutableListOf<String>()
        val adapted =
            WindowsTerminalStreams.adaptForTerminal(
                osName = "Linux",
                term = "xterm",
                setOut = { calls += "out" },
                setErr = { calls += "err" },
                addShutdownHook = { calls += "hook" },
            )
        assertFalse(adapted)
        assertTrue(calls.isEmpty())

        val noTerm =
            WindowsTerminalStreams.adaptForTerminal(
                osName = "Windows 11",
                term = null,
                setOut = { calls += "out" },
                setErr = { calls += "err" },
                addShutdownHook = { calls += "hook" },
            )
        assertFalse(noTerm)
        assertTrue(calls.isEmpty())
    }

    @Test
    fun `Windows terminal adaptation rewraps streams in UTF-8 without a console`() {
        val calls = mutableListOf<String>()
        val fakeOut = PrintStream(ByteArrayOutputStream())
        val fakeErr = PrintStream(ByteArrayOutputStream())
        val adapted =
            WindowsTerminalStreams.adaptForTerminal(
                osName = "Windows 11",
                term = "xterm",
                consoleAttached = false,
                codepage = FakeCodepage(previous = 437),
                setOut = {
                    calls += "out"
                },
                setErr = {
                    calls += "err"
                },
                addShutdownHook = { calls += "hook" },
                openOut = { fakeOut },
                openErr = { fakeErr },
            )

        assertTrue(adapted)
        assertEquals(listOf("out", "err"), calls)
    }

    @Test
    fun `attached consoles borrow UTF-8 and restore the previous codepage`() {
        val calls = mutableListOf<String>()
        val codepage = FakeCodepage(previous = 437)
        var hook: Thread? = null
        val adapted =
            WindowsTerminalStreams.adaptForTerminal(
                osName = "Windows 11",
                term = "xterm",
                consoleAttached = true,
                codepage = codepage,
                setOut = { calls += "out" },
                setErr = { calls += "err" },
                addShutdownHook = { thread ->
                    hook = thread
                    calls += "hook"
                },
                openOut = { PrintStream(ByteArrayOutputStream()) },
                openErr = { PrintStream(ByteArrayOutputStream()) },
            )

        assertTrue(adapted)
        assertEquals(WindowsTerminalStreams.UTF8_CODEPAGE, codepage.current)
        assertEquals(listOf("hook", "out", "err"), calls)
        assertNotNull(hook)
        hook.run()
        assertEquals(437, codepage.current)
    }

    @Test
    fun `refused console codepage borrowing leaves streams untouched`() {
        val calls = mutableListOf<String>()
        val previousZero =
            WindowsTerminalStreams.adaptForTerminal(
                osName = "Windows 11",
                term = "xterm",
                consoleAttached = true,
                codepage = FakeCodepage(previous = 0),
                setOut = { calls += "out" },
                setErr = { calls += "err" },
                addShutdownHook = { calls += "hook" },
            )
        assertFalse(previousZero)
        assertTrue(calls.isEmpty())

        val setFails =
            WindowsTerminalStreams.adaptForTerminal(
                osName = "Windows 11",
                term = "xterm",
                consoleAttached = true,
                codepage = FakeCodepage(previous = 437, setResult = 0),
                setOut = { calls += "out" },
                setErr = { calls += "err" },
                addShutdownHook = { calls += "hook" },
            )
        assertFalse(setFails)
        assertTrue(calls.isEmpty())

        val throws =
            WindowsTerminalStreams.adaptForTerminal(
                osName = "Windows 11",
                term = "xterm",
                consoleAttached = true,
                codepage = ThrowingCodepage,
                setOut = { calls += "out" },
                setErr = { calls += "err" },
                addShutdownHook = { calls += "hook" },
            )
        assertFalse(throws)
        assertTrue(calls.isEmpty())
    }

    @Test
    fun `shutdown hook restoration failures are ignored`() {
        var hook: Thread? = null
        val codepage =
            FakeCodepage(previous = 437, setResults = ArrayDeque(listOf(1, 0)))
        val adapted =
            WindowsTerminalStreams.adaptForTerminal(
                osName = "Windows 11",
                term = "xterm",
                consoleAttached = true,
                codepage = codepage,
                setOut = {},
                setErr = {},
                addShutdownHook = { thread -> hook = thread },
                openOut = { PrintStream(ByteArrayOutputStream()) },
                openErr = { PrintStream(ByteArrayOutputStream()) },
            )
        assertTrue(adapted)
        hook!!.run()
        assertEquals(2, codepage.setCalls)
    }

    @Test
    fun `JNA codepage adapter degrades safely when unavailable`() {
        val previous = JnaConsoleCodepage.getOutputCodepage()
        assertTrue(previous >= 0)
        assertTrue(JnaConsoleCodepage.setOutputCodepage(previous) >= 0)
    }

    private class FakeCodepage(
        previous: Int,
        private val setResult: Int = 1,
        private val setResults: ArrayDeque<Int> = ArrayDeque(),
    ) : ConsoleCodepage {
        var current: Int = previous
        var setCalls: Int = 0

        override fun getOutputCodepage(): Int = current

        override fun setOutputCodepage(codepage: Int): Int {
            setCalls += 1
            val result = setResults.removeFirstOrNull() ?: setResult
            if (result != 0) {
                current = codepage
            }
            return result
        }
    }

    private object ThrowingCodepage : ConsoleCodepage {
        override fun getOutputCodepage(): Int = error("native refusal")

        override fun setOutputCodepage(codepage: Int): Int = error("native refusal")
    }
}
