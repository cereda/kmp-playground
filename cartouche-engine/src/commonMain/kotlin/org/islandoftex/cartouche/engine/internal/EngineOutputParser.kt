// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine.internal

import org.islandoftex.cartouche.ProcessResult
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.QueryKind

/** The protocol facts recovered from one TeX process result. */
internal data class EngineParsedOutput(
    val meaning: String?,
    val value: String?,
    val originFile: String?,
    val formatLogPath: String?,
    val loadedSourceFiles: List<String>,
    val catalogMeanings: Map<String, String>,
    val missingAssets: List<String>,
    val missingFiles: List<String>,
    val completed: Boolean,
    val compileError: String?,
    val toolError: String?,
    val malformed: String?,
    val answerAbsent: Boolean,
    val exitCode: Int,
)

/** Optional expectations applied while parsing one engine output. */
internal data class EngineParseOptions(
    val expectedAssetMarkers: List<String> = emptyList(),
    val expectedCatalogMeanings: List<String>? = null,
    val valueMode: EngineValueMode = EngineValueMode.VALUE_ONLY,
)

/** Parses the versioned markers emitted by a generated TeX document. */
internal object EngineOutputParser {
    /** Parses one process result against one query's protocol session. */
    fun parse(
        query: Query<*>,
        result: ProcessResult,
        protocol: EngineProtocolSession,
        options: EngineParseOptions = EngineParseOptions(),
    ): EngineParsedOutput {
        val lines = result.standardOutput.lines().map { line -> protocolLine(line, protocol) }
        val malformed = mutableListOf<String>()
        val frames = readExpectedFrames(query, lines, protocol, malformed, options)
        val missingAssets = options.expectedAssetMarkers.filter { marker -> lines.any { marker in it } }
        val completion = readCompletion(lines, protocol, malformed)
        validateKnownFrames(
            EngineFrameExpectation(
                query = query,
                protocol = protocol,
                expectedAssetMarkers = options.expectedAssetMarkers,
                expectedCatalogMeanings = options.expectedCatalogMeanings,
                valueMode = options.valueMode,
            ),
            lines,
            malformed,
        )
        val diagnostics = processDiagnostics(result)
        if (
            !completion.completed &&
            hasNoFailure(malformed, diagnostics.compileError, diagnostics.toolError)
        ) {
            malformed += "The protocol completion marker was absent."
        }
        val answerAbsent =
            answerAbsent(
                query = query,
                frames = frames,
                expectedCatalogMeanings = options.expectedCatalogMeanings,
                hasNoFailure = hasNoFailure(malformed, diagnostics.compileError, diagnostics.toolError),
                valueMode = options.valueMode,
            )
        return EngineParsedOutput(
            meaning = frames.meaning.value,
            value = frames.value.value,
            originFile = frames.origin.value,
            formatLogPath = frames.formatLog.value,
            loadedSourceFiles = contextLoadedSourceFiles(result.standardOutput),
            catalogMeanings = frames.catalog.toMap(),
            missingAssets = missingAssets,
            missingFiles = diagnostics.missingFiles,
            completed = completion.completed,
            compileError = diagnostics.compileError,
            toolError = diagnostics.toolError,
            malformed = malformed.firstOrNull(),
            answerAbsent = answerAbsent,
            exitCode = result.exitCode,
        )
    }

    private fun processDiagnostics(result: ProcessResult): ProcessDiagnostics {
        val compileError = compileError(result)
        val toolError =
            if (result.exitCode != 0 && compileError == null) {
                toolError(result)
            } else {
                null
            }
        return ProcessDiagnostics(
            compileError = compileError,
            missingFiles = compileError?.let(::missingFiles).orEmpty(),
            toolError = toolError,
        )
    }

    private fun answerAbsent(
        query: Query<*>,
        frames: ExpectedFrames,
        expectedCatalogMeanings: List<String>?,
        hasNoFailure: Boolean,
        valueMode: EngineValueMode,
    ): Boolean {
        val expectedFrame = if (frames.value.value != null) frames.value else frames.meaning
        return when {
            query.kind == QueryKind.DEFINITION_CATALOG && expectedCatalogMeanings == null -> {
                false
            }

            query.kind == QueryKind.VALUE && valueMode == EngineValueMode.COMBINED -> {
                frames.meaning.value == null && hasNoFailure
            }

            expectedCatalogMeanings != null -> {
                frames.catalog.size < expectedCatalogMeanings.size && hasNoFailure
            }

            else -> {
                expectedFrame.value == null && hasNoFailure
            }
        }
    }

