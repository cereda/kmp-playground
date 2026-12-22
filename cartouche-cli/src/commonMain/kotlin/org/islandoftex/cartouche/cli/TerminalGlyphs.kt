// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cli

/**
 * Central visual vocabulary for terminal glyphs and their ASCII fallbacks.
 *
 * The presentation chooses one [TerminalGlyphs] value per invocation from the
 * resolved Unicode policy. Everything that draws an arrow, spinner frame,
 * status marker, rule, quote bar, or panel corner reads it from here so the
 * Unicode and degraded presentations cannot drift apart.
 */
internal class TerminalGlyphs(
    val unicode: Boolean,
) {
    val arrow: String = if (unicode) "→" else "->"
    val wrapMarker: String = if (unicode) "↵" else "..."
    val spinnerFrames: String = if (unicode) BRAILLE_SPINNER_FRAMES else ASCII_SPINNER_FRAMES
    val horizontalRule: String = if (unicode) "─" else "-"
    val verticalBar: String = if (unicode) "│" else "|"
    val definingLine: String = if (unicode) "▸" else ">"
    val topLeft: String = if (unicode) "╭" else "+"
    val topRight: String = if (unicode) "╮" else "+"
    val bottomLeft: String = if (unicode) "╰" else "+"
    val bottomRight: String = if (unicode) "╯" else "+"
    val success: String = if (unicode) "✓" else "+"
    val failure: String = if (unicode) "✗" else "x"
    val partial: String = if (unicode) "⚠" else "!"
    val unsupported: String = if (unicode) "◌" else "-"
    val notApplicable: String = if (unicode) "∅" else "-"

    companion object {
        /** The frames used by the Albatross-style braille spinner. */
        const val BRAILLE_SPINNER_FRAMES: String = "⠋⠙⠹⠸⠼⠴⠦⠧⠇⠏"

        /** The ASCII spinner fallback used when Unicode glyphs are disabled. */
        const val ASCII_SPINNER_FRAMES: String = "|/-\\"

        /** The complete Unicode vocabulary used to probe terminal encoding. */
        const val UNICODE_GLYPH_PROBE: String =
            "→↵✗⚠◌∅✓⠋⠙⠹⠸⠼⠴⠦⠧⠇⠏─│▸╭╮╰╯"

        /** Returns the glyph set for the resolved Unicode availability. */
        fun forUnicode(unicode: Boolean): TerminalGlyphs = TerminalGlyphs(unicode)
    }
}
