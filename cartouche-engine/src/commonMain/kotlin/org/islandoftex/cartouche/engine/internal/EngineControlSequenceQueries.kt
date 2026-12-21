// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine.internal

import org.islandoftex.cartouche.ComponentDependency
import org.islandoftex.cartouche.ControlSequence
import org.islandoftex.cartouche.DefinitionOrigin
import org.islandoftex.cartouche.EnvironmentFileDependency
import org.islandoftex.cartouche.FactResult
import org.islandoftex.cartouche.InspectionFailureKind
import org.islandoftex.cartouche.InspectionSession
import org.islandoftex.cartouche.ModuleDependency
import org.islandoftex.cartouche.ProductDependency
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.QueryResult
import org.islandoftex.cartouche.SourceExcerpt
import org.islandoftex.cartouche.SourceLocation
import org.islandoftex.cartouche.TeXTarget
import org.islandoftex.cartouche.engine.EngineProbeCache
import org.islandoftex.cartouche.engine.controlSequence

/** Executes queries that address one TeX control sequence. */
internal class EngineControlSequenceQueries(
    private val runner: EngineInspectionRunner,
    private val fileSystem: EngineFileSystem,
    private val probeCache: EngineProbeCache? = null,
) {
    /** Executes one meaning, value, origin, source, or inspection query. */
    fun execute(
        session: InspectionSession,
        query: Query<*>,
    ): QueryResult =
        when (query) {
            is Query.Inspect -> inspect(session, query)
            is Query.Meaning -> meaning(session, query)
            is Query.Value -> value(session, query)
            is Query.Origin -> origin(session, query)
            is Query.Source -> source(session, query)
            else -> error("This query does not address a control sequence.")
        }

    /** Executes one meaning query. */
    fun meaning(
        session: InspectionSession,
        query: Query.Meaning,
        options: EngineDocumentOptions = EngineDocumentOptions(),
    ): QueryResult =
        when (val preparation = prepare(session, query)) {
            is EngineQueryPreparation.Failed -> {
                preparation.failure
            }

            is EngineQueryPreparation.Ready -> {
                val outcome =
                    meaningOutcome(
                        session = session,
                        query = query,
                        resolution = preparation.resolution,
                        failureQuery = query,
                        options = options,
                    )
                when (outcome) {
                    is EngineInspectionOutcome.Failure -> outcome.failure
                    is EngineInspectionOutcome.Success -> QueryResult.Meaning(query, outcome.value)
                }
            }
        }

    /** Executes one value query. */
    fun value(
        session: InspectionSession,
        query: Query.Value,
    ): QueryResult =
        when (val preparation = prepare(session, query)) {
            is EngineQueryPreparation.Failed -> {
                preparation.failure
            }

            is EngineQueryPreparation.Ready -> {
                val outcome =
                    meaningOutcome(
                        session = session,
                        query = Query.Meaning(query.controlSequence),
                        resolution = preparation.resolution,
                        failureQuery = query,
                    )
                when (outcome) {
                    is EngineInspectionOutcome.Failure -> {
                        outcome.failure
                    }

                    is EngineInspectionOutcome.Success -> {
                        valueFromMeaning(session, query, preparation.resolution, outcome.value)
                    }
                }
            }
        }

    /** Executes one origin query. */
    fun origin(
        session: InspectionSession,
        query: Query.Origin,
        options: EngineDocumentOptions = EngineDocumentOptions(),
    ): QueryResult = originAndSource(session, query.controlSequence, options, query).origin

    /** Executes one source query. */
    fun source(
        session: InspectionSession,
        query: Query.Source,
        options: EngineDocumentOptions = EngineDocumentOptions(),
    ): QueryResult = originAndSource(session, query.controlSequence, options, query).source

    private fun meaningOutcome(
        session: InspectionSession,
        query: Query.Meaning,
        resolution: EngineAssetResolution,
        failureQuery: Query<*>,
        options: EngineDocumentOptions = EngineDocumentOptions(),
    ): EngineInspectionOutcome<String> =
        runner.inspect(
            target =
                EngineInspectionTarget(
                    session = session,
                    query = query,
                    resolution = resolution,
                ),
            features = EngineInspectionFeatures(options = options),
        ) { parsed, execution ->
            val failure =
                runner.failureFromParsed(
                    failureQuery,
                    parsed,
                    resolution,
                    execution.document,
                )
            if (failure != null) {
                EngineInspectionOutcome.Failure(failure)
            } else {
                val meaning = parsed.meaning
                if (meaning == null) {
                    EngineInspectionOutcome.Failure(runner.malformedFailure(failureQuery))
                } else {
                    EngineInspectionOutcome.Success(meaning)
                }
            }
        }

    private fun valueWithMeaning(
        session: InspectionSession,
        query: Query.Value,
        meaningResult: QueryResult,
    ): QueryResult =
        when (val preparation = prepare(session, query)) {
            is EngineQueryPreparation.Failed -> {
                preparation.failure
            }

            is EngineQueryPreparation.Ready -> {
                when (meaningResult) {
                    is QueryResult.Meaning -> {
                        valueFromMeaning(session, query, preparation.resolution, meaningResult.text)
                    }

                    is QueryResult.Failure -> {
                        QueryResult.Failure(query, meaningResult.diagnostic)
                    }

                    else -> {
                        runner.malformedFailure(query)
                    }
                }
            }
        }

    private fun originAndSource(
        session: InspectionSession,
        controlSequence: ControlSequence,
        options: EngineDocumentOptions = EngineDocumentOptions(),
        targetQuery: Query<*> = Query.Origin(controlSequence),
    ): OriginAndSource {
        val originQuery = Query.Origin(controlSequence)
        val sourceQuery = Query.Source(controlSequence)
        return when (val preparation = prepare(session, targetQuery)) {
            is EngineQueryPreparation.Failed -> {
                OriginAndSource(
                    origin = preparation.failure.withQuery(originQuery),
                    source = preparation.failure.withQuery(sourceQuery),
                )
            }

            is EngineQueryPreparation.Ready -> {
                val outcome =
                    runner.inspect(
                        target =
                            EngineInspectionTarget(
                                session = session,
                                query = targetQuery,
                                resolution = preparation.resolution,
                            ),
                        features = EngineInspectionFeatures(options = options),
                    ) { parsed, execution ->
                        interpretOriginAndSource(
                            session = session,
                            originQuery = originQuery,
                            sourceQuery = sourceQuery,
                            resolution = preparation.resolution,
                            parsed = parsed,
                            execution = execution,
                        )
                    }
                when (outcome) {
                    is EngineInspectionOutcome.Failure -> {
                        OriginAndSource(
                            origin = outcome.failure.withQuery(originQuery),
                            source = outcome.failure.withQuery(sourceQuery),
                        )
                    }

                    is EngineInspectionOutcome.Success -> {
                        outcome.value
                    }
                }
            }
        }
    }

    @Suppress("LongParameterList")
    private fun interpretOriginAndSource(
        session: InspectionSession,
        originQuery: Query.Origin,
        sourceQuery: Query.Source,
        resolution: EngineAssetResolution,
        parsed: EngineParsedOutput,
        execution: EngineExecution,
    ): EngineInspectionOutcome<OriginAndSource> {
        val failure = sourceFailure(originQuery, parsed, resolution, execution)
        if (failure != null) {
            return EngineInspectionOutcome.Success(
                OriginAndSource(
                    origin = failure,
                    source = failure.withQuery(sourceQuery),
                ),
            )
        }
        val locator = sourceLocator(resolution)
        val location = locateDefinition(session, originQuery, resolution, locator, execution)
        val originPath =
            location?.path ?: parsed.originFile?.let { originFile ->
                locator.resolveOriginFile(originFile, execution.recorderPath)
            }
        val origin =
            if (originPath == null) {
                definitionNotFound(originQuery)
            } else {
                QueryResult.Origin(
                    query = originQuery,
                    origin =
                        DefinitionOrigin(
                            fileName = originPath.fileName(),
                            path = originPath,
                        ),
                )
            }
        val source =
            if (location == null) {
                definitionNotFound(sourceQuery)
            } else {
                QueryResult.Source(
                    query = sourceQuery,
                    excerpt =
                        SourceExcerpt(
                            text = location.excerpt,
                            location =
                                SourceLocation(
                                    file = location.path,
                                    line = location.line,
                                ),
                        ),
                )
            }
        return EngineInspectionOutcome.Success(OriginAndSource(origin = origin, source = source))
    }

    private fun sourceFailure(
        query: Query<*>,
        parsed: EngineParsedOutput,
        resolution: EngineAssetResolution,
        execution: EngineExecution,
    ): QueryResult.Failure? {
        val failure = runner.failureFromParsed(query, parsed, resolution, execution.document)
        if (failure != null) {
            return failure
        }
        return when (parsed.meaning) {
            null -> runner.malformedFailure(query)
            UNDEFINED_MEANING -> undefinedFailure(query)
            else -> null
        }
    }

    /** Converts a meaning query result into a composite fact. */
    fun meaningFact(result: QueryResult): FactResult<String> =
        when (result) {
            is QueryResult.Meaning -> FactResult.Success(result.text)
            is QueryResult.Failure -> result.toFactResult()
            else -> malformedFact()
        }

    /** Converts an origin query result into a composite fact. */
    fun originFact(result: QueryResult): FactResult<DefinitionOrigin> =
        when (result) {
            is QueryResult.Origin -> FactResult.Success(result.origin)
            is QueryResult.Failure -> result.toFactResult()
            else -> malformedFact()
        }

    /** Converts a source query result into a composite fact. */
    fun sourceFact(result: QueryResult): FactResult<SourceExcerpt> =
        when (result) {
            is QueryResult.Source -> FactResult.Success(result.excerpt)
            is QueryResult.Failure -> result.toFactResult()
            else -> malformedFact()
        }

    private fun inspect(
        session: InspectionSession,
        query: Query.Inspect,
    ): QueryResult.Inspect {
        val controlSequence = query.controlSequence
        val meaningResult = meaning(session, Query.Meaning(controlSequence))
        val valueResult =
            valueWithMeaning(
                session = session,
                query = Query.Value(controlSequence),
                meaningResult = meaningResult,
            )
        val results = originAndSource(session, controlSequence)
        return QueryResult.Inspect(
            query = query,
            meaning = meaningFact(meaningResult),
            value = valueFact(valueResult),
            origin = originFact(results.origin),
            source = sourceFact(results.source),
        )
    }

    private fun valueFact(result: QueryResult): FactResult<String> =
        when (result) {
            is QueryResult.Value -> {
                FactResult.Success(result.text)
            }

            is QueryResult.Failure -> {
                if (
                    result.diagnostic.kind == InspectionFailureKind.NOT_FOUND &&
                    result.diagnostic.message == NO_VALUE_MESSAGE
                ) {
                    FactResult.NotApplicable(NO_VALUE_APPLICABILITY_MESSAGE)
                } else {
                    result.toFactResult()
                }
            }

            else -> {
                malformedFact()
            }
        }

    private fun valueFromMeaning(
        session: InspectionSession,
        query: Query.Value,
        resolution: EngineAssetResolution,
        meaning: String,
    ): QueryResult =
        when {
            meaning == UNDEFINED_MEANING -> {
                undefinedFailure(query)
            }

            !EngineValueClassifier.supports(meaning) -> {
                runner.failure(
                    query,
                    InspectionFailureKind.NOT_FOUND,
                    NO_VALUE_MESSAGE,
                    null,
                )
            }

            else -> {
                val outcome =
                    runner.inspect(
                        target =
                            EngineInspectionTarget(
                                session = session,
                                query = query,
                                resolution = resolution,
                            ),
                    ) { parsed, execution ->
                        val missingNumber =
                            parsed.missingAssets.isEmpty() &&
                                parsed.compileError?.contains("Missing number") == true
                        if (missingNumber) {
                            EngineInspectionOutcome.Failure(
                                runner.failure(
                                    query,
                                    InspectionFailureKind.NOT_FOUND,
                                    NO_VALUE_MESSAGE,
                                    parsed.exitCode,
                                ),
                            )
                        } else {
                            val failure =
                                runner.failureFromParsed(query, parsed, resolution, execution.document)
                            if (failure != null) {
                                EngineInspectionOutcome.Failure(failure)
                            } else {
                                val value = parsed.value
                                if (value == null) {
                                    EngineInspectionOutcome.Failure(runner.malformedFailure(query))
                                } else {
                                    EngineInspectionOutcome.Success(QueryResult.Value(query, value))
                                }
                            }
                        }
                    }
                outcome.queryResult()
            }
        }

    private fun prepare(
        session: InspectionSession,
        query: Query<*>,
    ): EngineQueryPreparation {
        val controlSequence = query.controlSequence
        return if (!EngineControlSequenceEncoder.supports(controlSequence.name)) {
            EngineQueryPreparation.Failed(unsupportedControlSequence(query))
        } else {
            prepareResolution(session, query)
        }
    }

    private fun prepareResolution(
        session: InspectionSession,
        query: Query<*>,
    ): EngineQueryPreparation {
        val resolution = runner.resolve(session, query)
        return if (resolution.isComplete) {
            EngineQueryPreparation.Ready(resolution)
        } else {
            EngineQueryPreparation.Failed(
                runner.missingAssetFailure(
                    query,
                    resolution,
                    resolution.missing.map { requirement -> requirement.displayName },
                ),
            )
        }
    }

    private fun locateDefinition(
        session: InspectionSession,
        query: Query<*>,
        resolution: EngineAssetResolution,
        locator: EngineSourceLocator,
        execution: EngineExecution,
    ): EngineDefinitionLocation? {
        val allFormatSources = resolvedFormatSources(session, resolution)
        val isPlain = session.target is TeXTarget.Plain
        val isContext = session.target is TeXTarget.Context
        val additionalSources = additionalSourcePaths(session, resolution, execution)
        val includeDocument = isContext || isPlain
        val location =
            locateWithSources(
                locator = locator,
                query = query,
                execution = execution,
                formatSources = allFormatSources,
                additionalSources = additionalSources,
                fallbackSources = emptyList(),
                includeDocument = includeDocument,
            )
        if (location != null || !isContext) {
            return location
        }
        val preloadedSources =
            runner.resolveContextFormatSourcePaths(
                execution.parsed?.formatLogPath,
                resolution.workingDirectory,
            )
        return if (preloadedSources.isEmpty()) {
            null
        } else {
            locateWithSources(
                locator = locator,
                query = query,
                execution = execution,
                formatSources = allFormatSources,
                additionalSources = additionalSources,
                fallbackSources = preloadedSources,
                includeDocument = true,
            )
        }
    }

    private fun resolvedFormatSources(
        session: InspectionSession,
        resolution: EngineAssetResolution,
    ): List<String> =
        session.target.formatSourceNames.mapNotNull { source ->
            resolution.resolvedPaths[EngineAssetRequirement.SourceFile(source)]
                ?: resolution.resolvedPaths[EngineAssetRequirement.OptionalSourceFile(source)]
        }

    private fun additionalSourcePaths(
        session: InspectionSession,
        resolution: EngineAssetResolution,
        execution: EngineExecution,
    ): List<String> =
        when (session.target) {
            is TeXTarget.Context -> contextSourcePaths(session, resolution, execution)
            is TeXTarget.Plain -> plainSourcePaths(session, resolution)
            is TeXTarget.LaTeX -> emptyList()
        }

    @Suppress("LongParameterList")
    private fun locateWithSources(
        locator: EngineSourceLocator,
        query: Query<*>,
        execution: EngineExecution,
        formatSources: List<String>,
        additionalSources: List<String>,
        fallbackSources: List<String>,
        includeDocument: Boolean,
    ): EngineDefinitionLocation? =
        locator.locate(
            controlSequenceName = query.controlSequence.name,
            originFile = execution.parsed?.originFile,
            recorderPath = execution.recorderPath,
            formatSourcePaths = formatSources,
            additionalSourcePaths = additionalSources,
            fallbackSourcePaths = fallbackSources,
            documentText = if (includeDocument) execution.document.text else null,
            documentPath = if (includeDocument) execution.documentPath else null,
            documentSourceRanges =
                if (includeDocument) execution.document.contextRanges else emptyList(),
        )

    private fun plainSourcePaths(
        session: InspectionSession,
        resolution: EngineAssetResolution,
    ): List<String> =
        session.dependencies.mapNotNull { dependency ->
            when (dependency) {
                is org.islandoftex.cartouche.InputDependency -> {
                    resolution.resolvedPaths[
                        EngineAssetRequirement.Input(dependency.name),
                    ]
                }

                else -> {
                    null
                }
            }
        }

    private fun contextSourcePaths(
        session: InspectionSession,
        resolution: EngineAssetResolution,
        execution: EngineExecution,
    ): List<String> {
        val selectedPaths =
            session.dependencies.mapNotNull { dependency ->
                when (dependency) {
                    is ModuleDependency -> {
                        resolution.resolvedPaths[EngineAssetRequirement.Module(dependency.name)]
                    }

                    is EnvironmentFileDependency -> {
                        resolution.resolvedPaths[
                            EngineAssetRequirement.EnvironmentFile(dependency.name),
                        ]
                    }

                    is ProductDependency -> {
                        resolution.resolvedPaths[
                            EngineAssetRequirement.Product(dependency.name),
                        ]
                    }

                    is ComponentDependency -> {
                        resolution.resolvedPaths[
                            EngineAssetRequirement.Component(dependency.name),
                        ]
                    }

                    else -> {
                        null
                    }
                }
            }
        val documentPath = fileSystem.absolutePath(execution.documentPath)
        val loadedPaths =
            runner
                .resolveContextSourcePaths(
                    execution.parsed?.loadedSourceFiles.orEmpty(),
                    resolution.workingDirectory,
                ).filterNot { path -> fileSystem.absolutePath(path) == documentPath }
        return selectedPaths + loadedPaths
    }

    private fun sourceLocator(resolution: EngineAssetResolution): EngineSourceLocator =
        EngineSourceLocator(fileSystem, resolution.workingDirectory, probeCache)

    private fun undefinedFailure(query: Query<*>): QueryResult.Failure =
        runner.failure(
            query,
            InspectionFailureKind.NOT_FOUND,
            "The control sequence '${query.controlSequence}' is undefined.",
            null,
        )

    private fun definitionNotFound(query: Query<*>): QueryResult.Failure =
        runner.failure(
            query,
            InspectionFailureKind.NOT_FOUND,
            "The definition of '${query.controlSequence}' could not be found in the " +
                "loaded source files.",
            null,
        )

    private fun unsupportedControlSequence(query: Query<*>): QueryResult.Failure =
        runner.failure(
            query,
            InspectionFailureKind.NOT_FOUND,
            "The control sequence '${query.controlSequence}' does not name a single " +
                "portable TeX control sequence.",
            null,
        )

    private fun malformedFact(): FactResult<Nothing> =
        FactResult.Failure(
            org.islandoftex.cartouche.InspectionDiagnostic(
                kind = InspectionFailureKind.MALFORMED_OUTPUT,
                message = "The TeX engine's answer did not have the shape Cartouche understands.",
                exitCode = null,
            ),
        )

    private fun <T> QueryResult.Failure.toFactResult(): FactResult<T> =
        if (diagnostic.kind == InspectionFailureKind.UNSUPPORTED) {
            FactResult.Unsupported(diagnostic.message)
        } else {
            FactResult.Failure(diagnostic)
        }

    private fun <T : QueryResult> EngineInspectionOutcome<T>.queryResult(): QueryResult =
        when (this) {
            is EngineInspectionOutcome.Success -> value
            is EngineInspectionOutcome.Failure -> failure
        }

    private companion object {
        const val UNDEFINED_MEANING = "undefined"
        const val NO_VALUE_MESSAGE = "Given command sequence does not contain a value."
        const val NO_VALUE_APPLICABILITY_MESSAGE = "control sequence does not define a value."
    }
}

private data class OriginAndSource(
    val origin: QueryResult,
    val source: QueryResult,
)

private sealed interface EngineQueryPreparation {
    data class Ready(
        val resolution: EngineAssetResolution,
    ) : EngineQueryPreparation

    data class Failed(
        val failure: QueryResult.Failure,
    ) : EngineQueryPreparation
}

private fun QueryResult.Failure.withQuery(query: Query<*>): QueryResult.Failure = QueryResult.Failure(query, diagnostic)

private fun String.fileName(): String = substringAfterLast('/').substringAfterLast('\\')