    private fun readCompletion(
        lines: List<String>,
        protocol: EngineProtocolSession,
        malformed: MutableList<String>,
    ): ProtocolCompletion {
        val doneIndexes = lines.indices.filter { index -> lines[index].trim() == protocol.done }
        if (doneIndexes.size > 1) {
            malformed += "The protocol completion marker was repeated."
        }
        return ProtocolCompletion(completed = doneIndexes.size == 1)
    }

    private fun readExpectedFrames(
        query: Query<*>,
        lines: List<String>,
        protocol: EngineProtocolSession,
        malformed: MutableList<String>,
        options: EngineParseOptions,
    ): ExpectedFrames =
        when {
            options.expectedCatalogMeanings != null -> {
                ExpectedFrames(
                    meaning = FrameRead.absent(),
                    value = FrameRead.absent(),
                    origin = FrameRead.absent(),
                    catalog =
                        readCatalogFrames(
                            lines,
                            protocol,
                            options.expectedCatalogMeanings,
                            malformed,
                        ),
                )
            }

            query.kind == QueryKind.DEFINITION_CATALOG -> {
                ExpectedFrames(
                    meaning = FrameRead.absent(),
                    value = FrameRead.absent(),
                    origin = FrameRead.absent(),
                    catalog = emptyList(),
                )
            }

            else -> {
                readControlSequenceFrames(query, lines, protocol, malformed, options.valueMode)
            }
        }

    private fun readControlSequenceFrames(
        query: Query<*>,
        lines: List<String>,
        protocol: EngineProtocolSession,
        malformed: MutableList<String>,
        valueMode: EngineValueMode,
    ): ExpectedFrames {
        val meaning =
            when {
                query.kind == QueryKind.VALUE && valueMode == EngineValueMode.VALUE_ONLY -> {
                    FrameRead.absent()
                }

                else -> {
                    readFrame(lines, meaningFrame(protocol), malformed)
                }
            }
        val value =
            when {
                query.kind == QueryKind.VALUE -> {
                    readFrame(lines, valueFrame(protocol), malformed)
                }

                else -> {
                    FrameRead.absent()
                }
            }
        if (query.kind == QueryKind.VALUE && valueMode == EngineValueMode.COMBINED) {
            if (meaning.value == null && value.value != null) {
                malformed += "The value answer appeared without its meaning answer."
            }
        }
        val origin =
            if (query.kind == QueryKind.ORIGIN || query.kind == QueryKind.SOURCE) {
                readFrame(lines, originFrame(protocol), malformed)
            } else {
                FrameRead.absent()
            }
        val formatLog =
            if (query.kind == QueryKind.ORIGIN || query.kind == QueryKind.SOURCE) {
                readFrame(lines, formatLogFrame(protocol), malformed)
            } else {
                FrameRead.absent()
            }
        return ExpectedFrames(meaning, value, origin, emptyList(), formatLog)
    }

    private fun readFrame(
        lines: List<String>,
        frame: ProtocolFrame,
        malformed: MutableList<String>,
    ): FrameRead {
        val indexes = protocolFrameIndexes(lines, frame)
        val countError =
            if (indexes.isEmpty) {
                null
            } else {
                frameCountError(indexes, frame.description)
            }
        val value =
            when {
                indexes.isEmpty -> {
                    null
                }

                countError != null -> {
                    malformed += countError
                    null
                }

                else -> {
                    readFrameValue(lines, frame, indexes, malformed)
                }
            }
        return when {
            indexes.isEmpty -> FrameRead.absent()
            value == null -> FrameRead.invalid()
            else -> FrameRead(value)
        }
    }

    private fun protocolFrameIndexes(
        lines: List<String>,
        frame: ProtocolFrame,
    ): ProtocolFrameIndexes =
        ProtocolFrameIndexes(
            begins = lines.indices.filter { index -> lines[index].trim() == frame.begin },
            payloads =
                lines.indices.filter { index ->
                    lines[index].trim().startsWith(frame.payload)
                },
            ends = lines.indices.filter { index -> lines[index].trim() == frame.end },
        )

    private fun frameCountError(
        indexes: ProtocolFrameIndexes,
        description: String,
    ): String? =
        when {
            indexes.begins.size != 1 -> {
                "The $description answer did not have exactly one begin frame."
            }

            indexes.payloads.size != 1 -> {
                "The $description answer did not have exactly one payload frame."
            }

            indexes.ends.size != 1 -> {
                "The $description answer did not have exactly one end frame."
            }

            else -> {
                null
            }
        }

