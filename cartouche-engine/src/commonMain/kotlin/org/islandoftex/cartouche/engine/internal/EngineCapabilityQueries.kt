// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine.internal

import org.islandoftex.cartouche.ComponentDependency
import org.islandoftex.cartouche.ComponentKind
import org.islandoftex.cartouche.ControlSequence
import org.islandoftex.cartouche.DefinitionCatalogDetail
import org.islandoftex.cartouche.DefinitionCatalogScope
import org.islandoftex.cartouche.DefinitionOrigin
import org.islandoftex.cartouche.DefinitionVisibility
import org.islandoftex.cartouche.EnvironmentFileDependency
import org.islandoftex.cartouche.FactResult
import org.islandoftex.cartouche.InputDependency
import org.islandoftex.cartouche.InspectionFailureKind
import org.islandoftex.cartouche.InspectionSession
import org.islandoftex.cartouche.ModuleDependency
import org.islandoftex.cartouche.PGFKeyMode
import org.islandoftex.cartouche.PackageDependency
import org.islandoftex.cartouche.ProductDependency
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.QueryKind
import org.islandoftex.cartouche.QueryResult
import org.islandoftex.cartouche.SourceExcerpt
import org.islandoftex.cartouche.SourceLocation
import org.islandoftex.cartouche.TeXTarget
import org.islandoftex.cartouche.engine.EngineProbeCache

