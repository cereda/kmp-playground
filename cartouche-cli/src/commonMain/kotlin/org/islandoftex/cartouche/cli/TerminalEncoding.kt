// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cli

/** Capability probe for one terminal output encoding. */
internal interface TerminalEncoding {
    /** Returns whether [text] can be emitted without loss by this encoding. */
    fun canEncode(text: String): Boolean
}

/** The UTF-8 output encoding used by modern terminals and native standard streams. */
internal object Utf8TerminalEncoding : TerminalEncoding {
    override fun canEncode(text: String): Boolean = true
}

/** The conservative ASCII fallback used when the output encoding is unknown. */
internal object AsciiTerminalEncoding : TerminalEncoding {
    override fun canEncode(text: String): Boolean = text.all { character -> character.code <= ASCII_LIMIT }
}

private const val ASCII_LIMIT: Int = 0x7F

/** Encoding-based Unicode capability detection for the terminal. */
internal object TerminalUnicode {
    /** Returns whether [encoding] can encode every Cartouche glyph. */
    fun supportsGlyphs(encoding: TerminalEncoding): Boolean =
        runCatching {
            encoding.canEncode(TerminalGlyphs.UNICODE_GLYPH_PROBE)
        }.getOrDefault(false)

    /** Resolves the encoding implied by POSIX-style locale variables. */
    fun encodingForLocale(
        lcAll: String?,
        lcCtype: String?,
        lang: String?,
    ): TerminalEncoding {
        val locale = listOf(lcAll, lcCtype, lang).firstOrNull { value -> !value.isNullOrBlank() }
        val utf8 =
            locale == null ||
                locale.contains("UTF-8", ignoreCase = true) ||
                locale.contains("UTF8", ignoreCase = true)
        return if (utf8) Utf8TerminalEncoding else AsciiTerminalEncoding
    }

    /** Resolves whether auto mode may emit Unicode glyphs. */
    fun autoUnicodeAvailable(
        interactive: Boolean,
        term: String?,
        outputEncoding: TerminalEncoding,
        streamsAdapted: Boolean,
    ): Boolean =
        interactive &&
            !term.equals("dumb", ignoreCase = true) &&
            (streamsAdapted || supportsGlyphs(outputEncoding))
}

/** Returns the default encoding used for standard output on this platform. */
internal expect fun defaultTerminalEncoding(): TerminalEncoding
