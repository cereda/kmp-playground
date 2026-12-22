// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine.internal

import org.islandoftex.cartouche.InspectionDiagnostic
import org.islandoftex.cartouche.InspectionEvent
import org.islandoftex.cartouche.InspectionEventSink
import org.islandoftex.cartouche.InspectionFailureKind
import org.islandoftex.cartouche.InspectionSession
import org.islandoftex.cartouche.ProcessCommand
import org.islandoftex.cartouche.ProcessResult
import org.islandoftex.cartouche.ProcessRunner
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.QueryKind
import org.islandoftex.cartouche.QueryResult
import org.islandoftex.cartouche.TeXEngine
import org.islandoftex.cartouche.engine.EngineProbeCache
import org.islandoftex.cartouche.engine.TeXEngineConfiguration
import org.islandoftex.cartouche.engine.controlSequence
import kotlin.random.Random

/** The outcome of interpreting one generated document. */
internal sealed interface EngineInspectionOutcome<out T> {
    /** A successfully interpreted document. */
    data class Success<T>(
        val value: T,
    ) : EngineInspectionOutcome<T>

    /** A document whose answer could not be interpreted. */
    data class Failure(
        val failure: QueryResult.Failure,
    ) : EngineInspectionOutcome<Nothing>
}

/** One generated TeX document and the process state around it. */
internal data class EngineExecution(
    val document: EngineDocument,
    val documentPath: String,
    val recorderPath: String,
    val workingDirectory: String,
    val outputDirectory: String,
    val jobName: String,
    val parsed: EngineParsedOutput?,
    val writeError: String?,
)

/** The stable inputs of one generated-document inspection. */
internal data class EngineInspectionTarget(
    val session: InspectionSession,
    val query: Query<*>,
    val resolution: EngineAssetResolution,
)

/** Optional protocol features requested for one generated document. */
internal data class EngineInspectionFeatures(
    val catalogNames: List<String> = emptyList(),
    val options: EngineDocumentOptions = EngineDocumentOptions(),
)

private data class EnginePreparedDocument(
    val execution: EngineExecution,
    val protocol: EngineProtocolSession,
)

private data class EngineReadyExecution(
    val execution: EngineExecution,
    val command: ProcessCommand,
)

