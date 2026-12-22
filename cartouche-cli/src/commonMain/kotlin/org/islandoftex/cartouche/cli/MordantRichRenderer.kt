// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cli

import com.github.ajalt.mordant.rendering.TextStyle
import org.islandoftex.cartouche.DefinitionCatalogDetail
import org.islandoftex.cartouche.DefinitionOrigin
import org.islandoftex.cartouche.FactResult
import org.islandoftex.cartouche.InspectionDiagnostic
import org.islandoftex.cartouche.QueryResult
import org.islandoftex.cartouche.SourceExcerpt
import org.islandoftex.cartouche.SourceLocation

/**
 * Rich interactive renderer for Cartouche's structured query results.
 *
 * It renders rounded key/value panels, source panels, environment endpoint
 * panels, ruled definition tables, status glyphs, clickable paths, and
 * multi-result headings. Stable plain text and JSON never pass through this
 * renderer.
 */
@Suppress("TooManyFunctions")
internal class MordantRichRenderer(
    private val theme: MordantTheme,
    private val glyphs: TerminalGlyphs,
    private val wrapSimpleResults: Boolean,
    private val wrapMarker: String?,
    private val sourceContextReader: SourceContextReader? = null,
) {
    /** Renders all result blocks with subtle headings for multi-result batches. */
    fun renderResults(results: List<QueryResult>): String {
        val multiple = results.size > 1
        return results.joinToString("\n\n") { result ->
            renderResult(result, multiple)
        }
    }

    /** Renders semantic diagnostics as a compact failure panel. */
    fun renderDiagnostics(diagnostics: List<InspectionDiagnostic>): String {
        if (diagnostics.isEmpty()) {
            return ""
        }
        return renderFailurePanel(diagnostics)
    }

    private fun renderFailurePanel(diagnostics: List<InspectionDiagnostic>): String {
        val title = "${glyphs.failure} Failure"
        val lines =
            diagnostics.joinToString("\n") { diagnostic ->
                theme.failure(diagnosticSummaryLine(diagnostic))
            }
        return theme.panel(title, lines, borderTone = theme.failureStyle, titleTone = theme.failureStyle)
    }

    /** Renders a titled key/value panel for capabilities, version, or metadata. */
    fun renderPanel(
        title: String,
        rows: List<Pair<String, String>>,
    ): String {
        val formatted =
            formatRows(
                rows.map { (key, value) ->
                    PanelRow(key, value, theme.labelStyle)
                },
            )
        return theme.panel(title, formatted)
    }

    private fun renderResult(
        result: QueryResult,
        multiple: Boolean,
    ): String {
        val block = renderBlock(result)
        return if (multiple && hasSimpleHeading(result)) {
            "${theme.label(result.queryLabel())}\n$block"
        } else {
            block
        }
    }

    private fun renderBlock(result: QueryResult): String =
        when (result) {
            is QueryResult.Meaning -> renderMeaning(result)
            is QueryResult.Value -> renderSimpleBlock("${theme.label("value:")} ", result.text)
            is QueryResult.Origin -> renderSimpleBlock("${theme.label("origin:")} ", clickablePath(result.origin))
            is QueryResult.Source -> renderSourcePanel(result)
            is QueryResult.Inspect -> renderInspectPanel(result)
            is QueryResult.EnvironmentEndpoints -> renderEnvironmentPanels(result)
            is QueryResult.PGFKey -> renderPgfPanel(result)
            is QueryResult.DefinitionCatalog -> renderCatalog(result)
            is QueryResult.ComponentMetadata -> renderMetadataPanel(result)
            is QueryResult.Failure -> renderFailurePanel(listOf(result.diagnostic))
        }

    private fun renderMeaning(result: QueryResult.Meaning): String {
        val prefix =
            "${theme.label("meaning:")} ${result.query.controlSequence} " +
                "${theme.accent(glyphs.arrow)} "
        return renderSimpleBlock(prefix, result.text)
    }

    private fun renderSimpleBlock(
        prefix: String,
        payload: String,
    ): String =
        if (wrapSimpleResults) {
            TerminalText.wrapWithHangingIndent(prefix, payload, theme.renderWidth(), wrapMarker ?: "")
        } else {
            "$prefix$payload"
        }

    private fun renderSourcePanel(result: QueryResult.Source): String {
        val excerpt = result.excerpt
        val context = sourceContext(excerpt)
        val content =
            buildString {
                excerpt.location?.let { location ->
                    TerminalText.wrapPath("${location.file}:${location.line}", theme.contentWidth()).forEach { part ->
                        append(theme.path(part, location.file, dim = true))
                        append('\n')
                    }
                }
                if (context != null) {
                    append(renderSourceContext(context, excerpt, theme.contentWidth()))
                } else {
                    append(theme.dim(excerpt.text))
                }
            }
        return theme.panel("Source: ${result.query.controlSequence}", content)
    }

    private fun renderInspectPanel(result: QueryResult.Inspect): String {
        val rows =
            listOf(
                factRow("meaning", result.meaning) { theme.dim(it) },
                factRow("value", result.value) { theme.dim(it) },
                originFactRow("origin", result.origin),
                sourceFactRow("source", result.source),
            )
        return theme.panel(
            titleWithStatus("Inspect: ${result.query.controlSequence}", result),
            formatRows(rows),
            borderTone = borderTone(result),
            titleTone = titleTone(result),
        )
    }

    private fun renderEnvironmentPanels(result: QueryResult.EnvironmentEndpoints): String =
        listOf(
            "Begin: ${result.begin.controlSequence}" to result.begin,
            "End: ${result.end.controlSequence}" to result.end,
        ).joinToString("\n\n") { (title, endpoint) ->
            val rows =
                listOf(
                    factRow("meaning", endpoint.meaning) { theme.dim(it) },
                    originFactRow("origin", endpoint.origin),
                    sourceFactRow("source", endpoint.source),
                )
            val partial =
                listOf(endpoint.meaning, endpoint.origin, endpoint.source).any { it is FactResult.Unsupported }
            val failed =
                endpoint.meaning is FactResult.Failure ||
                    endpoint.origin is FactResult.Failure ||
                    endpoint.source is FactResult.Failure
            val statusTitle =
                when {
                    failed -> "${glyphs.failure} $title"
                    partial -> "${glyphs.partial} $title"
                    else -> title
                }
            val tone =
                when {
                    failed -> theme.failureStyle
                    partial -> theme.warningStyle
                    else -> theme.accentStyle
                }
            theme.panel(statusTitle, formatRows(rows), borderTone = tone, titleTone = tone)
        }

    private fun renderPgfPanel(result: QueryResult.PGFKey): String {
        val rows =
            listOf(
                PanelRow("handler", clickableControlSequence(result.handler), theme.labelStyle),
                factRow("meaning", result.meaning) { theme.dim(it) },
                originFactRow("origin", result.origin),
                sourceFactRow("source", result.source),
            )
        val unsupported =
            listOf(result.meaning, result.origin, result.source).any { it is FactResult.Unsupported }
        val failed =
            result.meaning is FactResult.Failure ||
                result.origin is FactResult.Failure ||
                result.source is FactResult.Failure
        val title =
            when {
                failed -> "${glyphs.failure} PGF: ${result.query.path}"
                unsupported -> "${glyphs.partial} PGF: ${result.query.path}"
                else -> "PGF: ${result.query.path}"
            }
        val tone =
            when {
                failed -> theme.failureStyle
                unsupported -> theme.warningStyle
                else -> theme.accentStyle
            }
        return theme.panel(title, formatRows(rows), borderTone = tone, titleTone = tone)
    }

    private fun renderMetadataPanel(result: QueryResult.ComponentMetadata): String {
        val fileValue =
            result.file?.let { theme.path(it.path, it.path) } ?: theme.dim("<unknown>")
        val rows =
            listOf(
                "name" to result.query.name,
                "kind" to result.query.componentKind.cliName,
                "version" to (result.version ?: theme.dim("<unknown>")),
                "date" to (result.date ?: theme.dim("<unknown>")),
                "description" to (result.description ?: theme.dim("<unknown>")),
                "file" to fileValue,
            )
        val label =
            result.query.componentKind.cliName
                .replaceFirstChar { character -> character.uppercase() }
        val title = "$label metadata: ${result.query.name}"
        val formatted =
            formatRows(
                rows.map { (key, value) ->
                    PanelRow(key, value, theme.labelStyle)
                },
            )
        return theme.panel(title, formatted)
    }

    private fun renderCatalog(result: QueryResult.DefinitionCatalog): String {
        if (result.files.isEmpty()) {
            return "${theme.label("catalog:")} ${theme.dim("<empty>")}"
        }
        return result.files.joinToString("\n\n") { file ->
            val heading =
                TerminalText
                    .wrap(
                        "${theme.label("file:")} ${theme.path(file.origin.path, file.origin.path)}",
                        theme.renderWidth(),
                    ).joinToString("\n")
            val table = renderCatalogTable(file.definitions, result.query.detail)
            "$heading\n$table"
        }
    }

    private fun renderCatalogTable(
        definitions: List<QueryResult.DefinitionEntry>,
        detail: DefinitionCatalogDetail,
    ): String {
        val headers =
            when (detail) {
                DefinitionCatalogDetail.NAMES -> listOf("Control sequence")
                DefinitionCatalogDetail.MEANINGS -> listOf("Control sequence", "Meaning")
                DefinitionCatalogDetail.FULL -> listOf("Control sequence", "Meaning", "Source")
            }
        val rows = definitions.map { definition -> catalogCells(definition, detail) }
        val gap = "  "
        val widths = catalogColumnWidths(headers, rows, gap.length)
        val headerLines = layoutCatalogRow(headers.map { header -> theme.label(header) }, widths, gap)
        val bodyLines = rows.flatMap { row -> layoutCatalogRow(row, widths, gap) }
        val rule = glyphs.horizontalRule.repeat(theme.renderWidth())
        return buildList {
            addAll(headerLines)
            add(rule)
            addAll(bodyLines)
            add(rule)
        }.joinToString("\n")
    }

    private fun catalogColumnWidths(
        headers: List<String>,
        rows: List<List<String>>,
        gapWidth: Int,
    ): List<Int> {
        val count = headers.size
        val width = theme.renderWidth()
        if (count == 1) {
            return listOf(width)
        }
        val available = (width - gapWidth * (count - 1)).coerceAtLeast(count)
        val natural =
            headers.indices.map { column ->
                val headerWidth = TerminalText.visibleWidth(headers[column])
                val rowWidth =
                    rows.maxOfOrNull { row ->
                        TerminalText.visibleWidth(row[column])
                    } ?: 0
                maxOf(headerWidth, rowWidth)
            }
        val firstCap = (available / CATALOG_FIRST_COLUMN_SHARE).coerceAtLeast(1)
        val first = minOf(maxOf(natural[0], TerminalText.visibleWidth(headers[0])), firstCap).coerceAtLeast(1)
        return if (count == 2) {
            listOf(first, (available - first).coerceAtLeast(1))
        } else {
            val remaining = (available - first).coerceAtLeast(2)
            val second = (remaining / 2).coerceAtLeast(1)
            listOf(first, second, (remaining - second).coerceAtLeast(1))
        }
    }

    private fun layoutCatalogRow(
        cells: List<String>,
        widths: List<Int>,
        gap: String,
    ): List<String> {
        val wrapped = cells.mapIndexed { column, cell -> TerminalText.wrap(cell, widths[column]) }
        val height = wrapped.maxOfOrNull { lines -> lines.size } ?: 0
        return (0 until height).map { lineIndex ->
            buildString {
                widths.indices.forEach { column ->
                    val part = wrapped[column].getOrElse(lineIndex) { "" }
                    append(part)
                    if (column < widths.lastIndex) {
                        val padding = (widths[column] - TerminalText.visibleWidth(part)).coerceAtLeast(0)
                        append(" ".repeat(padding))
                        append(gap)
                    }
                }
            }.trimEnd()
        }
    }

    private fun catalogCells(
        definition: QueryResult.DefinitionEntry,
        detail: DefinitionCatalogDetail,
    ): List<String> {
        val sequence = theme.accent(definition.controlSequence.toString())
        return when (detail) {
            DefinitionCatalogDetail.NAMES -> {
                listOf(sequence)
            }

            DefinitionCatalogDetail.MEANINGS -> {
                listOf(sequence, definition.meaning ?: theme.dim("<unknown>"))
            }

            DefinitionCatalogDetail.FULL -> {
                val source =
                    definition.source?.let { excerpt ->
                        val location = excerpt.location
                        buildString {
                            if (location != null) {
                                append(
                                    theme.path(
                                        "${location.file}:${location.line}",
                                        location.file,
                                        dim = true,
                                    ),
                                )
                                append('\n')
                            }
                            append(theme.dim(excerpt.text))
                        }
                    } ?: theme.dim("<unknown>")
                listOf(sequence, definition.meaning ?: theme.dim("<unknown>"), source)
            }
        }
    }

    private fun factRow(
        label: String,
        fact: FactResult<String>,
        renderSuccess: (String) -> String,
    ): PanelRow =
        when (fact) {
            is FactResult.Success -> {
                PanelRow("${glyphs.success} $label", renderSuccess(fact.value), theme.labelStyle)
            }

            is FactResult.Unsupported -> {
                PanelRow(
                    "${glyphs.unsupported} $label",
                    theme.dim("unsupported (${fact.message})"),
                    theme.warningStyle,
                )
            }

            is FactResult.NotApplicable -> {
                PanelRow(
                    "${glyphs.notApplicable} $label",
                    theme.dim("not applicable (${fact.message})"),
                    theme.labelStyle,
                )
            }

            is FactResult.Failure -> {
                PanelRow(
                    "${glyphs.failure} $label",
                    theme.failure(diagnosticSummaryLine(fact.diagnostic)),
                    theme.failureStyle,
                )
            }
        }

    private fun originFactRow(
        label: String,
        fact: FactResult<DefinitionOrigin>,
    ): PanelRow =
        when (fact) {
            is FactResult.Success -> {
                PanelRow("${glyphs.success} $label", clickablePath(fact.value), theme.labelStyle)
            }

            is FactResult.Unsupported -> {
                PanelRow(
                    "${glyphs.unsupported} $label",
                    theme.dim("unsupported (${fact.message})"),
                    theme.warningStyle,
                )
            }

            is FactResult.NotApplicable -> {
                PanelRow(
                    "${glyphs.notApplicable} $label",
                    theme.dim("not applicable (${fact.message})"),
                    theme.labelStyle,
                )
            }

            is FactResult.Failure -> {
                PanelRow(
                    "${glyphs.failure} $label",
                    theme.failure(diagnosticSummaryLine(fact.diagnostic)),
                    theme.failureStyle,
                )
            }
        }

    private fun sourceFactRow(
        label: String,
        fact: FactResult<SourceExcerpt>,
    ): PanelRow =
        when (fact) {
            is FactResult.Success -> {
                PanelRow(
                    key = "${glyphs.success} $label",
                    value = "",
                    keyStyle = theme.labelStyle,
                    pathLocation = fact.value.location,
                    sourceExcerpt = fact.value,
                )
            }

            is FactResult.Unsupported -> {
                PanelRow(
                    "${glyphs.unsupported} $label",
                    theme.dim("unsupported (${fact.message})"),
                    theme.warningStyle,
                )
            }

            is FactResult.NotApplicable -> {
                PanelRow(
                    "${glyphs.notApplicable} $label",
                    theme.dim("not applicable (${fact.message})"),
                    theme.labelStyle,
                )
            }

            is FactResult.Failure -> {
                PanelRow(
                    "${glyphs.failure} $label",
                    theme.failure(diagnosticSummaryLine(fact.diagnostic)),
                    theme.failureStyle,
                )
            }
        }

    private fun sourceValueLines(
        excerpt: SourceExcerpt,
        width: Int,
    ): List<String> {
        val context = sourceContext(excerpt)
        return if (context != null) {
            renderSourceContextLines(context, excerpt, width)
        } else {
            val prefix = "${glyphs.verticalBar} "
            val continuation = " ".repeat(TerminalText.visibleWidth(prefix))
            val available = (width - TerminalText.visibleWidth(prefix)).coerceAtLeast(1)
            excerpt.text.lines().flatMap { line ->
                TerminalText.wrap(line, available).mapIndexed { index, part ->
                    theme.dim((if (index == 0) prefix else continuation) + part)
                }
            }
        }
    }

    private fun sourceContext(excerpt: SourceExcerpt): SourceContext? {
        val location = excerpt.location ?: return null
        return sourceContextReader?.context(location, excerpt.text)
    }

    private fun renderSourceContext(
        context: SourceContext,
        excerpt: SourceExcerpt,
        width: Int,
    ): String = renderSourceContextLines(context, excerpt, width).joinToString("\n")

    private fun renderSourceContextLines(
        context: SourceContext,
        excerpt: SourceExcerpt,
        width: Int,
    ): List<String> {
        val location = excerpt.location ?: return excerpt.text.lines()
        val excerptLines = excerpt.text.lines()
        val lastNumber = location.line + excerptLines.size - 1
        val numberWidth =
            maxOf(lastNumber, context.before.lastOrNull()?.number ?: 0, context.after.lastOrNull()?.number ?: 0)
                .toString()
                .length
        val markerWidth = TerminalWidth.textWidth(glyphs.definingLine)
        val continuationPrefix =
            " ".repeat(markerWidth + numberWidth + 2) + "${glyphs.verticalBar} "
        val lines = mutableListOf<String>()

        fun addLine(
            number: Int?,
            text: String,
            defining: Boolean,
        ) {
            val marker = if (defining) glyphs.definingLine else " ".repeat(markerWidth)
            val numberText = number?.toString()?.padStart(numberWidth) ?: " ".repeat(numberWidth)
            val prefix = "$marker $numberText ${glyphs.verticalBar} "
            val available = (width - TerminalText.visibleWidth(prefix)).coerceAtLeast(1)
            val style: (String) -> String = if (defining) theme::accent else theme::dim
            TerminalText.wrap(text, available).forEachIndexed { index, part ->
                val linePrefix = if (index == 0) prefix else continuationPrefix
                lines += style(linePrefix + part)
            }
        }
        if (context.ellipsisBefore) {
            addLine(null, "...", defining = false)
        }
        context.before.forEach { line -> addLine(line.number, line.text, defining = false) }
        excerptLines.forEachIndexed { index, line ->
            addLine(location.line + index, line, defining = index == 0)
        }
        context.after.forEach { line -> addLine(line.number, line.text, defining = false) }
        if (context.ellipsisAfter) {
            addLine(null, "...", defining = false)
        }
        return lines
    }

    private fun titleWithStatus(
        title: String,
        result: QueryResult,
    ): String =
        when {
            result.hasFailure -> "${glyphs.failure} $title"
            result.hasUnsupportedFact() -> "${glyphs.partial} $title"
            else -> title
        }

    private fun borderTone(result: QueryResult): TextStyle =
        when {
            result.hasFailure -> theme.failureStyle
            result.hasUnsupportedFact() -> theme.warningStyle
            else -> theme.accentStyle
        }

    private fun titleTone(result: QueryResult): TextStyle =
        when {
            result.hasFailure -> theme.failureStyle
            result.hasUnsupportedFact() -> theme.warningStyle
            else -> theme.labelStyle
        }

    private fun clickablePath(origin: DefinitionOrigin): String = theme.path(origin.path, origin.path)

    private fun clickableControlSequence(controlSequence: org.islandoftex.cartouche.ControlSequence): String =
        theme.accent(controlSequence.toString())

    private fun formatRows(rows: List<PanelRow>): String {
        val keyWidth = rows.maxOfOrNull { row -> row.key.length } ?: 0
        val valueWidth = (theme.contentWidth() - keyWidth - 2).coerceAtLeast(1)
        return rows.joinToString("\n") { row ->
            val padding = " ".repeat(keyWidth - row.key.length)
            val styledKey = theme.style(row.keyStyle, row.key + padding)
            val valueLines =
                buildList {
                    row.pathLocation?.let { location ->
                        TerminalText.wrapPath("${location.file}:${location.line}", valueWidth).forEach { part ->
                            add(theme.path(part, location.file, dim = true))
                        }
                    }
                    row.sourceExcerpt?.let { excerpt ->
                        addAll(sourceValueLines(excerpt, valueWidth))
                    } ?: run {
                        if (row.value.isNotEmpty()) {
                            addAll(TerminalText.wrap(row.value, valueWidth))
                        }
                    }
                    if (isEmpty()) {
                        add("")
                    }
                }
            buildString {
                append(styledKey)
                append("  ")
                append(valueLines.first())
                valueLines.drop(1).forEach { line ->
                    append('\n')
                    append(" ".repeat(keyWidth + 2))
                    append(line)
                }
            }
        }
    }

    private fun hasSimpleHeading(result: QueryResult): Boolean =
        result is QueryResult.Meaning || result is QueryResult.Value || result is QueryResult.Origin

    private fun QueryResult.queryLabel(): String =
        when (val query = query) {
            is org.islandoftex.cartouche.Query.Inspect -> query.controlSequence.toString()
            is org.islandoftex.cartouche.Query.Meaning -> query.controlSequence.toString()
            is org.islandoftex.cartouche.Query.Value -> query.controlSequence.toString()
            is org.islandoftex.cartouche.Query.Origin -> query.controlSequence.toString()
            is org.islandoftex.cartouche.Query.Source -> query.controlSequence.toString()
            is org.islandoftex.cartouche.Query.EnvironmentEndpoints -> query.environmentName
            is org.islandoftex.cartouche.Query.PGFKey -> query.path
            is org.islandoftex.cartouche.Query.DefinitionCatalog -> "definitions"
            is org.islandoftex.cartouche.Query.ComponentMetadata -> query.name
        }

    private data class PanelRow(
        val key: String,
        val value: String,
        val keyStyle: TextStyle,
        val pathLocation: SourceLocation? = null,
        val sourceExcerpt: SourceExcerpt? = null,
    )

    private companion object {
        const val CATALOG_FIRST_COLUMN_SHARE: Int = 3
    }
}
