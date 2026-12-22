// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.internal

import org.islandoftex.cartouche.ControlSequence
import org.islandoftex.cartouche.DefinitionOrigin
import org.islandoftex.cartouche.FactResult
import org.islandoftex.cartouche.InspectionDiagnostic
import org.islandoftex.cartouche.InspectionFailureKind
import org.islandoftex.cartouche.InspectionSession
import org.islandoftex.cartouche.PGFKeyMode
import org.islandoftex.cartouche.ProcessResult
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.QueryResult
import org.islandoftex.cartouche.SourceExcerpt
import org.islandoftex.cartouche.SourceLocation

/** Parses one `texdef` answer into a typed query result. */
internal object TexdefOutputParser {
    /** Parses one complete process result. */
    fun parse(
        session: InspectionSession,
        query: Query<*>,
        result: ProcessResult,
    ): QueryResult {
        val diagnostic = failureDiagnostic(session, query, result)
        return if (diagnostic == null) {
            parseAnswer(query, result)
        } else {
            QueryResult.Failure(query, diagnostic)
        }
    }

    private fun failureDiagnostic(
        session: InspectionSession,
        query: Query<*>,
        result: ProcessResult,
    ): InspectionDiagnostic? {
        val missingAsset = TexdefFailureClassifier.classify(session, query, result)
        return when {
            missingAsset != null -> {
                missingAsset
            }

            COMPILE_ERROR in result.standardError -> {
                InspectionDiagnostic(
                    kind = InspectionFailureKind.COMPILE_ERROR,
                    message = result.standardError.trim(),
                    exitCode = result.exitCode,
                )
            }

            result.exitCode != 0 -> {
                InspectionDiagnostic(
                    kind = InspectionFailureKind.TOOL_ERROR,
                    message =
                        result.standardError
                            .ifBlank { result.standardOutput }
                            .ifBlank { "texdef exited with code ${result.exitCode}." }
                            .trim(),
                    exitCode = result.exitCode,
                )
            }

            NO_VALUE in result.standardError -> {
                InspectionDiagnostic(
                    kind = InspectionFailureKind.NOT_FOUND,
                    message = result.standardError.trim(),
                    exitCode = result.exitCode,
                )
            }

            "Error:" in result.standardError -> {
                InspectionDiagnostic(
                    kind = InspectionFailureKind.TOOL_ERROR,
                    message = result.standardError.trim(),
                    exitCode = result.exitCode,
                )
            }

            else -> {
                null
            }
        }
    }

    private fun parseAnswer(
        query: Query<*>,
        result: ProcessResult,
    ): QueryResult =
        when (query) {
            is Query.Meaning -> {
                parseText(query, result)
            }

            is Query.Value -> {
                parseText(query, result)
            }

            is Query.Origin -> {
                parseOrigin(query, result)
            }

            is Query.Source -> {
                parseSource(query, result)
            }

            is Query.EnvironmentEndpoints -> {
                parseEnvironment(query, result)
            }

            is Query.PGFKey -> {
                parsePGFKey(query, result)
            }

            is Query.DefinitionCatalog -> {
                TexdefCatalogParser.parse(query, result)
            }

            is Query.ComponentMetadata -> {
                parseMetadata(query, result)
            }

            is Query.Inspect -> {
                failure(
                    query,
                    InspectionFailureKind.TOOL_ERROR,
                    "texdef cannot execute the composite inspect query directly.",
                    result.exitCode,
                )
            }
        }

    private fun parseText(
        query: Query.Meaning,
        result: ProcessResult,
    ): QueryResult =
        parseText(
            query = query,
            result = result,
            name = query.controlSequence.name,
            value = false,
        ) { meaningQuery, text ->
            QueryResult.Meaning(meaningQuery, text)
        }

    private fun parseText(
        query: Query.Value,
        result: ProcessResult,
    ): QueryResult =
        parseText(
            query = query,
            result = result,
            name = query.controlSequence.name,
            value = true,
        ) { valueQuery, text ->
            QueryResult.Value(valueQuery, text)
        }

