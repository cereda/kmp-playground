// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cli

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GlyphsTest {
    @Test
    fun `Unicode glyph set carries the complete vocabulary and ASCII fallbacks`() {
        val unicode = TerminalGlyphs.forUnicode(true)
        val ascii = TerminalGlyphs.forUnicode(false)

        assertEquals("→", unicode.arrow)
        assertEquals("->", ascii.arrow)
        assertEquals("↵", unicode.wrapMarker)
        assertEquals("...", ascii.wrapMarker)
        assertEquals("⠋⠙⠹⠸⠼⠴⠦⠧⠇⠏", unicode.spinnerFrames)
        assertEquals("|/-\\", ascii.spinnerFrames)
        assertEquals("─", unicode.horizontalRule)
        assertEquals("-", ascii.horizontalRule)
        assertEquals("│", unicode.verticalBar)
        assertEquals("|", ascii.verticalBar)
        assertEquals("▸", unicode.definingLine)
        assertEquals(">", ascii.definingLine)
        assertEquals(1, TerminalWidth.textWidth(unicode.definingLine))
        assertEquals("╭", unicode.topLeft)
        assertEquals("╮", unicode.topRight)
        assertEquals("╰", unicode.bottomLeft)
        assertEquals("╯", unicode.bottomRight)
        assertEquals("✓", unicode.success)
        assertEquals("+", ascii.success)
        assertEquals("✗", unicode.failure)
        assertEquals("x", ascii.failure)
        assertEquals("⚠", unicode.partial)
        assertEquals("!", ascii.partial)
        assertEquals("◌", unicode.unsupported)
        assertEquals("-", ascii.unsupported)
        assertEquals("∅", unicode.notApplicable)
        assertEquals("-", ascii.notApplicable)
        assertEquals("+", ascii.topLeft)
        assertEquals("+", ascii.topRight)
        assertEquals("+", ascii.bottomLeft)
        assertEquals("+", ascii.bottomRight)
    }

    @Test
    fun `glyph probe contains every non-ASCII glyph`() {
        val probe = TerminalGlyphs.UNICODE_GLYPH_PROBE
        listOf(
            "→",
            "↵",
            "⠋",
            "─",
            "│",
            "▸",
            "╭",
            "╮",
            "╰",
            "╯",
            "✓",
            "✗",
            "⚠",
            "◌",
            "∅",
        ).forEach { glyph -> assertTrue(probe.contains(glyph), "missing $glyph") }
        assertEquals(TerminalGlyphs.BRAILLE_SPINNER_FRAMES, "⠋⠙⠹⠸⠼⠴⠦⠧⠇⠏")
        assertEquals(TerminalGlyphs.ASCII_SPINNER_FRAMES, "|/-\\")
    }
}
