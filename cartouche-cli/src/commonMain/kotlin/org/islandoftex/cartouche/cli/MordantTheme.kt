// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cli

import com.github.ajalt.mordant.rendering.BorderType
import com.github.ajalt.mordant.rendering.OverflowWrap
import com.github.ajalt.mordant.rendering.TextAlign
import com.github.ajalt.mordant.rendering.TextColors
import com.github.ajalt.mordant.rendering.TextStyle
import com.github.ajalt.mordant.rendering.Whitespace
import com.github.ajalt.mordant.terminal.Terminal
import com.github.ajalt.mordant.widgets.Padding
import com.github.ajalt.mordant.widgets.Panel
import com.github.ajalt.mordant.widgets.Text

/**
 * Shared terminal styling vocabulary for the Mordant presentation.
 *
 * Every style helper returns its input unchanged when colour is disabled, so
 * callers can compose visual tokens without leaking escape sequences into
 * plain or non-interactive output.
 */
@Suppress("TooManyFunctions")
internal class MordantTheme(
    private val terminal: Terminal,
    private val glyphs: TerminalGlyphs,
    private val colored: Boolean,
) {
    val labelStyle: TextStyle = TextColors.cyan + TextStyle(bold = true)
    val accentStyle: TextStyle = TextColors.cyan
    val failureStyle: TextStyle = TextColors.red + TextStyle(bold = true)
    val warningStyle: TextStyle = TextColors.yellow + TextStyle(bold = true)
    val successStyle: TextStyle = TextColors.green + TextStyle(bold = true)
    val dimStyle: TextStyle = TextStyle(dim = true)
    private val wrapMarkerStyle: TextStyle = TextColors.cyan + TextStyle(dim = true)

    /** Returns whether ANSI styling is enabled for this rendering. */
    fun isColored(): Boolean = colored

    /** Applies [style] only when colour is enabled. */
    fun style(
        style: TextStyle,
        text: String,
    ): String = if (colored) style(text) else text

    fun label(text: String): String = style(labelStyle, text)

    fun accent(text: String): String = style(accentStyle, text)

    fun failure(text: String): String = style(failureStyle, text)

    fun warning(text: String): String = style(warningStyle, text)

    fun success(text: String): String = style(successStyle, text)

    fun dim(text: String): String = style(dimStyle, text)

    fun wrapMarker(text: String): String = style(wrapMarkerStyle, text)

    /** Wraps [text] in a terminal hyperlink when the terminal supports them. */
    fun path(
        text: String,
        url: String,
        dim: Boolean = false,
    ): String {
        if (!colored || !terminal.terminalInfo.ansiHyperLinks) {
            return if (dim) this.dim(text) else text
        }
        val linkStyle = TextStyle(hyperlink = url, dim = dim)
        return linkStyle(text)
    }

    /** Returns the maximum panel width for the current terminal. */
    fun renderWidth(): Int =
        terminal.size.width
            .coerceAtMost(MAX_CONTENT_WIDTH)
            .coerceAtLeast(MIN_CONTENT_WIDTH)

    /** Returns the width available to content inside a panel border and padding. */
    fun contentWidth(): Int = (renderWidth() - PANEL_CHROME_WIDTH).coerceAtLeast(1)

    /** Renders a rounded outer panel with a title and no inner grid. */
    fun panel(
        title: String,
        content: String,
        borderTone: TextStyle = accentStyle,
        titleTone: TextStyle = labelStyle,
    ): String {
        val wrappedContent = TerminalText.wrap(content, contentWidth()).joinToString("\n")
        val widget =
            Panel(
                content =
                    Text(
                        wrappedContent,
                        whitespace = Whitespace.PRE_WRAP,
                        overflowWrap = OverflowWrap.BREAK_WORD,
                    ),
                title =
                    Text(
                        style(titleTone, title),
                        whitespace = Whitespace.NOWRAP,
                    ),
                borderType = if (glyphs.unicode) BorderType.ROUNDED else BorderType.ASCII,
                borderStyle = if (colored) borderTone else null,
                titleAlign = TextAlign.LEFT,
                padding = Padding(0, 1, 0, 1),
            )
        return render(widget)
    }

    /** Renders a Mordant widget at the presentation width cap. */
    fun render(widget: com.github.ajalt.mordant.rendering.Widget): String =
        terminal
            .render(widget, width = renderWidth())
            .trimEnd('\n')
            .lines()
            .joinToString("\n") { line -> line.trimEnd() }

    companion object {
        const val MIN_CONTENT_WIDTH: Int = 20
        const val MAX_CONTENT_WIDTH: Int = 100
        private const val PANEL_CHROME_WIDTH: Int = 4
    }
}