/** Runs generated TeX documents and turns protocol failures into query failures. */
@Suppress("TooManyFunctions")
internal class EngineInspectionRunner(
    private val runner: ProcessRunner,
    private val configuration: TeXEngineConfiguration,
    private val fileSystem: EngineFileSystem,
    private val eventSink: InspectionEventSink = NoOpEngineEventSink,
    probeCache: EngineProbeCache? = null,
) {
    private val resolver =
        EngineAssetResolver(runner, configuration, fileSystem, eventSink, probeCache)

    /** Reports the first configured TeX engine version that can be reached. */
    fun version(): String =
        TeXEngine.entries.firstNotNullOfOrNull { engine -> resolver.engineVersion(engine) }
            ?: "unavailable"

    /** Reports whether the inventory tool and a TeX engine can be reached. */
    fun isAvailable(): Boolean =
        resolver.isToolAvailable() &&
            TeXEngine.entries.any { engine -> resolver.engineVersion(engine) != null }

    /** Inventories every asset needed by one session and query. */
    fun resolve(
        session: InspectionSession,
        query: Query<*>,
    ): EngineAssetResolution = resolver.resolve(session, query)

    /** Returns resolved stamp paths for a cached resolution of one query. */
    fun cachedResolvedStampPaths(
        session: InspectionSession,
        query: Query<*>,
    ): List<String> = resolver.cachedResolvedStampPaths(session, query)

    /** Returns resolved stamp paths for cached resolution kinds of one session. */
    fun cachedResolvedStampPaths(
        session: InspectionSession,
        kinds: List<QueryKind>,
    ): List<String> = resolver.cachedResolvedStampPaths(session, kinds)

    /** Resolves source files reported by ConTeXt in load order. */
    fun resolveContextSourcePaths(
        paths: List<String>,
        workingDirectory: String,
    ): List<String> = resolver.resolveContextSourcePaths(paths, workingDirectory)

    /** Resolves preloaded ConTeXt format sources from a format log. */
    fun resolveContextFormatSourcePaths(
        logPath: String?,
        workingDirectory: String,
    ): List<String> {
        if (logPath.isNullOrBlank()) {
            return emptyList()
        }
        return try {
            resolver.resolveContextFormatSourcePaths(logPath, workingDirectory)
        } catch (_: Exception) {
            emptyList()
        }
    }

    /** Runs one generated document and interprets its protocol answer. */
    fun <T> inspect(
        target: EngineInspectionTarget,
        features: EngineInspectionFeatures = EngineInspectionFeatures(),
        interpret: (EngineParsedOutput, EngineExecution) -> EngineInspectionOutcome<T>,
    ): EngineInspectionOutcome<T> {
        val prepared =
            prepareDocument(
                target.session,
                target.query,
                target.resolution,
                features.catalogNames,
                features.options,
            )
        val ready =
            prepareExecution(
                target.session,
                target.query,
                target.resolution,
                prepared.execution,
            )
        return try {
            when {
                ready.execution.writeError != null -> {
                    EngineInspectionOutcome.Failure(
                        failure(
                            target.query,
                            InspectionFailureKind.TOOL_ERROR,
                            ready.execution.writeError,
                            null,
                        ),
                    )
                }

                else -> {
                    val result = runner.run(ready.command)
                    val parsed =
                        parseOutput(
                            target = target,
                            features = features,
                            protocol = prepared.protocol,
                            document = ready.execution.document,
                            result = result,
                        )
                    eventSink.emit(
                        InspectionEvent.Protocol(
                            phase = parsed.protocolPhase(),
                        ),
                    )
                    val execution = ready.execution.copy(parsed = parsed)
                    interpret(parsed, execution)
                }
            }
        } finally {
            cleanup(ready.execution)
        }
    }

    private fun parseOutput(
        target: EngineInspectionTarget,
        features: EngineInspectionFeatures,
        protocol: EngineProtocolSession,
        document: EngineDocument,
        result: ProcessResult,
    ): EngineParsedOutput =
        EngineOutputParser.parse(
            query = target.query,
            result = result,
            protocol = protocol,
            options =
                EngineParseOptions(
                    expectedAssetMarkers =
                        document.assetMarkers.map { marker -> marker.marker },
                    expectedCatalogMeanings =
                        if (target.query.kind == QueryKind.DEFINITION_CATALOG) {
                            features.catalogNames
                        } else {
                            null
                        },
                    valueMode = features.options.valueMode,
                ),
        )

    /** Finds the first protocol or asset failure in one parsed answer. */
    fun failureFromParsed(
        query: Query<*>,
        parsed: EngineParsedOutput,
        resolution: EngineAssetResolution,
        document: EngineDocument,
    ): QueryResult.Failure? =
        when {
            parsed.missingAssets.isNotEmpty() -> {
                missingAssetFailure(
                    query,
                    resolution,
                    descriptions(parsed.missingAssets, document),
                )
            }

            parsed.compileError != null -> {
                if (parsed.missingFiles.isNotEmpty()) {
                    missingAssetFailure(
                        query,
                        resolution,
                        parsed.missingFiles,
                        parsed.exitCode,
                    )
                } else {
                    failure(
                        query,
                        InspectionFailureKind.COMPILE_ERROR,
                        parsed.compileError,
                        parsed.exitCode,
                    )
                }
            }

            parsed.toolError != null -> {
                failure(
                    query,
                    InspectionFailureKind.TOOL_ERROR,
                    parsed.toolError,
                    parsed.exitCode,
                )
            }

            parsed.malformed != null -> {
                failure(
                    query,
                    InspectionFailureKind.MALFORMED_OUTPUT,
                    parsed.malformed,
                    parsed.exitCode,
                )
            }

            parsed.answerAbsent -> {
                failure(
                    query,
                    InspectionFailureKind.NOT_FOUND,
                    "The TeX engine did not return an answer for ${queryDescription(query)}.",
                    parsed.exitCode,
                )
            }

            else -> {
                null
            }
        }

    /** Builds a typed missing-asset failure. */
    fun missingAssetFailure(
        query: Query<*>,
        resolution: EngineAssetResolution,
        descriptions: List<String>,
        exitCode: Int? = null,
    ): QueryResult.Failure {
        val details = descriptions.distinct().joinToString("; ")
        val engineVersion = resolution.engineVersion ?: "unknown"
        val toolVersion = resolution.toolVersion ?: "unknown"
        val message =
            "Cannot inspect with the ${resolution.engine} TeX engine " +
                "(version: $engineVersion): required assets are missing: $details. " +
                "Kpathsea tool version: $toolVersion; working directory: ${resolution.workingDirectory}."
        return failure(query, InspectionFailureKind.MISSING_ASSET, message, exitCode)
    }

    /** Builds one typed query failure. */
    fun failure(
        query: Query<*>,
        kind: InspectionFailureKind,
        message: String,
        exitCode: Int?,
    ): QueryResult.Failure =
        QueryResult.Failure(
            query = query,
            diagnostic = InspectionDiagnostic(kind, message, exitCode),
        )

    /** Builds the standard malformed-answer failure. */
    fun malformedFailure(query: Query<*>): QueryResult.Failure =
        failure(
            query,
            InspectionFailureKind.MALFORMED_OUTPUT,
            "The TeX engine's answer did not have the shape Cartouche understands.",
            null,
        )

    private fun prepareExecution(
        session: InspectionSession,
        query: Query<*>,
        resolution: EngineAssetResolution,
        execution: EngineExecution,
    ): EngineReadyExecution {
        val command =
            EngineCommandBuilder.build(
                session = session,
                query = query,
                configuration = configuration,
                executable = resolvedEngineExecutable(resolution),
                documentPath = execution.documentPath,
                jobName = execution.jobName,
                workingDirectory = execution.workingDirectory,
            )
        val layout =
            EngineInvocationLayoutParser.parse(
                arguments = command.arguments,
                fallbackJobName = execution.jobName,
                workingDirectory = execution.workingDirectory,
                fileSystem = fileSystem,
            )
        return EngineReadyExecution(
            execution =
                execution.copy(
                    recorderPath = joinEnginePath(layout.outputDirectory, "${layout.jobName}.fls"),
                    outputDirectory = layout.outputDirectory,
                    jobName = layout.jobName,
                ),
            command = command,
        )
    }

    private fun prepareDocument(
        session: InspectionSession,
        query: Query<*>,
        resolution: EngineAssetResolution,
        catalogNames: List<String>,
        options: EngineDocumentOptions,
    ): EnginePreparedDocument {
        val identifier = newIdentifier()
        val protocol = EngineProtocolSession(identifier)
        val document =
            EngineDocumentBuilder.build(
                session = session,
                query = query,
                protocol = protocol,
                catalogNames = catalogNames,
                options = options,
            )
        val jobName = "cartouche-engine-$identifier"
        val documentPath = joinEnginePath(resolution.documentDirectory, "$jobName.tex")
        val recorderPath = joinEnginePath(resolution.workingDirectory, "$jobName.fls")
        val execution =
            EngineExecution(
                document = document,
                documentPath = documentPath,
                recorderPath = recorderPath,
                workingDirectory = resolution.workingDirectory,
                outputDirectory = resolution.workingDirectory,
                jobName = jobName,
                parsed = null,
                writeError = null,
            )
        val writeError =
            if (fileSystem.writeText(documentPath, document.text)) {
                null
            } else {
                "Could not write the TeX inspection document in '${resolution.documentDirectory}'."
            }
        return EnginePreparedDocument(
            execution = execution.copy(writeError = writeError),
            protocol = protocol,
        )
    }

    private fun resolvedEngineExecutable(resolution: EngineAssetResolution): String {
        val requirement =
            EngineAssetRequirement.Engine(configuration.executables[resolution.engine])
        return resolution.resolvedPaths.getValue(requirement)
    }

    private fun cleanup(execution: EngineExecution) {
        val paths =
            buildList {
                add(execution.documentPath)
                listOf(
                    ".log",
                    ".fls",
                    ".aux",
                    ".out",
                    ".toc",
                    ".lof",
                    ".lot",
                    ".pdf",
                    ".xdv",
                    ".dvi",
                    ".nav",
                    ".snm",
                    ".vrb",
                    ".tuc",
                    ".tuo",
                ).forEach { extension ->
                    add(joinEnginePath(execution.outputDirectory, execution.jobName + extension))
                }
            }
        val successful =
            paths
                .filter { path -> fileSystem.isReadableFile(path) }
                .map { path -> fileSystem.delete(path) }
                .all { deleted -> deleted }
        eventSink.emit(
            InspectionEvent.Cleanup(
                phase =
                    if (successful) {
                        InspectionEvent.Cleanup.Phase.COMPLETED
                    } else {
                        InspectionEvent.Cleanup.Phase.FAILED
                    },
            ),
        )
    }

    private fun descriptions(
        markers: List<String>,
        document: EngineDocument,
    ): List<String> =
        document.assetMarkers
            .filter { marker -> marker.marker in markers }
            .map { marker -> marker.description }

    private fun queryDescription(query: Query<*>): String =
        when (query) {
            is Query.DefinitionCatalog -> "the definition catalog"
            is Query.ComponentMetadata -> "'${query.name}'"
            is Query.EnvironmentEndpoints -> "the environment endpoints"
            is Query.PGFKey -> "the PGF key"
            else -> "'${query.controlSequence.name}'"
        }

    private fun newIdentifier(): String =
        Random.nextLong().toULong().toString(HEX_RADIX) +
            Random.nextLong().toULong().toString(HEX_RADIX)

    private companion object {
        const val HEX_RADIX = 16
    }
}

private fun EngineParsedOutput.protocolPhase(): InspectionEvent.Protocol.Phase =
    if (completed && malformed == null) {
        InspectionEvent.Protocol.Phase.PARSED
    } else {
        InspectionEvent.Protocol.Phase.FAILED
    }
