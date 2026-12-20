// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cli

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TerminalEncodingTest {
    @Test
    fun `UTF-8 and ASCII encodings expose their glyph capabilities`() {
        assertTrue(Utf8TerminalEncoding.canEncode(TerminalGlyphs.UNICODE_GLYPH_PROBE))
        assertTrue(AsciiTerminalEncoding.canEncode("plain ascii"))
        assertFalse(AsciiTerminalEncoding.canEncode("→"))
        assertTrue(TerminalUnicode.supportsGlyphs(Utf8TerminalEncoding))
        assertFalse(TerminalUnicode.supportsGlyphs(AsciiTerminalEncoding))
    }

    @Test
    fun `failing encoding probes degrade to no glyph support`() {
        val throwing =
            object : TerminalEncoding {
                override fun canEncode(text: String): Boolean = error("broken encoding")
            }
        assertFalse(TerminalUnicode.supportsGlyphs(throwing))
    }

    @Test
    fun `auto unicode requires interactivity a usable TERM and encoding`() {
        assertFalse(
            TerminalUnicode.autoUnicodeAvailable(
                interactive = false,
                term = "xterm-256color",
                outputEncoding = Utf8TerminalEncoding,
                streamsAdapted = false,
            ),
        )
        assertFalse(
            TerminalUnicode.autoUnicodeAvailable(
                interactive = true,
                term = "DUMB",
                outputEncoding = Utf8TerminalEncoding,
                streamsAdapted = false,
            ),
        )
        assertTrue(
            TerminalUnicode.autoUnicodeAvailable(
                interactive = true,
                term = null,
                outputEncoding = Utf8TerminalEncoding,
                streamsAdapted = false,
            ),
        )
        assertFalse(
            TerminalUnicode.autoUnicodeAvailable(
                interactive = true,
                term = "xterm",
                outputEncoding = AsciiTerminalEncoding,
                streamsAdapted = false,
            ),
        )
        assertTrue(
            TerminalUnicode.autoUnicodeAvailable(
                interactive = true,
                term = "xterm",
                outputEncoding = AsciiTerminalEncoding,
                streamsAdapted = true,
            ),
        )
    }

    @Test
    fun `locale variables select UTF-8 or ASCII fallback`() {
        assertEquals(
            Utf8TerminalEncoding,
            TerminalUnicode.encodingForLocale(
                lcAll = "C.UTF-8",
                lcCtype = "C",
                lang = "C",
            ),
        )
        assertEquals(
            Utf8TerminalEncoding,
            TerminalUnicode.encodingForLocale(
                lcAll = null,
                lcCtype = "en_US.utf8",
                lang = "C",
            ),
        )
        assertEquals(
            AsciiTerminalEncoding,
            TerminalUnicode.encodingForLocale(
                lcAll = null,
                lcCtype = null,
                lang = "en_US.ISO-8859-1",
            ),
        )
        assertEquals(
            Utf8TerminalEncoding,
            TerminalUnicode.encodingForLocale(
                lcAll = null,
                lcCtype = " ",
                lang = null,
            ),
        )
    }
}
