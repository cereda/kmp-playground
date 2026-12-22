// SPDX-License-Identifier: BSD-3-Clause
@file:Suppress("MagicNumber")

package org.islandoftex.cartouche.cli

/**
 * Terminal-text measurements and wrapping that account for ANSI styling.
 *
 * The rich renderer styles labels, values, paths, and excerpts before laying
 * them out inside panels and tables. Wrapping the resulting strings must use
 * visible columns rather than UTF-16 code units, and must close and reopen
 * active ANSI styles at each inserted line break so styles do not bleed into
 * panel borders or adjacent cells.
 */
internal object TerminalText {
    /** Returns [text] without ANSI escape sequences. */
    fun visibleText(text: String): String {
        val builder = StringBuilder()
        var index = 0
        while (index < text.length) {
            if (text[index] == ESCAPE) {
                val end = escapeEnd(text, index)
                if (end > index) {
                    index = end
                    continue
                }
            }
            builder.append(text[index])
            index += 1
        }
        return builder.toString()
    }

    /** Removes the visible character range `[start, end)` while retaining ANSI sequences. */
    fun removeVisibleRange(
        text: String,
        start: Int,
        end: Int,
    ): String {
        if (start >= end) {
            return text
        }
        val builder = StringBuilder()
        var visible = 0
        var index = 0
        while (index < text.length) {
            if (text[index] == ESCAPE) {
                val escapeEnd = escapeEnd(text, index)
                if (escapeEnd > index) {
                    builder.append(text, index, escapeEnd)
                    index = escapeEnd
                    continue
                }
            }
            if (visible < start || visible >= end) {
                builder.append(text[index])
            }
            visible += 1
            index += 1
        }
        return builder.toString()
    }

    /** Returns the maximum visible width across all lines in [text]. */
    fun visibleWidth(text: String): Int {
        var width = 0
        var maximum = 0
        var index = 0
        while (index < text.length) {
            if (text[index] == ESCAPE) {
                val end = escapeEnd(text, index)
                if (end > index) {
                    index = end
                    continue
                }
            }
            if (text[index] == '\n') {
                maximum = maxOf(maximum, width)
                width = 0
                index += 1
            } else {
                val end = TerminalWidth.nextBoundary(text, index)
                width += TerminalWidth.clusterWidth(text, index, end)
                index = end
            }
        }
        return maxOf(maximum, width)
    }

    /**
     * Wraps [text] to at most [width] visible columns, preserving existing line
     * breaks and ANSI styling.
     */
    fun wrap(
        text: String,
        width: Int,
    ): List<String> = wrapDetailed(text, width).map { line -> line.text }

    /** Prepends [prefix] and wraps [payload] with continuation lines aligned under it. */
    fun wrapWithHangingIndent(
        prefix: String,
        payload: String,
        width: Int,
        marker: String = "",
    ): String {
        val indent = visibleWidth(prefix)
        val markerWidth = visibleWidth(marker)
        val available = (width - indent - markerWidth).coerceAtLeast(1)
        val lines = wrapDetailed(payload, available)
        return buildString {
            append(prefix)
            append(lines.first().text)
            if (lines.first().wrapped) {
                append(marker)
            }
            lines.drop(1).forEach { line ->
                append('\n')
                append(" ".repeat(indent))
                append(line.text)
                if (line.wrapped) {
                    append(marker)
                }
            }
        }
    }

    /** Wraps a plain filesystem path, preferring breaks after separators. */
    fun wrapPath(
        text: String,
        width: Int,
    ): List<String> {
        val maximum = width.coerceAtLeast(1)
        if (visibleWidth(text) <= maximum) {
            return listOf(text)
        }
        val segments = pathSegments(text)
        val lines = mutableListOf<String>()
        var current = StringBuilder()
        segments.forEach { segment ->
            val segmentWidth = visibleWidth(segment)
            if (segmentWidth > maximum) {
                if (current.isNotEmpty()) {
                    lines += current.toString()
                    current = StringBuilder()
                }
                val parts = wrap(segment, maximum)
                lines += parts.dropLast(1)
                current.append(parts.last())
            } else if (current.isNotEmpty() && visibleWidth(current.toString()) + segmentWidth > maximum) {
                lines += current.toString()
                current = StringBuilder()
                current.append(segment)
            } else {
                current.append(segment)
            }
        }
        if (current.isNotEmpty() || lines.isEmpty()) {
            lines += current.toString()
        }
        return lines
    }