/** Executes environment, PGF-key, catalog, and component-metadata queries. */
internal class EngineCapabilityQueries(
    private val runner: EngineInspectionRunner,
    private val controlSequences: EngineControlSequenceQueries,
    private val fileSystem: EngineFileSystem,
    private val probeCache: EngineProbeCache? = null,
) {
    /** Returns resolved stamp paths for a previously executed capability query. */
    fun resolvedStampPaths(
        session: InspectionSession,
        query: Query<*>,
    ): List<String> =
        when (query) {
            is Query.PGFKey -> pgfStampPaths(session, query)

            is Query.EnvironmentEndpoints -> runner.cachedResolvedStampPaths(session, CONTROL_SEQUENCE_QUERY_KINDS)

            is Query.DefinitionCatalog,
            is Query.ComponentMetadata,
            -> runner.cachedResolvedStampPaths(session, query)

            else -> emptyList()
        }

    private fun pgfStampPaths(
        session: InspectionSession,
        query: Query.PGFKey,
    ): List<String> {
        val suffix =
            when (query.mode) {
                PGFKeyMode.COMMON -> "${query.path}/.@cmd"
                PGFKeyMode.EXACT -> query.path
            }
        portableControlSequence("pgfk@$suffix") ?: return emptyList()
        val (pgfSession, _) = pgfSession(session)
        return runner.cachedResolvedStampPaths(pgfSession, CONTROL_SEQUENCE_QUERY_KINDS)
    }

    /** Executes one capability query. */
    fun execute(
        session: InspectionSession,
        query: Query<*>,
    ): QueryResult =
        when (query) {
            is Query.EnvironmentEndpoints -> environmentEndpoints(session, query)
            is Query.PGFKey -> pgfKey(session, query)
            is Query.DefinitionCatalog -> definitionCatalog(session, query)
            is Query.ComponentMetadata -> componentMetadata(session, query)
            else -> error("This query is not a capability query.")
        }

    private fun environmentEndpoints(
        session: InspectionSession,
        query: Query.EnvironmentEndpoints,
    ): QueryResult.EnvironmentEndpoints {
        val (beginName, endName) =
            if (session.target is TeXTarget.Context) {
                "start${query.environmentName}" to "stop${query.environmentName}"
            } else {
                query.environmentName to "end${query.environmentName}"
            }
        return QueryResult.EnvironmentEndpoints(
            query = query,
            begin = environmentEndpoint(session, ControlSequence(beginName)),
            end = environmentEndpoint(session, ControlSequence(endName)),
        )
    }

    private fun environmentEndpoint(
        session: InspectionSession,
        controlSequence: ControlSequence,
    ): QueryResult.EnvironmentEndpoint =
        QueryResult.EnvironmentEndpoint(
            controlSequence = controlSequence,
            meaning =
                controlSequences.meaningFact(
                    controlSequences.meaning(session, Query.Meaning(controlSequence)),
                ),
            origin =
                controlSequences.originFact(
                    controlSequences.origin(session, Query.Origin(controlSequence)),
                ),
            source =
                controlSequences.sourceFact(
                    controlSequences.source(session, Query.Source(controlSequence)),
                ),
        )

    private fun pgfKey(
        session: InspectionSession,
        query: Query.PGFKey,
    ): QueryResult {
        val suffix =
            when (query.mode) {
                PGFKeyMode.COMMON -> "${query.path}/.@cmd"
                PGFKeyMode.EXACT -> query.path
            }
        val handler =
            portableControlSequence("pgfk@$suffix")
                ?: return runner.failure(
                    query,
                    InspectionFailureKind.NOT_FOUND,
                    "The PGF key path does not name a portable TeX control sequence.",
                    null,
                )
        val (pgfSession, options) = pgfSession(session)
        return QueryResult.PGFKey(
            query = query,
            handler = handler,
            meaning =
                controlSequences.meaningFact(
                    controlSequences.meaning(
                        pgfSession,
                        Query.Meaning(handler),
                        options,
                    ),
                ),
            origin =
                controlSequences.originFact(
                    controlSequences.origin(
                        pgfSession,
                        Query.Origin(handler),
                        options,
                    ),
                ),
            source =
                controlSequences.sourceFact(
                    controlSequences.source(
                        pgfSession,
                        Query.Source(handler),
                        options,
                    ),
                ),
        )
    }

    private fun pgfSession(session: InspectionSession): Pair<InspectionSession, EngineDocumentOptions> {
        val existing =
            session.dependencies
                .filterIsInstance<PackageDependency>()
                .firstOrNull { dependency -> dependency.name == PGF_KEYS_PACKAGE }
        val dependencies =
            if (existing == null) {
                session.dependencies + PackageDependency(PGF_KEYS_PACKAGE)
            } else {
                session.dependencies
            }
        val updated = session.copy(dependencies = dependencies)
        val options =
            if (existing == null) {
                EngineDocumentOptions(
                    preamblePackages =
                        listOf(
                            EngineDocumentPackage(
                                name = PGF_KEYS_PACKAGE,
                            ),
                        ),
                )
            } else {
                EngineDocumentOptions()
            }
        return updated to options
    }

    private fun definitionCatalog(
        session: InspectionSession,
        query: Query.DefinitionCatalog,
    ): QueryResult =
        when (val preparation = prepareCatalog(session, query)) {
            is EngineCatalogPreparation.Failed -> {
                preparation.failure
            }

            is EngineCatalogPreparation.Ready -> {
                when (val inventory = catalogInventory(session, query, preparation.resolution)) {
                    is EngineInspectionOutcome.Failure -> {
                        inventory.failure
                    }

                    is EngineInspectionOutcome.Success -> {
                        catalogResult(
                            session = session,
                            query = query,
                            resolution = preparation.resolution,
                            inventory = inventory.value,
                        )
                    }
                }
            }
        }

    private fun prepareCatalog(
        session: InspectionSession,
        query: Query.DefinitionCatalog,
    ): EngineCatalogPreparation {
        val resolution = runner.resolve(session, query)
        return if (resolution.isComplete) {
            EngineCatalogPreparation.Ready(resolution)
        } else {
            EngineCatalogPreparation.Failed(
                runner.missingAssetFailure(
                    query,
                    resolution,
                    resolution.missing.map { requirement -> requirement.displayName },
                ),
            )
        }
    }

    private fun catalogInventory(
        session: InspectionSession,
        query: Query.DefinitionCatalog,
        resolution: EngineAssetResolution,
    ): EngineInspectionOutcome<CatalogInventory> =
        runner.inspect(
            target =
                EngineInspectionTarget(
                    session = session,
                    query = query,
                    resolution = resolution,
                ),
        ) { parsed, execution ->
            val failure =
                runner.failureFromParsed(query, parsed, resolution, execution.document)
            if (failure != null) {
                EngineInspectionOutcome.Failure(failure)
            } else {
                val recorderInputs =
                    EngineSourceLocator(
                        fileSystem,
                        resolution.workingDirectory,
                        probeCache,
                    ).recorderInputPaths(execution.recorderPath)
                val contextLoadedSources =
                    if (session.target is TeXTarget.Context) {
                        val documentPath = fileSystem.absolutePath(execution.documentPath)
                        runner
                            .resolveContextSourcePaths(
                                parsed.loadedSourceFiles,
                                resolution.workingDirectory,
                            ).filterNot { path -> fileSystem.absolutePath(path) == documentPath }
                    } else {
                        emptyList()
                    }
                EngineInspectionOutcome.Success(
                    CatalogInventory(
                        recorderInputs = recorderInputs + contextLoadedSources,
                        documentPath = execution.documentPath,
                        contextDefinitions =
                            if (query.scope == DefinitionCatalogScope.SESSION) {
                                EngineDefinitionScanner(fileSystem, probeCache).scanText(
                                    text = execution.document.text,
                                    path = execution.documentPath,
                                    ranges = execution.document.contextRanges,
                                )
                            } else {
                                emptyList()
                            },
                    ),
                )
            }
        }

    private fun catalogResult(
        session: InspectionSession,
        query: Query.DefinitionCatalog,
        resolution: EngineAssetResolution,
        inventory: CatalogInventory,
    ): QueryResult {
        val paths =
            catalogPaths(
                session,
                query,
                resolution,
                inventory.recorderInputs,
                inventory.documentPath,
            )
        val scanner = EngineDefinitionScanner(fileSystem, probeCache)
        val definitions =
            (
                paths.flatMap { path -> scanner.scan(path) } +
                    inventory.contextDefinitions
            ).let { discovered -> filterCatalogDefinitions(discovered, query) }
        val names = definitions.map { definition -> definition.name }.distinct()
        val meaningsOutcome =
            if (query.detail == DefinitionCatalogDetail.NAMES) {
                EngineInspectionOutcome.Success(emptyMap())
            } else {
                catalogMeanings(session, query, resolution, names)
            }
        return when (meaningsOutcome) {
            is EngineInspectionOutcome.Failure -> {
                meaningsOutcome.failure
            }

            is EngineInspectionOutcome.Success -> {
                QueryResult.DefinitionCatalog(
                    query = query,
                    files = catalogFiles(definitions, meaningsOutcome.value, query.detail),
                )
            }
        }
    }

    private fun catalogPaths(
        session: InspectionSession,
        query: Query.DefinitionCatalog,
        resolution: EngineAssetResolution,
        recorderInputs: List<String>,
        documentPath: String,
    ): List<String> {
        val paths = linkedSetOf<String>()
        when (query.scope) {
            DefinitionCatalogScope.SELECTED_COMPONENTS -> {
                selectedComponentPaths(session, resolution, paths)
            }

            DefinitionCatalogScope.SESSION -> {
                session.target.formatSourceNames.forEach { source ->
                    resolution.resolvedPaths[EngineAssetRequirement.OptionalSourceFile(source)]?.let {
                        paths += it
                    }
                    resolution.resolvedPaths[EngineAssetRequirement.SourceFile(source)]?.let {
                        paths += it
                    }
                }
                selectedComponentPaths(session, resolution, paths)
                paths += recorderInputs
            }
        }
        return paths.filter { path -> path != documentPath }
    }

    private fun selectedComponentPaths(
        session: InspectionSession,
        resolution: EngineAssetResolution,
        paths: MutableSet<String>,
    ) {
        if (session.target is TeXTarget.LaTeX) {
            val className = session.documentClass?.name ?: "article"
            resolution.resolvedPaths[EngineAssetRequirement.DocumentClass(className)]?.let {
                paths += it
            }
        }
        session.dependencies.forEach { dependency ->
            dependencyRequirement(dependency)?.let { requirement ->
                resolution.resolvedPaths[requirement]?.let { path -> paths += path }
            }
        }
    }

    private fun dependencyRequirement(dependency: org.islandoftex.cartouche.TeXDependency<*>): EngineAssetRequirement? =
        when (dependency) {
            is PackageDependency -> {
                EngineAssetRequirement.Package(dependency.name)
            }

            is InputDependency -> {
                EngineAssetRequirement.Input(dependency.name)
            }

            is ModuleDependency -> {
                EngineAssetRequirement.Module(dependency.name)
            }

            is EnvironmentFileDependency -> {
                EngineAssetRequirement.EnvironmentFile(dependency.name)
            }

            is ProductDependency -> {
                EngineAssetRequirement.Product(dependency.name)
            }

            is ComponentDependency -> {
                EngineAssetRequirement.Component(dependency.name)
            }
        }

    private fun filterCatalogDefinitions(
        definitions: List<EngineDiscoveredDefinition>,
        query: Query.DefinitionCatalog,
    ): List<EngineDiscoveredDefinition> {
        val ignoredNames = query.ignoredCommands.map { command -> command.name }.toSet()
        val patterns = query.ignoredPatterns.map { pattern -> Regex(pattern) }
        return definitions.filter { definition ->
            val validName = portableControlSequence(definition.name) != null
            val visible =
                query.visibility == DefinitionVisibility.COMPLETE ||
                    '@' !in definition.name
            val notIgnored =
                definition.name !in ignoredNames &&
                    patterns.none { pattern -> pattern.containsMatchIn(definition.name) }
            validName && visible && notIgnored
        }
    }

    private fun catalogMeanings(
        session: InspectionSession,
        query: Query.DefinitionCatalog,
        resolution: EngineAssetResolution,
        names: List<String>,
    ): EngineInspectionOutcome<Map<String, String>> {
        if (names.isEmpty()) {
            return EngineInspectionOutcome.Success(emptyMap())
        }
        return runner.inspect(
            target =
                EngineInspectionTarget(
                    session = session,
                    query = query,
                    resolution = resolution,
                ),
            features = EngineInspectionFeatures(catalogNames = names),
        ) { parsed, execution ->
            val failure = runner.failureFromParsed(query, parsed, resolution, execution.document)
            if (failure != null) {
                EngineInspectionOutcome.Failure(failure)
            } else if (parsed.catalogMeanings.keys != names.toSet()) {
                EngineInspectionOutcome.Failure(runner.malformedFailure(query))
            } else {
                EngineInspectionOutcome.Success(parsed.catalogMeanings)
            }
        }
    }

    private fun catalogFiles(
        definitions: List<EngineDiscoveredDefinition>,
        meanings: Map<String, String>,
        detail: DefinitionCatalogDetail,
    ): List<QueryResult.DefinitionFile> =
        definitions
            .groupBy { definition -> definition.path }
            .entries
            .sortedBy { (path, _) -> path.normalizedCatalogPath() }
            .map { (path, entries) ->
                QueryResult.DefinitionFile(
                    origin = DefinitionOrigin(fileName = path.fileName(), path = path),
                    definitions =
                        entries
                            .sortedBy { definition -> definition.name }
                            .map { definition ->
                                QueryResult.DefinitionEntry(
                                    controlSequence = ControlSequence(definition.name),
                                    meaning =
                                        if (detail == DefinitionCatalogDetail.NAMES) {
                                            null
                                        } else {
                                            meanings[definition.name]
                                        },
                                    source =
                                        if (detail == DefinitionCatalogDetail.FULL &&
                                            definition.excerpt.isNotBlank()
                                        ) {
                                            SourceExcerpt(
                                                text = definition.excerpt,
                                                location = SourceLocation(path, definition.line),
                                            )
                                        } else {
                                            null
                                        },
                                )
                            },
                )
            }

    private fun componentMetadata(
        session: InspectionSession,
        query: Query.ComponentMetadata,
    ): QueryResult {
        val resolution = runner.resolve(session, query)
        val requirement = EngineAssetRequirement.ComponentFile(query.name, query.componentKind)
        val toolMissing = resolution.missing.any { missing -> missing is EngineAssetRequirement.Tool }
        val preparationFailure =
            when {
                toolMissing -> {
                    runner.missingAssetFailure(
                        query,
                        resolution,
                        resolution.missing
                            .filterNot { missing -> missing is EngineAssetRequirement.ComponentFile }
                            .map { missing -> missing.displayName },
                    )
                }

                requirement in resolution.missing -> {
                    componentNotFound(query)
                }

                !resolution.isComplete -> {
                    runner.missingAssetFailure(
                        query,
                        resolution,
                        resolution.missing.map { missing -> missing.displayName },
                    )
                }

                else -> {
                    null
                }
            }
        val path = resolution.resolvedPaths[requirement]
        return preparationFailure ?: componentMetadataResult(query, path)
    }

    private fun componentMetadataResult(
        query: Query.ComponentMetadata,
        path: String?,
    ): QueryResult {
        if (path == null) {
            return componentNotFound(query)
        }
        val label = query.componentKind.familyLabel()
        val text = fileSystem.readText(path)
        return when {
            text == null -> {
                runner.failure(
                    query,
                    InspectionFailureKind.MALFORMED_OUTPUT,
                    "The $label component file could not be read.",
                    null,
                )
            }

            else -> {
                val metadata =
                    EngineComponentMetadataParser.parse(text, query.name, query.componentKind)
                if (metadata == null) {
                    runner.failure(
                        query,
                        InspectionFailureKind.MALFORMED_OUTPUT,
                        "The $label component did not provide a valid metadata declaration.",
                        null,
                    )
                } else {
                    QueryResult.ComponentMetadata(
                        query = query,
                        version = metadata.version,
                        date = metadata.date,
                        description = metadata.description,
                        file = DefinitionOrigin(fileName = path.fileName(), path = path),
                    )
                }
            }
        }
    }

    private fun componentNotFound(query: Query.ComponentMetadata): QueryResult.Failure =
        runner.failure(
            query,
            InspectionFailureKind.NOT_FOUND,
            "The ${query.componentKind.familyLabel()} ${query.componentKind.name.lowercase()} " +
                "'${query.name}' was not found.",
            null,
        )
}