    private fun readFrameValue(
        lines: List<String>,
        frame: ProtocolFrame,
        indexes: ProtocolFrameIndexes,
        malformed: MutableList<String>,
    ): String? {
        val beginIndex = indexes.begins.single()
        val payloadIndex = indexes.payloads.single()
        val endIndex = indexes.ends.single()
        return when {
            beginIndex >= payloadIndex || payloadIndex >= endIndex -> {
                malformed += "The ${frame.description} answer frames were out of order."
                null
            }

            lines.subList(payloadIndex + 1, endIndex).any { line -> line.isNotBlank() } -> {
                malformed += "The ${frame.description} answer payload was not a single line."
                null
            }

            else -> {
                val payload = lines[payloadIndex].trim().removePrefix(frame.payload).trimEnd()
                if (payload.isEmpty()) {
                    malformed += "The ${frame.description} answer was empty."
                    null
                } else {
                    payload
                }
            }
        }
    }

    private fun readCatalogFrames(
        lines: List<String>,
        protocol: EngineProtocolSession,
        expectedNames: List<String>,
        malformed: MutableList<String>,
    ): List<Pair<String, String>> {
        val indexes = catalogIndexes(lines, protocol)
        return when {
            indexes.isEmpty -> {
                emptyList()
            }

            !indexes.hasExpectedCount(expectedNames.size) -> {
                malformed += "The catalog answer did not have the expected number of frames."
                emptyList()
            }

            else -> {
                val answers =
                    expectedNames.indices.mapNotNull { index ->
                        readCatalogFrame(
                            context = CatalogFrameContext(lines, protocol, malformed),
                            indexes = indexes,
                            index = index,
                            expectedName = expectedNames[index],
                        )
                    }
                if (answers.map { answer -> answer.first }.distinct().size != answers.size) {
                    malformed += "The catalog answer repeated a definition name."
                }
                answers
            }
        }
    }

    private fun catalogIndexes(
        lines: List<String>,
        protocol: EngineProtocolSession,
    ): CatalogIndexes =
        CatalogIndexes(
            begins =
                lines.indices.filter { index ->
                    lines[index].trim() == protocol.catalogBegin
                },
            names =
                lines.indices.filter { index ->
                    lines[index].trim().startsWith(protocol.catalogNamePayload)
                },
            meanings =
                lines.indices.filter { index ->
                    lines[index].trim().startsWith(protocol.catalogMeaningPayload)
                },
            ends =
                lines.indices.filter { index ->
                    lines[index].trim() == protocol.catalogEnd
                },
        )

    private fun readCatalogFrame(
        context: CatalogFrameContext,
        indexes: CatalogIndexes,
        index: Int,
        expectedName: String,
    ): Pair<String, String>? {
        val frame = catalogFrame(context, indexes, index)
        val error = catalogFrameError(context, frame, expectedName)
        if (error != null) {
            context.malformed += error
        }
        return if (error == null) frame.nameValue to frame.meaningValue else null
    }

    private fun catalogFrame(
        context: CatalogFrameContext,
        indexes: CatalogIndexes,
        index: Int,
    ): CatalogFrame {
        val name = indexes.names[index]
        val meaning = indexes.meanings[index]
        return CatalogFrame(
            begin = indexes.begins[index],
            name = name,
            meaning = meaning,
            end = indexes.ends[index],
            nameValue =
                context.lines[name]
                    .trim()
                    .removePrefix(context.protocol.catalogNamePayload)
                    .trimEnd()
                    .removePrefix("\\"),
            meaningValue =
                context.lines[meaning]
                    .trim()
                    .removePrefix(context.protocol.catalogMeaningPayload)
                    .trimEnd(),
        )
    }

    private fun catalogFrameError(
        context: CatalogFrameContext,
        frame: CatalogFrame,
        expectedName: String,
    ): String? {
        val payloadError =
            if (frame.isOrdered) {
                catalogPayloadError(context, frame)
            } else {
                null
            }
        val valueError =
            if (payloadError == null) {
                catalogValueError(frame, expectedName)
            } else {
                null
            }
        return when {
            !frame.isOrdered -> "The catalog answer frames were out of order."
            payloadError != null -> payloadError
            valueError != null -> valueError
            else -> null
        }
    }