    private fun pathSegments(text: String): List<String> {
        val segments = mutableListOf<String>()
        var start = 0
        text.forEachIndexed { index, character ->
            if (character == '/' || character == '\\') {
                segments += text.substring(start, index + 1)
                start = index + 1
            }
        }
        if (start < text.length) {
            segments += text.substring(start)
        }
        if (segments.isEmpty()) {
            segments += text
        }
        return segments
    }

    private fun wrapDetailed(
        text: String,
        width: Int,
    ): List<WrappedText> {
        val maximum = width.coerceAtLeast(1)
        return if (text.isEmpty()) {
            listOf(WrappedText("", wrapped = false))
        } else {
            val parsed = parseGlyphs(text)
            if (parsed.glyphs.isEmpty()) {
                listOf(WrappedText(text, wrapped = false))
            } else {
                val lines = wrapGlyphs(parsed.glyphs, maximum)
                val rendered = renderLines(lines, parsed.trailing)
                rendered.mapIndexed { index, line ->
                    WrappedText(line, lines[index].wrapped)
                }
            }
        }
    }

    private data class Glyph(
        val prefix: String,
        val text: String,
    )

    private data class ParsedGlyphs(
        val glyphs: List<Glyph>,
        val trailing: String,
    )

    private data class WrappedLine(
        val glyphs: List<Glyph>,
        val trailing: String,
        val wrapped: Boolean,
    )

    private data class WrappedText(
        val text: String,
        val wrapped: Boolean,
    )

    private fun parseGlyphs(text: String): ParsedGlyphs {
        val glyphs = mutableListOf<Glyph>()
        val pending = StringBuilder()
        var index = 0
        while (index < text.length) {
            if (text[index] == ESCAPE) {
                val end = escapeEnd(text, index)
                if (end > index) {
                    pending.append(text, index, end)
                    index = end
                    continue
                }
            }
            val end =
                if (text[index] == '\n') {
                    index + 1
                } else {
                    TerminalWidth.nextBoundary(text, index)
                }
            val glyph = text.substring(index, end)
            if (pending.isNotEmpty()) {
                glyphs += Glyph(pending.toString(), glyph)
                pending.clear()
            } else {
                glyphs += Glyph("", glyph)
            }
            index = end
        }
        return ParsedGlyphs(glyphs, pending.toString())
    }