    private fun <Q : Query<*>> parseText(
        query: Q,
        result: ProcessResult,
        name: String,
        value: Boolean,
        success: (Q, String) -> QueryResult,
    ): QueryResult {
        val expectedHeader = if (value) "\\the\\$name" else "\\$name"
        val block = findAnswerBlock(result.standardOutput.lines(), expectedHeader)
        val text = block?.text.orEmpty()
        return when {
            block == null -> {
                failure(
                    query,
                    InspectionFailureKind.NOT_FOUND,
                    "texdef did not report a ${if (value) "value" else "meaning"} for '$name'.",
                    result.exitCode,
                )
            }

            text.isBlank() -> {
                failure(
                    query,
                    InspectionFailureKind.MALFORMED_OUTPUT,
                    "texdef reported an empty ${if (value) "value" else "meaning"} for '$name'.",
                    result.exitCode,
                )
            }

            value && text.trim() == "undefined" -> {
                failure(
                    query,
                    InspectionFailureKind.NOT_FOUND,
                    "texdef did not report a value for '$name'.",
                    result.exitCode,
                )
            }

            else -> {
                success(query, text)
            }
        }
    }

    private fun findAnswerBlock(
        lines: List<String>,
        expectedHeader: String,
    ): AnswerBlock? {
        val blocks = answerBlocks(lines)
        val requested = blocks.indexOfFirst { it.matches(expectedHeader) }
        if (requested < 0) {
            return null
        }
        return blocks.subList(requested, blocks.size).last()
    }

    private fun answerBlocks(lines: List<String>): List<AnswerBlock> {
        val groups = mutableListOf<List<String>>()
        var current = mutableListOf<String>()
        lines.forEach { line ->
            if (line.isEmpty()) {
                if (current.isNotEmpty()) {
                    groups += current
                    current = mutableListOf()
                }
            } else {
                current += line
            }
        }
        if (current.isNotEmpty()) {
            groups += current
        }
        return groups.mapNotNull { group ->
            val header = group.indexOfFirst(::isAnswerHeader)
            if (header < 0) null else AnswerBlock(group, header)
        }
    }

    private fun isAnswerHeader(line: String): Boolean {
        val trimmed = line.trim()
        return trimmed.startsWith("\\") && trimmed.endsWith(":")
    }

    private data class AnswerBlock(
        val lines: List<String>,
        val headerIndex: Int,
    ) {
        val text: String
            get() = lines.drop(headerIndex + 1).joinToString("\n").trimEnd()

        fun matches(expectedHeader: String): Boolean {
            val header = lines[headerIndex].trim().removeSuffix(":").trim()
            return header == expectedHeader
        }
    }

    private fun parseOrigin(
        query: Query.Origin,
        result: ProcessResult,
    ): QueryResult {
        val name = query.controlSequence.name
        val prefix = "\\$name first defined in \""
        val marker =
            result.standardOutput
                .lines()
                .firstOrNull { it.trimStart().startsWith(prefix) }
        return if (marker == null) {
            failure(
                query,
                InspectionFailureKind.NOT_FOUND,
                "texdef did not report a file origin for '$name'.",
                result.exitCode,
            )
        } else {
            parseOriginMarker(query, result, name, marker, prefix)
        }
    }