    private fun catalogPayloadError(
        context: CatalogFrameContext,
        frame: CatalogFrame,
    ): String? {
        val nameContinued =
            context.lines.subList(frame.name + 1, frame.meaning).any { line -> line.isNotBlank() }
        val meaningContinued =
            context.lines.subList(frame.meaning + 1, frame.end).any { line -> line.isNotBlank() }
        return if (nameContinued || meaningContinued) {
            "A catalog answer payload was not a single line."
        } else {
            null
        }
    }

    private fun catalogValueError(
        frame: CatalogFrame,
        expectedName: String,
    ): String? =
        when {
            frame.nameValue.isEmpty() || frame.meaningValue.isEmpty() -> {
                "A catalog answer payload was empty."
            }

            frame.nameValue != expectedName -> {
                "The catalog answer names were out of order: " +
                    "expected '$expectedName', found '${frame.nameValue}'."
            }

            else -> {
                null
            }
        }

    private fun validateKnownFrames(
        expectation: EngineFrameExpectation,
        lines: List<String>,
        malformed: MutableList<String>,
    ) {
        val protocol = expectation.protocol
        val exactFrames = mutableSetOf(protocol.done)
        val payloadFrames = mutableListOf<String>()
        if (expectation.expectedCatalogMeanings != null) {
            exactFrames += protocol.catalogBegin
            exactFrames += protocol.catalogEnd
            payloadFrames += protocol.catalogNamePayload
            payloadFrames += protocol.catalogMeaningPayload
        } else if (expectation.query.kind != QueryKind.DEFINITION_CATALOG) {
            if (expectation.query.kind == QueryKind.VALUE) {
                if (expectation.valueMode == EngineValueMode.COMBINED) {
                    exactFrames += protocol.meaningBegin
                    exactFrames += protocol.meaningEnd
                    payloadFrames += protocol.meaningPayload
                }
                exactFrames += protocol.valueBegin
                exactFrames += protocol.valueEnd
                payloadFrames += protocol.valuePayload
            } else {
                exactFrames += protocol.meaningBegin
                exactFrames += protocol.meaningEnd
                payloadFrames += protocol.meaningPayload
            }
        }
        if (expectation.query.kind == QueryKind.ORIGIN || expectation.query.kind == QueryKind.SOURCE) {
            exactFrames += protocol.originFileBegin
            exactFrames += protocol.originFileEnd
            payloadFrames += protocol.originFilePayload
            exactFrames += protocol.formatLogBegin
            exactFrames += protocol.formatLogEnd
            payloadFrames += protocol.formatLogPayload
        }
        lines.forEach { rawLine ->
            val line = rawLine.trim()
            if (protocol.prefix !in line) {
                return@forEach
            }
            val known =
                line in exactFrames ||
                    line in expectation.expectedAssetMarkers ||
                    payloadFrames.any { payload -> line.startsWith(payload) }
            if (!known) {
                malformed += "The TeX engine emitted an unknown protocol frame."
            }
        }
    }

    private fun hasNoFailure(
        malformed: List<String>,
        compileError: String?,
        toolError: String?,
    ): Boolean = malformed.isEmpty() && compileError == null && toolError == null

    private fun compileError(result: ProcessResult): String? {
        if (result.exitCode == 0) {
            return null
        }
        val output = result.standardOutput + "\n" + result.standardError
        val lines = output.lines()
        val errorLine = lines.indexOfFirst { line -> isCompileError(line) }
        return if (errorLine < 0) {
            null
        } else {
            lines
                .drop(errorLine)
                .takeWhile { line ->
                    !line.startsWith("Transcript written") &&
                        !line.startsWith("Output written") &&
                        !line.startsWith("mtx-context")
                }.joinToString("\n")
                .trim()
        }
    }

    private fun protocolLine(
        rawLine: String,
        protocol: EngineProtocolSession,
    ): String {
        val line = rawLine.trim()
        val prefixIndex = line.indexOf(protocol.prefix)
        return if (prefixIndex > 0) line.substring(prefixIndex) else line
    }

    private fun contextLoadedSourceFiles(output: String): List<String> =
        output
            .lines()
            .mapNotNull { rawLine ->
                CONTEXT_OPEN_SOURCE.find(rawLine.trim())?.groupValues?.get(1)
            }.distinct()

    private fun isCompileError(line: String): Boolean =
        line.startsWith("!") ||
            "Fatal format file error" in line ||
            line.startsWith("Emergency stop") ||
            FILE_LINE_ERROR.matches(line) ||
            ENGINE_ERROR_PREFIXES.any { prefix -> line.startsWith(prefix) }