    @Suppress("LongMethod", "CyclomaticComplexMethod")
    private fun wrapGlyphs(
        glyphs: List<Glyph>,
        width: Int,
    ): List<WrappedLine> {
        val lines = mutableListOf<WrappedLine>()
        var current = mutableListOf<Glyph>()
        val trailing = StringBuilder()
        var visible = 0

        fun flush(wrapped: Boolean = false) {
            lines += WrappedLine(current.toList(), trailing.toString(), wrapped)
            current = mutableListOf()
            trailing.clear()
            visible = 0
        }

        glyphs.forEach { glyph ->
            if (glyph.text == "\n") {
                trailing.append(glyph.prefix)
                flush()
                return@forEach
            }
            val glyphWidth = TerminalWidth.textWidth(glyph.text)
            if (glyph.text == " " && visible + glyphWidth > width) {
                trailing.append(glyph.prefix)
                flush(wrapped = true)
                return@forEach
            }
            if (visible + glyphWidth > width && current.isNotEmpty()) {
                var spaceIndex = -1
                var separatorIndex = -1
                current.forEachIndexed { index, item ->
                    if (index > 0) {
                        when (item.text) {
                            " " -> spaceIndex = index
                            "/", "\\" -> separatorIndex = index
                        }
                    }
                }
                when {
                    separatorIndex > spaceIndex && separatorIndex > 0 -> {
                        val head = current.subList(0, separatorIndex + 1).toList()
                        val tail = current.subList(separatorIndex + 1, current.size).toMutableList()
                        lines += WrappedLine(head, trailing.toString(), wrapped = true)
                        trailing.clear()
                        current = tail
                        visible = glyphsWidth(tail)
                    }

                    spaceIndex > 0 -> {
                        val head = current.subList(0, spaceIndex).toList()
                        val dropped = current[spaceIndex]
                        val tail = current.subList(spaceIndex + 1, current.size).toMutableList()
                        trailing.append(dropped.prefix)
                        lines += WrappedLine(head, trailing.toString(), wrapped = true)
                        trailing.clear()
                        current = tail
                        visible = glyphsWidth(tail)
                    }

                    else -> {
                        lines += WrappedLine(current.toList(), trailing.toString(), wrapped = true)
                        current = mutableListOf()
                        trailing.clear()
                        visible = 0
                    }
                }
            }
            current += glyph
            visible += glyphWidth
        }

        if (current.isNotEmpty() || lines.isEmpty()) {
            flush()
        }
        return lines
    }

    private fun glyphsWidth(glyphs: List<Glyph>): Int = glyphs.sumOf { glyph -> TerminalWidth.textWidth(glyph.text) }

    private fun renderLines(
        lines: List<WrappedLine>,
        endTrailing: String,
    ): List<String> {
        val state = AnsiState()
        val output = mutableListOf<String>()
        lines.forEachIndexed { index, line ->
            val builder = StringBuilder()
            if (index > 0) {
                builder.append(state.reopenSequence())
            }
            line.glyphs.forEach { glyph ->
                appendSequences(glyph.prefix, builder, state)
                builder.append(glyph.text)
            }
            appendSequences(line.trailing, builder, state)
            if (index == lines.lastIndex) {
                appendSequences(endTrailing, builder, state)
            } else {
                builder.append(state.closeSequence())
            }
            output += builder.toString()
        }
        return output
    }

    private fun appendSequences(
        text: String,
        builder: StringBuilder,
        state: AnsiState,
    ) {
        var index = 0
        while (index < text.length) {
            if (text[index] == ESCAPE) {
                val end = escapeEnd(text, index)
                if (end > index) {
                    val sequence = text.substring(index, end)
                    builder.append(sequence)
                    state.apply(sequence)
                    index = end
                    continue
                }
            }
            builder.append(text[index])
            index += 1
        }
    }

    private fun escapeEnd(
        text: String,
        start: Int,
    ): Int =
        if (start + 1 >= text.length) {
            start
        } else {
            when (text[start + 1]) {
                '[' -> csiEnd(text, start)
                ']' -> oscEnd(text, start)
                else -> start + 2
            }
        }

    private fun csiEnd(
        text: String,
        start: Int,
    ): Int {
        var index = start + 2
        while (index < text.length && text[index].code !in 0x40..0x7E) {
            index += 1
        }
        return if (index < text.length) index + 1 else start
    }

    private fun oscEnd(
        text: String,
        start: Int,
    ): Int {
        var index = start + 2
        var end = start
        while (index < text.length && end == start) {
            when {
                text[index] == '\u0007' -> {
                    end = index + 1
                }

                text[index] == ESCAPE && index + 1 < text.length && text[index + 1] == '\\' -> {
                    end = index + 2
                }

                else -> {
                    index += 1
                }
            }
        }
        return end
    }

    private class AnsiState {
        private val attributes = mutableListOf<Pair<String, String>>()
        private var linkOpen: String? = null
        private var linkClose: String? = null

