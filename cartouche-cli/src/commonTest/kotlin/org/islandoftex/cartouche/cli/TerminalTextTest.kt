// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cli

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TerminalTextTest {
    @Test
    fun `visible width ignores ansi styling and tracks the widest line`() {
        assertEquals(12, TerminalText.visibleWidth("\u001B[36;1mmeaning:\u001B[0m foo"))
        assertEquals(5, TerminalText.visibleWidth("abc\ndefgh\nij"))
        assertEquals(1, TerminalText.visibleWidth("a\u001BH"))
        assertEquals(4, TerminalText.visibleWidth("\u001B[31"))
        assertTrue(TerminalText.visibleWidth("\u001B]8;;unterminated") > 0)
    }

    @Test
    fun `wrapping handles empty and sequence-only text`() {
        assertEquals(listOf(""), TerminalText.wrap("", 10))
        val onlySequence = "\u001B[31m\u001B[0m"
        assertEquals(listOf(onlySequence), TerminalText.wrap(onlySequence, 10))
        assertEquals(listOf("a", "b"), TerminalText.wrap("ab", 1))
    }

    @Test
    fun `wrapping covers sgr attributes and resets`() {
        val codes = listOf(0, 1, 2, 22, 3, 4, 5, 7, 8, 9, 23, 24, 25, 27, 28, 29, 30, 31, 37, 39)
        val brightAndBackground = listOf(90, 97, 40, 47, 49, 100, 107, 6)
        val styled =
            buildString {
                append("\u001B[m")
                append("\u001B[;m")
                codes.forEach { code -> append("\u001B[${code}m") }
                brightAndBackground.forEach { code -> append("\u001B[${code}m") }
                append("alpha beta gamma")
                append("\u001B[0m")
            }
        val lines = TerminalText.wrap(styled, 5)
        assertTrue(lines.all { line -> TerminalText.visibleWidth(line) <= 5 })
        assertEquals("alphabetagamma", lines.joinToString("") { line -> stripAnsi(line) }.replace(" ", ""))
    }

    @Test
    fun `wrapping handles malformed and bel terminated sequences`() {
        val open = "\u001B]8;;https://example.invalid/very/long/path\u0007"
        val close = "\u001B]8;;\u0007"
        val malformed = "\u001B]8;invalid\u0007"
        val lines = TerminalText.wrap("${open}long/path${close}$malformed\u001BXok", 4)
        assertTrue(lines.size > 1)
        assertTrue(lines.any { line -> line.contains("\u001BXok") || line.contains("ok") })
        assertTrue(TerminalText.visibleWidth(malformed) <= 9)
        assertEquals(1, TerminalText.wrap("\u001B", 1).size)
        assertTrue(TerminalText.wrap("\u001B]8;;unclosed", 3).isNotEmpty())
    }

    @Test
    fun `wrapping closes and reopens ansi styles at each visual line`() {
        val text = "\u001B[2malpha beta gamma delta\u001B[0m"
        val lines = TerminalText.wrap(text, 10)

        assertTrue(lines.size > 1)
        lines.forEach { line ->
            assertTrue(TerminalText.visibleWidth(line) <= 10, "line=$line")
            assertTrue(line.startsWith("\u001B[2m"), "line=$line")
            assertTrue(line.endsWith("\u001B[0m"), "line=$line")
        }
        assertEquals(
            "alphabeta gammadelta".replace(" ", ""),
            lines.joinToString("") { line -> stripAnsi(line) }.replace(" ", ""),
        )
        val visibleLines = lines.map(::stripAnsi)
        assertEquals("alpha beta", visibleLines.first())
        assertEquals("gamma", visibleLines[1])
        assertEquals("delta", visibleLines.last())
    }

    @Test
    fun `wrapping preserves existing line breaks and breaks long words`() {
        val lines = TerminalText.wrap("one\nsecondline", 6)
        assertEquals(listOf("one", "second", "line"), lines)
    }

    @Test
    fun `hanging indent wraps payload under the visible prefix`() {
        val prefix = "\u001B[36mmeaning:\u001B[0m \\foo \u001B[36m→\u001B[0m "
        val rendered = TerminalText.wrapWithHangingIndent(prefix, "alpha beta gamma delta", 30)
        val lines = rendered.lines()

        assertEquals(2, lines.size)
        assertTrue(lines.all { line -> TerminalText.visibleWidth(line) <= 30 }, "lines=$lines")
        assertTrue(lines.drop(1).all { line -> line.startsWith(" ".repeat(16)) }, "lines=$lines")
        assertEquals("alpha beta", stripAnsi(lines.first()).removePrefix("meaning: \\foo → "))
        assertEquals("gamma delta", stripAnsi(lines.last()).trim())
        assertEquals(
            "short payload",
            TerminalText.wrapWithHangingIndent("short ", "payload", 30),
        )
    }

    @Test
    fun `wrapping keeps hyperlinks balanced across lines`() {
        val open = "\u001B]8;;https://example.invalid/path\u001B\\"
        val close = "\u001B]8;;\u001B\\"
        val lines = TerminalText.wrap("${open}long/path/name$close", 8)

        assertTrue(lines.size > 1)
        lines.dropLast(1).forEach { line ->
            assertTrue(line.endsWith(close), "line=$line")
        }
        lines.drop(1).forEach { line ->
            assertTrue(line.startsWith(open), "line=$line")
        }
    }

    private fun stripAnsi(text: String): String = ANSI_STRIP.replace(text, "")

    private companion object {
        val ANSI_STRIP = Regex("\u001B\\[[0-9;]*m")
    }
}