    private fun missingFiles(compileError: String): List<String> =
        MISSING_FILE_PATTERNS
            .flatMap { pattern -> pattern.findAll(compileError) }
            .map { match -> match.groupValues[1] }
            .distinct()
            .toList()

    private fun toolError(result: ProcessResult): String {
        val output =
            sequenceOf(result.standardError, result.standardOutput)
                .map { it.trim() }
                .firstOrNull { it.isNotBlank() }
                .orEmpty()
        return output.ifBlank { "The TeX engine exited with code ${result.exitCode}." }
    }

    private fun meaningFrame(protocol: EngineProtocolSession): ProtocolFrame =
        ProtocolFrame(
            begin = protocol.meaningBegin,
            payload = protocol.meaningPayload,
            end = protocol.meaningEnd,
            description = "meaning",
        )

    private fun valueFrame(protocol: EngineProtocolSession): ProtocolFrame =
        ProtocolFrame(
            begin = protocol.valueBegin,
            payload = protocol.valuePayload,
            end = protocol.valueEnd,
            description = "value",
        )

    private fun originFrame(protocol: EngineProtocolSession): ProtocolFrame =
        ProtocolFrame(
            begin = protocol.originFileBegin,
            payload = protocol.originFilePayload,
            end = protocol.originFileEnd,
            description = "definition file",
        )

    private fun formatLogFrame(protocol: EngineProtocolSession): ProtocolFrame =
        ProtocolFrame(
            begin = protocol.formatLogBegin,
            payload = protocol.formatLogPayload,
            end = protocol.formatLogEnd,
            description = "format provenance log",
        )

    private data class ProcessDiagnostics(
        val compileError: String?,
        val missingFiles: List<String>,
        val toolError: String?,
    )

    private data class ProtocolCompletion(
        val completed: Boolean,
    )

    private data class ProtocolFrame(
        val begin: String,
        val payload: String,
        val end: String,
        val description: String,
    )

    private data class ExpectedFrames(
        val meaning: FrameRead,
        val value: FrameRead,
        val origin: FrameRead,
        val catalog: List<Pair<String, String>>,
        val formatLog: FrameRead = FrameRead.absent(),
    )

    private data class EngineFrameExpectation(
        val query: Query<*>,
        val protocol: EngineProtocolSession,
        val expectedAssetMarkers: List<String>,
        val expectedCatalogMeanings: List<String>?,
        val valueMode: EngineValueMode,
    )

    private data class ProtocolFrameIndexes(
        val begins: List<Int>,
        val payloads: List<Int>,
        val ends: List<Int>,
    ) {
        val isEmpty: Boolean
            get() = listOf(begins, payloads, ends).all { indexes -> indexes.isEmpty() }
    }

    private data class CatalogFrame(
        val begin: Int,
        val name: Int,
        val meaning: Int,
        val end: Int,
        val nameValue: String,
        val meaningValue: String,
    ) {
        val isOrdered: Boolean
            get() = begin < name && name < meaning && meaning < end
    }

    private data class CatalogFrameContext(
        val lines: List<String>,
        val protocol: EngineProtocolSession,
        val malformed: MutableList<String>,
    )

    private data class CatalogIndexes(
        val begins: List<Int>,
        val names: List<Int>,
        val meanings: List<Int>,
        val ends: List<Int>,
    ) {
        private val groups: List<List<Int>>
            get() = listOf(begins, names, meanings, ends)

        val isEmpty: Boolean
            get() = groups.all { indexes -> indexes.isEmpty() }

        fun hasExpectedCount(count: Int): Boolean = groups.all { indexes -> indexes.size == count }
    }

    private data class FrameRead(
        val value: String?,
    ) {
        companion object {
            fun absent(): FrameRead = FrameRead(null)

            fun invalid(): FrameRead = FrameRead(null)
        }
    }
}

private val CONTEXT_OPEN_SOURCE =
    Regex("^open source\\s+>\\s+level \\d+,\\s*order \\d+,\\s*name '(.*)'$")
private val FILE_LINE_ERROR = Regex("^.+:\\d+: .+$")
private val ENGINE_ERROR_PREFIXES =
    listOf(
        "pdfTeX error",
        "LuaTeX error",
        "XeTeX error",
        "LuaMetaTeX error",
        "ConTeXt error",
        "tex error",
    )
private val MISSING_FILE_PATTERNS =
    listOf(
        Regex("File [`']([^'`]+)' not found"),
        Regex("I can't find file [`']([^'`]+)'"),
        Regex("No file [`']([^'`]+)'"),
    )