    private fun parseOriginMarker(
        query: Query.Origin,
        result: ProcessResult,
        name: String,
        marker: String,
        prefix: String,
    ): QueryResult {
        val payload = marker.trimStart().substring(prefix.length).trim()
        val path =
            payload
                .takeIf { it.endsWith(ORIGIN_MARKER_SUFFIX) }
                ?.removeSuffix(".")
                ?.removeSuffix("\"")
                ?.trim()
        val fileName = path?.substringAfterLast('/')?.substringAfterLast('\\')
        return when {
            path == null -> {
                failure(
                    query,
                    InspectionFailureKind.MALFORMED_OUTPUT,
                    "texdef reported an invalid origin marker for '$name'.",
                    result.exitCode,
                )
            }

            path.isEmpty() -> {
                failure(
                    query,
                    InspectionFailureKind.MALFORMED_OUTPUT,
                    "texdef reported an empty origin for '$name'.",
                    result.exitCode,
                )
            }

            fileName.isNullOrBlank() -> {
                failure(
                    query,
                    InspectionFailureKind.MALFORMED_OUTPUT,
                    "texdef reported an invalid origin for '$name'.",
                    result.exitCode,
                )
            }

            else -> {
                QueryResult.Origin(
                    query,
                    DefinitionOrigin(
                        fileName = fileName,
                        path = path,
                    ),
                )
            }
        }
    }

    private fun parseSource(
        query: Query.Source,
        result: ProcessResult,
    ): QueryResult {
        val lines = result.standardOutput.lines()
        val header = findSourceHeader(lines)
        val text =
            if (header == null) {
                findAnswerBlock(lines, "\\${query.controlSequence.name}")?.text.orEmpty()
            } else {
                lines.drop(header.index + 1).joinToString("\n").trimEnd()
            }
        return when {
            text.trim() == "undefined" -> {
                failure(
                    query,
                    InspectionFailureKind.NOT_FOUND,
                    "texdef did not report source for '${query.controlSequence.name}'.",
                    result.exitCode,
                )
            }

            text.isBlank() -> {
                failure(
                    query,
                    sourceFailureKind(query, lines, result),
                    "texdef did not report source for '${query.controlSequence.name}'.",
                    result.exitCode,
                )
            }

            header == null && isMeaningOnlySource(query, text) -> {
                failure(
                    query,
                    InspectionFailureKind.NOT_FOUND,
                    "texdef did not report source for '${query.controlSequence.name}'.",
                    result.exitCode,
                )
            }

            header != null && (header.line < 1) -> {
                failure(
                    query,
                    InspectionFailureKind.MALFORMED_OUTPUT,
                    "texdef reported an invalid source line for '${query.controlSequence.name}'.",
                    result.exitCode,
                )
            }

            else -> {
                QueryResult.Source(
                    query,
                    SourceExcerpt(
                        text = text,
                        location =
                            header?.let {
                                SourceLocation(
                                    file = it.file,
                                    line = it.line,
                                )
                            },
                    ),
                )
            }
        }
    }

    private fun isMeaningOnlySource(
        query: Query.Source,
        text: String,
    ): Boolean {
        val trimmed = text.trim()
        return HEADERLESS_MACRO_MEANING.containsMatchIn(trimmed) ||
            trimmed == "\\${query.controlSequence.name}"
    }

    private fun findSourceHeader(lines: List<String>): SourceHeader? =
        lines.withIndex().firstNotNullOfOrNull { (index, line) ->
            SOURCE_HEADER.matchEntire(line)?.let { match ->
                SourceHeader(
                    index = index,
                    file = match.groupValues[1],
                    line = match.groupValues[2].toIntOrNull() ?: 0,
                )
            }
        }

    private data class SourceHeader(
        val index: Int,
        val file: String,
        val line: Int,
    )

    private fun sourceFailureKind(
        query: Query.Source,
        lines: List<String>,
        result: ProcessResult,
    ): InspectionFailureKind =
        if (
            "could not be found" in result.standardOutput ||
            hasUndefinedMeaning(query, lines)
        ) {
            InspectionFailureKind.NOT_FOUND
        } else {
            InspectionFailureKind.MALFORMED_OUTPUT
        }

    private fun hasUndefinedMeaning(
        query: Query.Source,
        lines: List<String>,
    ): Boolean {
        val header = "\\${query.controlSequence.name}:"
        val index = lines.indexOfFirst { it.trim() == header }
        return index >= 0 && lines.drop(index + 1).any { it.trim() == "undefined" }
    }

