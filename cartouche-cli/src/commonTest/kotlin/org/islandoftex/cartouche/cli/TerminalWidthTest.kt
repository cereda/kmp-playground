// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cli

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TerminalWidthTest {
    @Test
    fun `cluster widths cover combining wide emoji and flags`() {
        assertEquals(1, TerminalWidth.textWidth("e\u0301"))
        assertEquals(0, TerminalWidth.textWidth("\u0301"))
        assertEquals(2, TerminalWidth.textWidth("漢"))
        assertEquals(4, TerminalWidth.textWidth("漢字"))
        assertEquals(2, TerminalWidth.textWidth("😀"))
        assertEquals(2, TerminalWidth.textWidth("👨‍👩‍👧"))
        assertEquals(2, TerminalWidth.textWidth("🇧🇷"))
        assertEquals(2, TerminalWidth.textWidth("👍🏽"))
        assertEquals(2, TerminalWidth.textWidth("1\uFE0F\u20E3"))
        assertEquals(2, TerminalWidth.textWidth("©\uFE0F"))
        assertEquals(1, TerminalWidth.textWidth("©"))
        assertEquals(4, TerminalWidth.textWidth("A漢B"))
    }

    @Test
    fun `grapheme boundaries keep combining joiners flags and surrogates intact`() {
        val accented = "e\u0301x"
        assertEquals(2, TerminalWidth.nextBoundary(accented, 0))
        assertEquals(2, TerminalWidth.previousBoundary(accented, 3))

        val family = "👨‍👩‍👧x"
        val familyEnd = TerminalWidth.nextBoundary(family, 0)
        assertEquals("👨‍👩‍👧", family.substring(0, familyEnd))
        assertEquals(familyEnd, TerminalWidth.previousBoundary(family, family.length))

        val flags = "🇧🇷🇺"
        assertEquals(4, TerminalWidth.nextBoundary(flags, 0))
        assertEquals(6, TerminalWidth.nextBoundary(flags, 4))
        assertEquals(4, TerminalWidth.previousBoundary(flags, 6))
    }

    @Test
    fun `word clusters recognize astral letters but not emoji or marks`() {
        assertTrue(TerminalWidth.isWordCluster("_", 0, 1))
        assertTrue(TerminalWidth.isWordCluster("漢", 0, 1))
        assertTrue(TerminalWidth.isWordCluster("𐐀", 0, 2))
        assertFalse(TerminalWidth.isWordCluster("😀", 0, 2))
        assertFalse(TerminalWidth.isWordCluster("\u0301", 0, 1))
    }
}
