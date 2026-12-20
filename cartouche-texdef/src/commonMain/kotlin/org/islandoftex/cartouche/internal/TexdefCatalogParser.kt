// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.internal

import org.islandoftex.cartouche.ControlSequence
import org.islandoftex.cartouche.DefinitionCatalogDetail
import org.islandoftex.cartouche.DefinitionOrigin
import org.islandoftex.cartouche.DefinitionVisibility
import org.islandoftex.cartouche.InspectionDiagnostic
import org.islandoftex.cartouche.InspectionFailureKind
import org.islandoftex.cartouche.ProcessResult
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.QueryResult

/** Parses definition catalogs from `texdef` output. */
internal object TexdefCatalogParser {
    /** Parses one definition-catalog answer. */
    fun parse(
        query: Query.DefinitionCatalog,
        result: ProcessResult,
    ): QueryResult {
        val ignoredPatterns = query.ignoredPatterns.map(::Regex)
        val state = CatalogState()
        result.standardOutput.lines().forEach { rawLine ->
            consumeCatalogLine(state, rawLine.trim(), query, ignoredPatterns)
        }
        flushCatalogFile(state)
        return catalogOutcome(query, state, result.exitCode)
    }

    private fun consumeCatalogLine(
        state: CatalogState,
        line: String,
        query: Query.DefinitionCatalog,
        ignoredPatterns: List<Regex>,
    ) {
        val header = CATALOG_HEADER.matchEntire(line)
        if (header != null) {
            flushCatalogFile(state)
            state.currentFile = header.groupValues[1]
            state.definitions = mutableListOf()
        } else if (line.isNotEmpty() && state.currentFile != null && line.startsWith("\\")) {
            consumeCatalogEntry(state, line, query, ignoredPatterns)
        }
    }

    private fun consumeCatalogEntry(
        state: CatalogState,
        line: String,
        query: Query.DefinitionCatalog,
        ignoredPatterns: List<Regex>,
    ) {
        val entry = catalogEntry(line, query.detail)
        if (entry == null) {
            state.malformedName = true
        } else if (!entry.isIgnored(query, ignoredPatterns)) {
            state.definitions += entry
        }
    }

    private fun flushCatalogFile(state: CatalogState) {
        state.currentFile?.let { path ->
            val catalogOrigin = catalogOrigin(path)
            if (catalogOrigin == null) {
                state.malformedPath = true
            } else {
                state.files +=
                    QueryResult.DefinitionFile(
                        origin = catalogOrigin,
                        definitions = state.definitions.toList(),
                    )
            }
        }
    }

    private fun catalogOutcome(
        query: Query.DefinitionCatalog,
        state: CatalogState,
        exitCode: Int,
    ): QueryResult =
        when {
            state.malformedPath -> {
                failure(
                    query,
                    InspectionFailureKind.MALFORMED_OUTPUT,
                    "texdef reported an invalid definition catalog path.",
                    exitCode,
                )
            }

            state.malformedName -> {
                failure(
                    query,
                    InspectionFailureKind.MALFORMED_OUTPUT,
                    "texdef reported an invalid definition name.",
                    exitCode,
                )
            }

            state.files.isEmpty() -> {
                failure(
                    query,
                    InspectionFailureKind.NOT_FOUND,
                    "texdef did not report a definition catalog.",
                    exitCode,
                )
            }

            else -> {
                QueryResult.DefinitionCatalog(
                    query = query,
                    files =
                        state.files
                            .sortedBy { file -> file.origin.path.replace('\\', '/') }
                            .map { file ->
                                file.copy(
                                    definitions =
                                        file.definitions.sortedBy { definition ->
                                            definition.controlSequence.name
                                        },
                                )
                            },
                )
            }
        }

    private class CatalogState {
        val files = mutableListOf<QueryResult.DefinitionFile>()
        var currentFile: String? = null
        var definitions = mutableListOf<QueryResult.DefinitionEntry>()
        var malformedName: Boolean = false
        var malformedPath: Boolean = false
    }

    private fun catalogEntry(
        line: String,
        detail: DefinitionCatalogDetail,
    ): QueryResult.DefinitionEntry? {
        val separator = line.indexOf(": ")
        val name = if (separator >= 0) line.substring(0, separator) else line
        val meaning =
            if (detail == DefinitionCatalogDetail.NAMES || separator < 0) {
                null
            } else {
                line.substring(separator + 2).trim().ifEmpty { null }
            }
        val controlSequence = portableControlSequence(name) ?: return null
        return QueryResult.DefinitionEntry(
            controlSequence = controlSequence,
            meaning = meaning,
            source = null,
        )
    }

    private fun QueryResult.DefinitionEntry.isIgnored(
        query: Query.DefinitionCatalog,
        ignoredPatterns: List<Regex>,
    ): Boolean {
        val name = controlSequence.name
        return (
            query.visibility == DefinitionVisibility.USER_LEVEL &&
                name.contains('@')
        ) || query.ignoredCommands.any { it.name == name } ||
            ignoredPatterns.any { pattern -> pattern.containsMatchIn(name) }
    }

    private fun catalogOrigin(path: String): DefinitionOrigin? {
        val fileName = path.substringAfterLast('/').substringAfterLast('\\')
        if (path.isBlank() || fileName.isBlank()) {
            return null
        }
        return DefinitionOrigin(
            fileName = fileName,
            path = path,
        )
    }

    private fun failure(
        query: Query.DefinitionCatalog,
        kind: InspectionFailureKind,
        message: String,
        exitCode: Int,
    ): QueryResult.Failure =
        QueryResult.Failure(
            query,
            InspectionDiagnostic(kind, message, exitCode),
        )

    private val CATALOG_HEADER = Regex("^Defined by file '(.+)':$")
}

/** Converts a raw TeX name when it forms a portable control sequence. */
internal fun portableControlSequence(name: String): ControlSequence? =
    try {
        ControlSequence(name)
    } catch (_: IllegalArgumentException) {
        null
    }