    private fun parseEnvironment(
        query: Query.EnvironmentEndpoints,
        result: ProcessResult,
    ): QueryResult {
        val blocks = answerBlocks(result.standardOutput.lines())
        val beginText = blocks.firstOrNull { it.matches("\\${query.environmentName}") }?.text
        val endText = blocks.firstOrNull { it.matches("\\end${query.environmentName}") }?.text
        val unsupported =
            "The transitional texdef environment query does not recover source or origin."
        return if (beginText == null || endText == null) {
            missingEnvironmentEndpoints(query, result)
        } else if (beginText.trim() == "undefined" || endText.trim() == "undefined") {
            missingEnvironmentEndpoints(query, result)
        } else {
            QueryResult.EnvironmentEndpoints(
                query = query,
                begin = endpoint(query.environmentName, beginText, unsupported),
                end = endpoint("end${query.environmentName}", endText, unsupported),
            )
        }
    }

    private fun missingEnvironmentEndpoints(
        query: Query.EnvironmentEndpoints,
        result: ProcessResult,
    ): QueryResult.Failure =
        failure(
            query,
            InspectionFailureKind.NOT_FOUND,
            "texdef did not report both endpoints for '${query.environmentName}'.",
            result.exitCode,
        )

    private fun endpoint(
        name: String,
        meaning: String,
        unsupported: String,
    ): QueryResult.EnvironmentEndpoint =
        QueryResult.EnvironmentEndpoint(
            controlSequence = ControlSequence(name),
            meaning = FactResult.Success(meaning),
            origin = FactResult.Unsupported(unsupported),
            source = FactResult.Unsupported(unsupported),
        )

    private fun parsePGFKey(
        query: Query.PGFKey,
        result: ProcessResult,
    ): QueryResult {
        val block = answerBlocks(result.standardOutput.lines()).firstOrNull()
        val meaning = block?.text.orEmpty()
        val handler = portableControlSequence(pgfHandlerName(query))
        return when {
            meaning.isBlank() || meaning.trim() == "undefined" -> {
                failure(
                    query,
                    InspectionFailureKind.NOT_FOUND,
                    "texdef did not report a handler for PGF key '${query.path}'.",
                    result.exitCode,
                )
            }

            handler == null -> {
                failure(
                    query,
                    InspectionFailureKind.NOT_FOUND,
                    "The PGF key path does not name a portable TeX control sequence.",
                    result.exitCode,
                )
            }

            else -> {
                val unsupported =
                    "The transitional texdef PGF query does not recover source or origin."
                QueryResult.PGFKey(
                    query = query,
                    handler = handler,
                    meaning = FactResult.Success(meaning),
                    origin = FactResult.Unsupported(unsupported),
                    source = FactResult.Unsupported(unsupported),
                )
            }
        }
    }

    private fun pgfHandlerName(query: Query.PGFKey): String =
        when (query.mode) {
            PGFKeyMode.COMMON -> "pgfk@${query.path}/.@cmd"
            PGFKeyMode.EXACT -> "pgfk@${query.path}"
        }

    private fun parseMetadata(
        query: Query.ComponentMetadata,
        result: ProcessResult,
    ): QueryResult = TexdefMetadataParser.parse(query, result)

    private fun failure(
        query: Query<*>,
        kind: InspectionFailureKind,
        message: String,
        exitCode: Int,
    ): QueryResult.Failure =
        QueryResult.Failure(
            query,
            InspectionDiagnostic(kind, message, exitCode),
        )

    private const val COMPILE_ERROR = "Compile error:"
    private const val NO_VALUE = "Error: Given command sequence does not contain a value."
    private const val ORIGIN_MARKER_SUFFIX = "\"."
    private val HEADERLESS_MACRO_MEANING =
        Regex("^(?:\\\\(?:long|outer|protected)\\s*)*macro:->")
    private val SOURCE_HEADER = Regex("^% (.+), line ([0-9]+):$")
}
