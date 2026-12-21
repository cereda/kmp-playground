// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cli

import org.islandoftex.cartouche.InspectionDiagnostic
import org.islandoftex.cartouche.QueryResult

/**
 * Presentation boundary for human text output, inspection progress, and
 * interactive diagnostics.
 *
 * The plain implementation is the script-first default. Rich terminals may
 * style text, render rounded panels and ruled tables, and show stderr-only
 * progress without changing the stable JSON or non-interactive payloads.
 */
internal interface CliPresentation {
    /** Returns the text output under the resolved presentation policies. */
    fun renderText(
        text: String,
        options: ResolvedGlobalOptions,
    ): String

    /** Renders an ordered key/value panel or the stable key: value fallback. */
    fun renderPanel(
        title: String,
        rows: List<Pair<String, String>>,
        options: ResolvedGlobalOptions,
    ): String

    /** Renders query results in text form under the resolved policies. */
    fun renderResults(
        results: List<QueryResult>,
        options: ResolvedGlobalOptions,
    ): String

    /** Renders semantic failure diagnostics for standard error. */
    fun renderDiagnostics(
        diagnostics: List<InspectionDiagnostic>,
        options: ResolvedGlobalOptions,
    ): String

    /** Returns whether semantic failures need a separate diagnostic block on stderr. */
    fun separatesDiagnostics(options: ResolvedGlobalOptions): Boolean = true

    /** Runs [block] with optional progress output on standard error only. */
    fun <T> withProgress(
        message: String,
        options: ResolvedGlobalOptions,
        block: () -> T,
    ): T
}

/** The script-first presentation that never alters text or emits progress. */
internal object PlainCliPresentation : CliPresentation {
    override fun renderText(
        text: String,
        options: ResolvedGlobalOptions,
    ): String = text

    override fun renderPanel(
        title: String,
        rows: List<Pair<String, String>>,
        options: ResolvedGlobalOptions,
    ): String = formatKeyValues(rows)

    override fun renderResults(
        results: List<QueryResult>,
        options: ResolvedGlobalOptions,
    ): String =
        if (options.wrap == WrapPolicy.ALWAYS) {
            val marker =
                if (options.wrapMarker) {
                    TerminalGlyphs.forUnicode(options.unicode == UnicodePolicy.ALWAYS).wrapMarker
                } else {
                    null
                }
            renderTextResults(
                results,
                wrapWidth = MordantTheme.MAX_CONTENT_WIDTH,
                wrapMarker = marker,
            )
        } else {
            renderTextResults(results)
        }

    override fun renderDiagnostics(
        diagnostics: List<InspectionDiagnostic>,
        options: ResolvedGlobalOptions,
    ): String = diagnostics.joinToString("\n") { diagnostic -> diagnosticSummaryLine(diagnostic) }

    override fun <T> withProgress(
        message: String,
        options: ResolvedGlobalOptions,
        block: () -> T,
    ): T = block()
}

internal fun formatKeyValues(rows: List<Pair<String, String>>): String =
    buildString {
        rows.forEachIndexed { index, (key, value) ->
            if (index > 0) {
                append('\n')
            }
            append(key)
            append(": ")
            append(value)
        }
    }