        fun apply(sequence: String) {
            when {
                sequence.startsWith("\u001B[") && sequence.endsWith("m") -> {
                    applySgr(sequence.substring(2, sequence.length - 1))
                }

                sequence.startsWith("\u001B]8;") -> {
                    val terminator = if (sequence.endsWith("\u0007")) "\u0007" else "\u001B\\"
                    val body =
                        sequence
                            .removePrefix("\u001B]")
                            .removeSuffix(terminator)
                    val parts = body.split(';', limit = 3)
                    if (parts.size == 3) {
                        if (parts[2].isEmpty()) {
                            linkOpen = null
                            linkClose = null
                        } else {
                            linkOpen = sequence
                            linkClose = "\u001B]8;;$terminator"
                        }
                    }
                }
            }
        }

        private fun applySgr(body: String) {
            val parts = if (body.isEmpty()) listOf("0") else body.split(';')
            parts.forEach { part ->
                val parameter = part.toIntOrNull() ?: return@forEach
                applySgrParameter(parameter)
            }
        }

        private fun applySgrParameter(parameter: Int) {
            when {
                parameter == SGR_RESET -> {
                    attributes.clear()
                }

                parameter in INTENSITY_CODES -> {
                    setAttribute("intensity", parameter)
                }

                parameter == SGR_NORMAL_INTENSITY -> {
                    removeAttribute("intensity")
                }

                parameter in DECORATION_CODES -> {
                    setAttribute("decoration$parameter", parameter)
                }

                parameter in DECORATION_RESET_CODES -> {
                    removeAttribute("decoration${parameter - DECORATION_RESET_OFFSET}")
                }

                parameter in FOREGROUND_CODES || parameter in BRIGHT_FOREGROUND_CODES -> {
                    setAttribute("foreground", parameter)
                }

                parameter == SGR_DEFAULT_FOREGROUND -> {
                    removeAttribute("foreground")
                }

                parameter in BACKGROUND_CODES || parameter in BRIGHT_BACKGROUND_CODES -> {
                    setAttribute("background", parameter)
                }

                parameter == SGR_DEFAULT_BACKGROUND -> {
                    removeAttribute("background")
                }

                else -> {
                    setAttribute("other$parameter", parameter)
                }
            }
        }

        private fun setAttribute(
            name: String,
            value: Int,
        ) {
            val index = attributes.indexOfFirst { attribute -> attribute.first == name }
            if (index >= 0) {
                attributes[index] = name to value.toString()
            } else {
                attributes += name to value.toString()
            }
        }

        private fun removeAttribute(name: String) {
            attributes.removeAll { attribute -> attribute.first == name }
        }

        fun closeSequence(): String =
            buildString {
                if (linkClose != null) {
                    append(linkClose)
                }
                if (attributes.isNotEmpty()) {
                    append("\u001B[0m")
                }
            }

        fun reopenSequence(): String =
            buildString {
                if (linkOpen != null) {
                    append(linkOpen)
                }
                if (attributes.isNotEmpty()) {
                    append("\u001B[")
                    append(attributes.joinToString(";") { attribute -> attribute.second })
                    append('m')
                }
            }
    }

    private const val ESCAPE: Char = '\u001B'
    private const val SGR_RESET: Int = 0
    private const val SGR_NORMAL_INTENSITY: Int = 22
    private const val SGR_DEFAULT_FOREGROUND: Int = 39
    private const val SGR_DEFAULT_BACKGROUND: Int = 49
    private const val DECORATION_RESET_OFFSET: Int = 20
    private val INTENSITY_CODES = 1..2
    private val DECORATION_CODES = setOf(3, 4, 5, 7, 8, 9)
    private val DECORATION_RESET_CODES = setOf(23, 24, 25, 27, 28, 29)
    private val FOREGROUND_CODES = 30..37
    private val BRIGHT_FOREGROUND_CODES = 90..97
    private val BACKGROUND_CODES = 40..47
    private val BRIGHT_BACKGROUND_CODES = 100..107
}
