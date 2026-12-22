// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cli

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TerminalTextTest {
    @Test
    fun `visible text strips ansi sequences`() {
        assertEquals(
            "Error: no such subcommand",
            TerminalText.visibleText("\u001B[38;5;174mError:\u001B[39m no such subcommand"),
        )
        assertEquals("plain", TerminalText.visibleText("plain"))
    }

    @Test
    fun `visible range removal preserves styling`() {
        val styled = "\u001B[38;5;186mUsage:\u001B[39m cartouche \u001B[2m[<options>]\u001B[22m"
        val trimmed = TerminalText.removeVisibleRange(styled, "Usage: ".length, "Usage: cartouche ".length)

        assertEquals("Usage: [<options>]", TerminalText.visibleText(trimmed))
        assertTrue(trimmed.contains("\u001B[38;5;186m"))
        assertEquals("plain", TerminalText.removeVisibleRange("plain", 2, 2))
    }

    @Test
    fun `visible width ignores ansi styling and tracks the widest line`() {
        assertEquals(12, TerminalText.visibleWidth("\u001B[36;1mmeaning:\u001B[0m foo"))
        assertEquals(5, TerminalText.visibleWidth("abc\ndefgh\nij"))
        assertEquals(1, TerminalText.visibleWidth("a\u001BH"))
        assertEquals(4, TerminalText.visibleWidth("\u001B[31"))
        assertTrue(TerminalText.visibleWidth("\u001B]8;;unterminated") > 0)
    }

    @Test
    fun `visible width measures terminal columns for unicode graphemes`() {
        assertEquals(1, TerminalText.visibleWidth("e\u0301"))
        assertEquals(2, TerminalText.visibleWidth("漢"))
        assertEquals(4, TerminalText.visibleWidth("A漢B"))
        assertEquals(2, TerminalText.visibleWidth("😀"))
        assertEquals(2, TerminalText.visibleWidth("👨‍👩‍👧"))
        assertEquals(2, TerminalText.visibleWidth("🇧🇷"))
        assertEquals(2, TerminalText.visibleWidth("\u001B[36m漢\u001B[0m"))
        assertEquals(3, TerminalText.visibleWidth("e\u0301漢"))
    }

    @Test
    fun `wrapping keeps unicode grapheme clusters intact`() {
        assertEquals(listOf("漢", "字"), TerminalText.wrap("漢字", 2))
        assertEquals(listOf("a", "漢", "b"), TerminalText.wrap("a漢b", 2))
        assertEquals(listOf("e\u0301", "x"), TerminalText.wrap("e\u0301x", 1))
        assertEquals(listOf("👨‍👩‍👧", "x"), TerminalText.wrap("👨‍👩‍👧x", 2))
        assertEquals(listOf("🇧🇷", "x"), TerminalText.wrap("🇧🇷x", 2))
        assertEquals(listOf("漢"), TerminalText.wrap("漢", 1))
        val styled = TerminalText.wrap("\u001B[31m漢字\u001B[0m", 2)
        assertEquals(
            listOf("\u001B[31m漢\u001B[0m", "\u001B[31m字\u001B[0m"),
            styled,
        )
    }

    @Test
    fun `hanging indent aligns unicode prefixes by columns`() {
        val rendered =
            TerminalText.wrapWithHangingIndent(
                prefix = "意: ",
                payload = "漢字漢字",
                width = 8,
            )
        assertEquals(expected = "意: 漢字\n    漢字", actual = rendered)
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
    fun `hanging indent marks only inserted wraps and reserves marker width`() {
        val rendered =
            TerminalText.wrapWithHangingIndent(
                prefix = "meaning: \\foo -> ",
                payload = "alpha beta gamma delta epsilon",
                width = 30,
                marker = "↵",
            )
        val lines = rendered.lines()

        assertTrue(lines.size > 1)
        assertTrue(lines.all { line -> TerminalText.visibleWidth(line) <= 30 }, "lines=$lines")
        assertTrue(lines.drop(1).all { line -> line.startsWith(" ".repeat(17)) }, "lines=$lines")
        assertTrue(lines.dropLast(1).all { line -> line.endsWith("↵") }, "lines=$lines")
        assertTrue(lines.last().endsWith("epsilon"))
        assertTrue(!lines.last().endsWith("↵"))

        val ascii =
            TerminalText.wrapWithHangingIndent(
                prefix = "value: ",
                payload = "one two three four five six",
                width = 20,
                marker = "...",
            )
        val asciiLines = ascii.lines()
        assertTrue(asciiLines.size > 1)
        assertTrue(asciiLines.all { line -> TerminalText.visibleWidth(line) <= 20 }, "lines=$asciiLines")
        assertTrue(asciiLines.dropLast(1).all { line -> line.endsWith("...") }, "lines=$asciiLines")
    }

    @Test
    fun `hanging indent does not mark existing payload newlines`() {
        val rendered =
            TerminalText.wrapWithHangingIndent(
                prefix = "origin: ",
                payload = "first\nsecond",
                width = 40,
                marker = "↵",
            )
        assertEquals("origin: first\n        second", rendered)
    }

    @Test
    fun `hanging indent keeps styled marker width and final marker suppression`() {
        val marker = "\u001B[36m\u001B[2m↵\u001B[0m"
        val rendered =
            TerminalText.wrapWithHangingIndent(
                prefix = "value: ",
                payload = "alpha beta gamma",
                width = 20,
                marker = marker,
            )
        val lines = rendered.lines()
        assertTrue(lines.all { line -> TerminalText.visibleWidth(line) <= 20 }, "lines=$lines")
        assertTrue(lines.first().endsWith(marker), "lines=$lines")
        assertTrue(!lines.last().endsWith(marker), "lines=$lines")
    }

    @Test
    fun `hanging indent without marker produces no marker`() {
        assertEquals(
            "short payload",
            TerminalText.wrapWithHangingIndent("short ", "payload", 30),
        )
    }

    @Test
    fun `wrapping tolerates raw and incomplete escape sequences and trailing newlines`() {
        assertTrue(TerminalText.wrap("a\u001B", 5).isNotEmpty())
        assertTrue(TerminalText.wrap("a\u001B[31", 5).isNotEmpty())
        assertTrue(TerminalText.wrap("\u001B]8;;url\u001BXabc", 5).isNotEmpty())
        assertEquals(listOf("line"), TerminalText.wrap("line\n", 10))
        assertEquals(listOf(" ", "a", "b"), TerminalText.wrap(" ab", 1))
        assertEquals(listOf("a"), TerminalText.wrap("\u001B[31ma", 5).map(::stripAnsi))
    }

    @Test
    fun `wrapping prefers path separators and keeps file line together`() {
        val path = "/home/texlive/2026/texmf-dist/tex/latex/base/article.cls:302"
        val expected =
            listOf(
                "/home/texlive/2026/texmf-dist/",
                "tex/latex/base/article.cls:302",
            )
        assertEquals(expected, TerminalText.wrap(path, 30))
        assertEquals(expected, TerminalText.wrapPath(path, 30))
        assertTrue(TerminalText.wrap(path, 30).all { line -> TerminalText.visibleWidth(line) <= 30 })

        val boundary = "/base/article.cls:302"
        assertEquals(
            listOf("/base/", "article.cls:302"),
            TerminalText.wrap(boundary, 20),
        )
        assertEquals(
            listOf("/base/", "article.cls:302"),
            TerminalText.wrapPath(boundary, 20),
        )
        assertEquals(
            listOf("C:\\tex\\", "article.cls:302"),
            TerminalText.wrap("C:\\tex\\article.cls:302", 16),
        )
        assertEquals(
            listOf("C:\\tex\\", "article.cls:302"),
            TerminalText.wrapPath("C:\\tex\\article.cls:302", 16),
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