private sealed interface EngineCatalogPreparation {
    data class Ready(
        val resolution: EngineAssetResolution,
    ) : EngineCatalogPreparation

    data class Failed(
        val failure: QueryResult.Failure,
    ) : EngineCatalogPreparation
}

private data class CatalogInventory(
    val recorderInputs: List<String>,
    val documentPath: String,
    val contextDefinitions: List<EngineDiscoveredDefinition>,
)

private const val PGF_KEYS_PACKAGE = "pgfkeys"

private val CONTROL_SEQUENCE_QUERY_KINDS: List<QueryKind> =
    listOf(
        QueryKind.MEANING,
        QueryKind.ORIGIN,
        QueryKind.SOURCE,
    )

private fun ComponentKind.familyLabel(): String =
    when (this) {
        ComponentKind.PACKAGE,
        ComponentKind.CLASS,
        -> "LaTeX"

        ComponentKind.PRODUCT,
        ComponentKind.COMPONENT,
        -> "ConTeXt"
    }

private fun String.fileName(): String = substringAfterLast('/').substringAfterLast('\\')

private fun String.normalizedCatalogPath(): String = replace('\\', '/')

private fun portableControlSequence(name: String): ControlSequence? =
    try {
        ControlSequence(name)
    } catch (_: IllegalArgumentException) {
        null
    }
