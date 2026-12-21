// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine.internal

import org.islandoftex.cartouche.ComponentDependency
import org.islandoftex.cartouche.ComponentKind
import org.islandoftex.cartouche.EnvironmentFileDependency
import org.islandoftex.cartouche.InputDependency
import org.islandoftex.cartouche.InspectionEvent
import org.islandoftex.cartouche.InspectionEventSink
import org.islandoftex.cartouche.InspectionSession
import org.islandoftex.cartouche.ModuleDependency
import org.islandoftex.cartouche.PackageDependency
import org.islandoftex.cartouche.ProcessCommand
import org.islandoftex.cartouche.ProcessResult
import org.islandoftex.cartouche.ProcessRunner
import org.islandoftex.cartouche.ProductDependency
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.QueryKind
import org.islandoftex.cartouche.TeXEngine
import org.islandoftex.cartouche.TeXTarget
import org.islandoftex.cartouche.engine.EngineProbeCache
import org.islandoftex.cartouche.engine.TeXEngineConfiguration

/** Inventories every host and TeX asset needed by one inspection. */
@Suppress("LargeClass")
internal class EngineAssetResolver(
    private val runner: ProcessRunner,
    private val configuration: TeXEngineConfiguration,
    private val fileSystem: EngineFileSystem,
    private val eventSink: InspectionEventSink = NoOpEngineEventSink,
    probeCache: EngineProbeCache? = null,
) {
    private val probeLookup = EngineProbeLookup(probeCache, fileSystem)
    private val executableVersions = EngineMemo<ExecutableVersionKey, ResolvedExecutableVersion>()
    private val contextSources =
        EngineContextSourceResolver(
            runner = runner,
            configuration = configuration,
            fileSystem = fileSystem,
            probeCache = probeCache,
        ) { workingDirectory ->
            executableVersions
                .get(
                    ExecutableVersionKey(
                        name = configuration.kpseWhich,
                        workingDirectory = workingDirectory,
                        probeDirectory = probeDirectoryFor(workingDirectory),
                    ),
                )?.path
        }
    private val resolutions = EngineMemo<ResolutionKey, EngineAssetResolution>()
    private val kpseLookups = EngineMemo<KpseLookupKey, ResolvedKpsePath>()

    /** Resolves every asset needed by one session and query. */
    fun resolve(
        session: InspectionSession,
        query: Query<*>,
    ): EngineAssetResolution =
        resolutions.getOrCompute(resolutionKey(session, query)) {
            resolveUncached(session, query)
        }

    /** Returns resolved stamp paths for an already-computed resolution. */
    fun cachedResolvedStampPaths(
        session: InspectionSession,
        query: Query<*>,
    ): List<String> = resolutions.get(resolutionKey(session, query))?.cacheStampPaths().orEmpty()

    /** Returns resolved stamp paths for cached resolution kinds of one session. */
    fun cachedResolvedStampPaths(
        session: InspectionSession,
        kinds: List<QueryKind>,
    ): List<String> =
        kinds
            .flatMap { kind ->
                resolutions
                    .get(ResolutionKey(session, kind, null, null))
                    ?.cacheStampPaths()
                    .orEmpty()
            }.distinct()

    private fun resolveUncached(
        session: InspectionSession,
        query: Query<*>,
    ): EngineAssetResolution {
        val workingDirectory = effectiveWorkingDirectory()
        val documentDirectory = effectiveDocumentDirectory(session, workingDirectory)
        val texRequirements = requirementsFor(session, query)
        val requirements =
            baseRequirements(
                session = session,
                query = query,
                workingDirectory = workingDirectory,
                documentDirectory = documentDirectory,
            ) + texRequirements
        val hostAssets =
            resolveHostAssets(
                session = session,
                query = query,
                workingDirectory = workingDirectory,
                documentDirectory = documentDirectory,
            )
        val texAssets = resolveTexAssets(texRequirements, workingDirectory, hostAssets)
        val missing =
            (hostAssets.missing + texAssets.missing)
                .distinct()
                .sortedBy { requirement -> requirements.indexOf(requirement) }
        return EngineAssetResolution(
            requirements = requirements,
            missing = missing,
            resolvedPaths = hostAssets.resolvedPaths + texAssets.resolvedPaths,
            engineVersion = hostAssets.engineVersion,
            toolVersion = hostAssets.toolVersion,
            workingDirectory = workingDirectory,
            documentDirectory = documentDirectory,
            engine = session.target.engine,
        )
    }

    private fun resolveHostAssets(
        session: InspectionSession,
        query: Query<*>,
        workingDirectory: String,
        documentDirectory: String,
    ): EngineHostAssets {
        val missing = mutableListOf<EngineAssetRequirement>()
        val resolvedPaths = mutableMapOf<EngineAssetRequirement, String>()
        val directoryAssets =
            resolveDirectoryAssets(
                query = query,
                workingDirectory = workingDirectory,
                documentDirectory = documentDirectory,
            )
        missing += directoryAssets.missing
        resolvedPaths += directoryAssets.resolvedPaths
        val probeDirectory =
            if (directoryAssets.workingDirectoryAvailable) {
                workingDirectory
            } else {
                fileSystem.currentDirectory()
            }
        val toolRequirement = EngineAssetRequirement.Tool(configuration.kpseWhich)
        val tool = resolveExecutableVersion(configuration.kpseWhich, workingDirectory, probeDirectory)
        val toolPath = tool.path
        val toolVersion = tool.version
        if (toolPath == null || toolVersion == null) {
            missing += toolRequirement
        } else {
            resolvedPaths[toolRequirement] = toolPath
        }
        emitAsset(
            InspectionEvent.Asset.Kind.KPATHSEA,
            resolved = toolPath != null && toolVersion != null,
        )
        val engineAssets = resolveEngineAssets(session, query, workingDirectory, probeDirectory)
        missing += engineAssets.missing
        resolvedPaths += engineAssets.resolvedPaths
        return EngineHostAssets(
            missing = missing,
            resolvedPaths = resolvedPaths,
            engineVersion = engineAssets.engineVersion,
            toolVersion = toolVersion,
            toolPath = toolPath,
            toolAvailable = toolPath != null && toolVersion != null,
        )
    }

    private fun resolveDirectoryAssets(
        query: Query<*>,
        workingDirectory: String,
        documentDirectory: String,
    ): EngineDirectoryAssets {
        val missing = mutableListOf<EngineAssetRequirement>()
        val resolvedPaths = mutableMapOf<EngineAssetRequirement, String>()
        val workingRequirement = EngineAssetRequirement.WorkingDirectory(workingDirectory)
        val workingAvailable = fileSystem.isWritableDirectory(workingDirectory)
        if (workingAvailable) {
            resolvedPaths[workingRequirement] = workingDirectory
        } else {
            missing += workingRequirement
        }
        emitAsset(
            InspectionEvent.Asset.Kind.WORKING_DIRECTORY,
            resolved = workingAvailable,
        )
        if (
            query.kind != QueryKind.COMPONENT_METADATA &&
            documentDirectory != workingDirectory
        ) {
            val documentRequirement = EngineAssetRequirement.InspectionDirectory(documentDirectory)
            val documentAvailable = fileSystem.isWritableDirectory(documentDirectory)
            if (documentAvailable) {
                resolvedPaths[documentRequirement] = documentDirectory
            } else {
                missing += documentRequirement
            }
            emitAsset(
                InspectionEvent.Asset.Kind.TEMPORARY_DIRECTORY,
                resolved = documentAvailable,
            )
        }
        return EngineDirectoryAssets(
            missing = missing,
            resolvedPaths = resolvedPaths,
            workingDirectoryAvailable = workingAvailable,
        )
    }

    private fun resolveEngineAssets(
        session: InspectionSession,
        query: Query<*>,
        workingDirectory: String,
        probeDirectory: String,
    ): EngineEngineAssets {
        if (query.kind == QueryKind.COMPONENT_METADATA) {
            return EngineEngineAssets(emptyList(), emptyMap(), null)
        }
        val requirement =
            EngineAssetRequirement.Engine(configuration.executables[session.target.engine])
        val executable =
            resolveExecutableVersion(requirement.executable, workingDirectory, probeDirectory)
        val path = executable.path
        val version = executable.version
        emitAsset(
            InspectionEvent.Asset.Kind.ENGINE,
            resolved = path != null && version != null,
        )
        return if (path == null || version == null) {
            EngineEngineAssets(listOf(requirement), emptyMap(), null)
        } else {
            EngineEngineAssets(emptyList(), mapOf(requirement to path), version)
        }
    }

    private fun resolveTexAssets(
        requirements: List<EngineAssetRequirement>,
        workingDirectory: String,
        hostAssets: EngineHostAssets,
    ): EngineTexAssets {
        val missing = mutableListOf<EngineAssetRequirement>()
        val resolvedPaths = mutableMapOf<EngineAssetRequirement, String>()
        val probeDirectory = probeDirectoryFor(workingDirectory)
        val batchFileNames = requirements.mapNotNull(::batchFileName).distinct()
        val batchedPaths =
            if (
                hostAssets.toolPath != null &&
                hostAssets.toolAvailable &&
                batchFileNames.isNotEmpty()
            ) {
                resolveFileBatch(batchFileNames, hostAssets.toolPath, probeDirectory)
            } else {
                emptyMap()
            }
        requirements.forEach { requirement ->
            val fileName = batchFileName(requirement)
            val path =
                if (
                    fileName != null &&
                    hostAssets.toolPath != null &&
                    hostAssets.toolAvailable
                ) {
                    batchedPaths[fileName]
                } else {
                    resolveRequirement(
                        requirement,
                        probeDirectory,
                        hostAssets.toolPath,
                        hostAssets.toolAvailable,
                    )
                }
            when {
                path == null && requirement !is EngineAssetRequirement.OptionalSourceFile -> {
                    missing += requirement
                    emitAsset(requirement.eventKind(), resolved = false)
                }

                path != null -> {
                    resolvedPaths[requirement] = path
                    emitAsset(requirement.eventKind(), resolved = true)
                }

                else -> {}
            }
        }
        return EngineTexAssets(missing, resolvedPaths)
    }

    /** Probes one engine's version without requiring a complete session. */
    fun engineVersion(engine: TeXEngine): String? {
        val executable = configuration.executables[engine]
        val workingDirectory = effectiveWorkingDirectory()
        val probeDirectory = probeDirectoryFor(workingDirectory)
        return resolveExecutableVersion(executable, workingDirectory, probeDirectory).version
    }

    /** Reports whether the asset-inventory tool can be reached. */
    fun isToolAvailable(): Boolean {
        val workingDirectory = effectiveWorkingDirectory()
        val probeDirectory = probeDirectoryFor(workingDirectory)
        return resolveExecutableVersion(configuration.kpseWhich, workingDirectory, probeDirectory).version != null
    }

    private fun effectiveWorkingDirectory(): String {
        val requested = configuration.workingDirectory ?: return fileSystem.currentDirectory()
        return fileSystem.absolutePath(requested)
    }

    private fun probeDirectoryFor(workingDirectory: String): String =
        if (fileSystem.isWritableDirectory(workingDirectory)) {
            workingDirectory
        } else {
            fileSystem.currentDirectory()
        }

    private fun effectiveDocumentDirectory(
        session: InspectionSession,
        workingDirectory: String,
    ): String =
        session.temporaryDirectory
            ?.let { directory -> fileSystem.absolutePath(directory) }
            ?: workingDirectory

    private fun baseRequirements(
        session: InspectionSession,
        query: Query<*>,
        workingDirectory: String,
        documentDirectory: String,
    ): List<EngineAssetRequirement> {
        val requirements = mutableListOf<EngineAssetRequirement>()
        if (query.kind != QueryKind.COMPONENT_METADATA) {
            requirements +=
                EngineAssetRequirement.Engine(configuration.executables[session.target.engine])
        }
        requirements += EngineAssetRequirement.Tool(configuration.kpseWhich)
        requirements += EngineAssetRequirement.WorkingDirectory(workingDirectory)
        if (
            query.kind != QueryKind.COMPONENT_METADATA &&
            documentDirectory != workingDirectory
        ) {
            requirements += EngineAssetRequirement.InspectionDirectory(documentDirectory)
        }
        return requirements
    }

    private fun requirementsFor(
        session: InspectionSession,
        query: Query<*>,
    ): List<EngineAssetRequirement> {
        if (query is Query.ComponentMetadata) {
            return listOf(
                EngineAssetRequirement.ComponentFile(query.name, query.componentKind),
            )
        }
        val requirements = mutableListOf<EngineAssetRequirement>()
        if (session.target !is TeXTarget.Context) {
            requirements +=
                EngineAssetRequirement.Format(
                    name = session.target.formatName,
                    searchEngine = session.target.formatSearchEngine,
                )
        }
        if (session.target is TeXTarget.LaTeX) {
            val documentClass = session.documentClass?.name ?: "article"
            requirements += EngineAssetRequirement.DocumentClass(documentClass)
        }
        requirements += dependencyRequirements(session)
        if (query.kind == QueryKind.ORIGIN || query.kind == QueryKind.SOURCE) {
            sourceRequirements(session, requirements)
        }
        if (query.kind == QueryKind.DEFINITION_CATALOG) {
            session.target.formatSourceNames.forEach { source ->
                requirements += EngineAssetRequirement.OptionalSourceFile(source)
            }
        }
        return requirements
    }

    private fun dependencyRequirements(session: InspectionSession): List<EngineAssetRequirement> =
        session.dependencies.map { dependency ->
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
        }

    private fun sourceRequirements(
        session: InspectionSession,
        requirements: MutableList<EngineAssetRequirement>,
    ) {
        when (session.target) {
            is TeXTarget.LaTeX -> {
                requirements += EngineAssetRequirement.SourcePackage("filehook")
                requirements += EngineAssetRequirement.SourcePackage("currfile")
                requirements += EngineAssetRequirement.SourceFile("latex.ltx")
            }

            is TeXTarget.Plain -> {
                requirements += EngineAssetRequirement.SourceFile("plain.tex")
                session.target.formatSourceNames.drop(1).forEach { source ->
                    requirements += EngineAssetRequirement.OptionalSourceFile(source)
                }
            }

            is TeXTarget.Context -> {}
        }
    }

    private fun resolveRequirement(
        requirement: EngineAssetRequirement,
        workingDirectory: String,
        toolPath: String?,
        toolAvailable: Boolean,
    ): String? {
        if (!toolAvailable || toolPath == null) {
            return null
        }
        val path = resolveRequirementPath(requirement, workingDirectory, toolPath)
        return path?.takeIf { fileSystem.isReadableFile(it) }
    }

    private fun resolveRequirementPath(
        requirement: EngineAssetRequirement,
        workingDirectory: String,
        toolPath: String,
    ): String? =
        when (requirement) {
            is EngineAssetRequirement.Format -> {
                resolveFormat(requirement, toolPath, workingDirectory)
            }

            is EngineAssetRequirement.Module -> {
                resolveContextModule(requirement.name, toolPath, workingDirectory)
            }

            is EngineAssetRequirement.EnvironmentFile -> {
                resolveContextEnvironment(requirement.name, toolPath, workingDirectory)
            }

            is EngineAssetRequirement.Product -> {
                resolveContextEnvironment(requirement.name, toolPath, workingDirectory)
            }

            is EngineAssetRequirement.Component -> {
                resolveContextEnvironment(requirement.name, toolPath, workingDirectory)
            }

            is EngineAssetRequirement.Engine,
            is EngineAssetRequirement.Tool,
            is EngineAssetRequirement.WorkingDirectory,
            is EngineAssetRequirement.InspectionDirectory,
            -> {
                null
            }

            else -> {
                resolveFileRequirement(requirement, toolPath, workingDirectory)
            }
        }

    private fun batchFileName(requirement: EngineAssetRequirement): String? =
        when (requirement) {
            is EngineAssetRequirement.DocumentClass -> {
                requirement.name + ".cls"
            }

            is EngineAssetRequirement.Package -> {
                requirement.name + ".sty"
            }

            is EngineAssetRequirement.SourcePackage -> {
                requirement.name + ".sty"
            }

            is EngineAssetRequirement.SourceFile -> {
                requirement.name
            }

            is EngineAssetRequirement.OptionalSourceFile -> {
                requirement.name
            }

            is EngineAssetRequirement.ComponentFile -> {
                when (requirement.componentKind) {
                    ComponentKind.PACKAGE -> {
                        requirement.name + ".sty"
                    }

                    ComponentKind.CLASS -> {
                        requirement.name + ".cls"
                    }

                    ComponentKind.PRODUCT,
                    ComponentKind.COMPONENT,
                    -> {
                        null
                    }
                }
            }

            else -> {
                null
            }
        }

    private fun resolveFileRequirement(
        requirement: EngineAssetRequirement,
        toolPath: String,
        workingDirectory: String,
    ): String? =
        when (requirement) {
            is EngineAssetRequirement.DocumentClass -> {
                resolveFile(requirement.name + ".cls", toolPath, workingDirectory)
            }

            is EngineAssetRequirement.Package -> {
                resolveFile(requirement.name + ".sty", toolPath, workingDirectory)
            }

            is EngineAssetRequirement.Input -> {
                resolveInput(requirement.name, toolPath, workingDirectory)
            }

            is EngineAssetRequirement.SourcePackage -> {
                resolveFile(requirement.name + ".sty", toolPath, workingDirectory)
            }

            is EngineAssetRequirement.SourceFile -> {
                resolveFile(requirement.name, toolPath, workingDirectory)
            }

            is EngineAssetRequirement.OptionalSourceFile -> {
                resolveFile(requirement.name, toolPath, workingDirectory)
            }

            is EngineAssetRequirement.ComponentFile -> {
                resolveComponentFile(requirement, toolPath, workingDirectory)
            }

            else -> {
                null
            }
        }

    private fun resolveContextModule(
        name: String,
        toolPath: String,
        workingDirectory: String,
    ): String? =
        resolveFirst(
            candidates =
                listOf(
                    "t-$name.mkxl",
                    "t-$name.mkiv",
                    "t-$name.tex",
                    "$name.mkxl",
                    "$name.mkiv",
                    "$name.tex",
                ),
            toolPath = toolPath,
            workingDirectory = workingDirectory,
        )

    private fun resolveContextEnvironment(
        name: String,
        toolPath: String,
        workingDirectory: String,
    ): String? =
        resolveFirst(
            candidates =
                if (name.endsWith(".tex")) {
                    listOf(name)
                } else {
                    listOf(name, name + ".tex")
                },
            toolPath = toolPath,
            workingDirectory = workingDirectory,
        )

    private fun resolveComponentFile(
        requirement: EngineAssetRequirement.ComponentFile,
        toolPath: String,
        workingDirectory: String,
    ): String? =
        when (requirement.componentKind) {
            ComponentKind.PACKAGE -> {
                resolveFile("${requirement.name}.sty", toolPath, workingDirectory)
            }

            ComponentKind.CLASS -> {
                resolveFile("${requirement.name}.cls", toolPath, workingDirectory)
            }

            ComponentKind.PRODUCT,
            ComponentKind.COMPONENT,
            -> {
                resolveContextEnvironment(requirement.name, toolPath, workingDirectory)
            }
        }

    private fun resolveExecutableVersion(
        name: String,
        workingDirectory: String,
        probeDirectory: String,
    ): ResolvedExecutableVersion =
        executableVersions
            .getOrCompute(ExecutableVersionKey(name, workingDirectory, probeDirectory)) {
                val cacheKey =
                    engineProbeKey(
                        "executable-version",
                        name,
                        workingDirectory,
                        probeDirectory,
                    )
                val cached =
                    probeLookup
                        .load(cacheKey)
                        ?.let(::decodeExecutableVersion)
                        ?.takeIf { entry ->
                            val path = entry.path
                            val version = entry.version
                            path != null &&
                                version != null &&
                                version.isNotBlank() &&
                                fileSystem.isExecutableFile(path)
                        }
                if (cached != null) {
                    return@getOrCompute cached
                }
                val path = fileSystem.findExecutable(name, workingDirectory)
                if (path == null) {
                    return@getOrCompute ResolvedExecutableVersion(null, null)
                }
                val version = probeVersionUncached(path, probeDirectory)
                if (version == null) {
                    return@getOrCompute ResolvedExecutableVersion(path, null)
                }
                probeLookup.store(
                    key = cacheKey,
                    value = encodeExecutableVersion(path, version),
                    files = listOf(path),
                )
                ResolvedExecutableVersion(path, version)
            }

    private fun encodeExecutableVersion(
        path: String,
        version: String,
    ): String = encodeEngineProbeValues(listOf(path, version))

    @Suppress("ReturnCount")
    private fun decodeExecutableVersion(encoded: String): ResolvedExecutableVersion? {
        val values = decodeEngineProbeValues(encoded) ?: return null
        if (values.size != 2) {
            return null
        }
        val path = values[0].takeIf { it.isNotBlank() } ?: return null
        val version = values[1].takeIf { it.isNotBlank() } ?: return null
        return ResolvedExecutableVersion(path, version)
    }

    private fun probeVersionUncached(
        executable: String,
        workingDirectory: String,
    ): String? {
        val result: ProcessResult =
            runner.run(
                ProcessCommand(
                    arguments = listOf("--version"),
                    executable = executable,
                    workingDirectory = workingDirectory,
                    timeout = configuration.timeout,
                ),
            )
        if (result.exitCode != 0) {
            return null
        }
        return sequenceOf(result.standardError, result.standardOutput)
            .flatMap { it.lines().asSequence() }
            .firstOrNull { it.isNotBlank() }
            ?.trim()
    }

    private fun resolveFormat(
        requirement: EngineAssetRequirement.Format,
        toolPath: String,
        workingDirectory: String,
    ): String? =
        resolveWithKpseWhich(
            arguments =
                listOf(
                    "-engine=${requirement.searchEngine}",
                    "--format=fmt",
                    requirement.name,
                ),
            toolPath = toolPath,
            workingDirectory = workingDirectory,
        )

    private fun resolveFile(
        fileName: String,
        toolPath: String,
        workingDirectory: String,
    ): String? =
        resolveWithKpseWhich(
            arguments = listOf("--format=tex", fileName),
            toolPath = toolPath,
            workingDirectory = workingDirectory,
        )

    private fun resolveInput(
        name: String,
        toolPath: String,
        workingDirectory: String,
    ): String? =
        resolveFirst(
            candidates =
                if (name.endsWith(".tex")) {
                    listOf(name)
                } else {
                    listOf(name, name + ".tex")
                },
            toolPath = toolPath,
            workingDirectory = workingDirectory,
        )

    private fun resolveFirst(
        candidates: List<String>,
        toolPath: String,
        workingDirectory: String,
    ): String? {
        candidates.forEach { candidate ->
            resolveWithKpseWhich(
                arguments = listOf("--format=tex", candidate),
                toolPath = toolPath,
                workingDirectory = workingDirectory,
            )?.let { return it }
        }
        return null
    }

    private fun resolveWithKpseWhich(
        arguments: List<String>,
        toolPath: String,
        workingDirectory: String,
    ): String? =
        kpseLookups
            .getOrCompute(KpseLookupKey(toolPath, workingDirectory, arguments)) {
                val cacheKey =
                    engineProbeKey(
                        listOf("kpsewhich", toolPath, workingDirectory) + arguments,
                    )
                val cached =
                    probeLookup
                        .load(cacheKey)
                        ?.takeIf { resolved ->
                            fileSystem.isExecutableFile(toolPath) && fileSystem.isReadableFile(resolved)
                        }
                val path =
                    cached
                        ?: resolveWithKpseWhichUncached(arguments, toolPath, workingDirectory)?.also { resolved ->
                            probeLookup.store(
                                key = cacheKey,
                                value = resolved,
                                files = listOf(toolPath, resolved),
                            )
                        }
                ResolvedKpsePath(path)
            }.path

    @Suppress("LongMethod", "ReturnCount")
    private fun resolveFileBatch(
        fileNames: List<String>,
        toolPath: String,
        workingDirectory: String,
    ): Map<String, String?> {
        val result = mutableMapOf<String, String?>()
        val misses = mutableListOf<String>()
        fileNames.distinct().forEach { fileName ->
            val arguments = listOf("--format=tex", fileName)
            val lookupKey = KpseLookupKey(toolPath, workingDirectory, arguments)
            val memoized = kpseLookups.get(lookupKey)
            if (memoized != null) {
                result[fileName] = memoized.path
                return@forEach
            }
            val cacheKey =
                engineProbeKey(listOf("kpsewhich", toolPath, workingDirectory) + arguments)
            val cached =
                probeLookup
                    .load(cacheKey)
                    ?.takeIf { resolved ->
                        fileSystem.isExecutableFile(toolPath) && fileSystem.isReadableFile(resolved)
                    }
            if (cached != null) {
                result[fileName] = cached
                kpseLookups.put(lookupKey, ResolvedKpsePath(cached))
            } else {
                misses += fileName
            }
        }
        if (misses.isEmpty()) {
            return result
        }
        if (misses.size == 1) {
            val fileName = misses.single()
            result[fileName] = resolveSingleBatchMiss(fileName, toolPath, workingDirectory)
            return result
        }
        val processResult =
            runner.run(
                ProcessCommand(
                    arguments = listOf("--format=tex", "--") + misses,
                    executable = toolPath,
                    workingDirectory = workingDirectory,
                    timeout = configuration.timeout,
                ),
            )
        val answers =
            mapKpsewhichBatchAnswers(
                requested = misses,
                output = processResult.standardOutput,
                exitCode = processResult.exitCode,
            )
        if (answers == null) {
            misses.forEach { fileName ->
                result[fileName] = resolveSingleBatchMiss(fileName, toolPath, workingDirectory)
            }
            return result
        }
        misses.forEachIndexed { index, fileName ->
            val resolved =
                answers
                    .getOrNull(index)
                    ?.takeIf { path -> path.isNotEmpty() }
                    ?.let { path ->
                        val absolute =
                            fileSystem.absolutePath(
                                if (isAbsolute(path)) path else joinEnginePath(workingDirectory, path),
                            )
                        absolute.takeIf(fileSystem::isReadableFile)
                    }
            recordBatchMiss(fileName, resolved, toolPath, workingDirectory)
            result[fileName] = resolved
        }
        return result
    }

    private fun resolveSingleBatchMiss(
        fileName: String,
        toolPath: String,
        workingDirectory: String,
    ): String? {
        val arguments = listOf("--format=tex", fileName)
        val resolved = resolveWithKpseWhichUncached(arguments, toolPath, workingDirectory)
        recordBatchMiss(fileName, resolved, toolPath, workingDirectory)
        return resolved
    }

    private fun recordBatchMiss(
        fileName: String,
        resolved: String?,
        toolPath: String,
        workingDirectory: String,
    ) {
        val arguments = listOf("--format=tex", fileName)
        if (resolved != null) {
            probeLookup.store(
                key = engineProbeKey(listOf("kpsewhich", toolPath, workingDirectory) + arguments),
                value = resolved,
                files = listOf(toolPath, resolved),
            )
        }
        kpseLookups.put(
            KpseLookupKey(toolPath, workingDirectory, arguments),
            ResolvedKpsePath(resolved),
        )
    }

    private fun resolveWithKpseWhichUncached(
        arguments: List<String>,
        toolPath: String,
        workingDirectory: String,
    ): String? {
        val result =
            runner.run(
                ProcessCommand(
                    arguments = arguments,
                    executable = toolPath,
                    workingDirectory = workingDirectory,
                    timeout = configuration.timeout,
                ),
            )
        val path =
            if (result.exitCode == 0) {
                result.standardOutput
                    .lines()
                    .firstOrNull { it.isNotBlank() }
                    ?.trim()
                    .orEmpty()
            } else {
                ""
            }
        if (path.isBlank()) {
            return null
        }
        val absolute =
            fileSystem.absolutePath(
                if (isAbsolute(path)) path else joinEnginePath(workingDirectory, path),
            )
        return absolute.takeIf(fileSystem::isReadableFile)
    }

    private fun resolutionKey(
        session: InspectionSession,
        query: Query<*>,
    ): ResolutionKey =
        when (query) {
            is Query.ComponentMetadata -> {
                ResolutionKey(
                    session = session,
                    kind = query.kind,
                    componentName = query.name,
                    componentKind = query.componentKind,
                )
            }

            else -> {
                ResolutionKey(
                    session = session,
                    kind = query.kind,
                    componentName = null,
                    componentKind = null,
                )
            }
        }

    private data class ExecutableVersionKey(
        val name: String,
        val workingDirectory: String,
        val probeDirectory: String,
    )

    private data class ResolvedExecutableVersion(
        val path: String?,
        val version: String?,
    )

    private data class ResolutionKey(
        val session: InspectionSession,
        val kind: QueryKind,
        val componentName: String?,
        val componentKind: ComponentKind?,
    )

    private data class KpseLookupKey(
        val toolPath: String,
        val workingDirectory: String,
        val arguments: List<String>,
    )

    private data class ResolvedKpsePath(
        val path: String?,
    )

    /** Resolves source files reported by ConTeXt in load order. */
    fun resolveContextSourcePaths(
        paths: List<String>,
        workingDirectory: String,
    ): List<String> = contextSources.resolve(paths, workingDirectory)

    /** Resolves preloaded ConTeXt format sources from a format log. */
    fun resolveContextFormatSourcePaths(
        logPath: String,
        workingDirectory: String,
    ): List<String> = contextSources.resolveFormatSources(logPath, workingDirectory)

    private fun isAbsolute(path: String): Boolean =
        path.startsWith('/') ||
            path.startsWith('\\') ||
            WINDOWS_ABSOLUTE.matches(path)

    private fun emitAsset(
        kind: InspectionEvent.Asset.Kind,
        resolved: Boolean,
    ) {
        eventSink.emit(
            InspectionEvent.Asset(
                kind = kind,
                phase =
                    if (resolved) {
                        InspectionEvent.Asset.Phase.RESOLVED
                    } else {
                        InspectionEvent.Asset.Phase.MISSING
                    },
            ),
        )
    }

    private companion object {
        val WINDOWS_ABSOLUTE = Regex("^[A-Za-z]:[\\\\/].*")
    }
}

private fun EngineAssetRequirement.eventKind(): InspectionEvent.Asset.Kind =
    when (this) {
        is EngineAssetRequirement.Engine -> {
            InspectionEvent.Asset.Kind.ENGINE
        }

        is EngineAssetRequirement.Tool -> {
            InspectionEvent.Asset.Kind.KPATHSEA
        }

        is EngineAssetRequirement.DocumentClass -> {
            InspectionEvent.Asset.Kind.DOCUMENT_CLASS
        }

        is EngineAssetRequirement.Package,
        is EngineAssetRequirement.SourcePackage,
        -> {
            InspectionEvent.Asset.Kind.PACKAGE
        }

        is EngineAssetRequirement.Input -> {
            InspectionEvent.Asset.Kind.INPUT
        }

        is EngineAssetRequirement.Module -> {
            InspectionEvent.Asset.Kind.PACKAGE
        }

        is EngineAssetRequirement.EnvironmentFile,
        is EngineAssetRequirement.Product,
        is EngineAssetRequirement.Component,
        -> {
            InspectionEvent.Asset.Kind.INPUT
        }

        is EngineAssetRequirement.WorkingDirectory -> {
            InspectionEvent.Asset.Kind.WORKING_DIRECTORY
        }

        is EngineAssetRequirement.InspectionDirectory -> {
            InspectionEvent.Asset.Kind.TEMPORARY_DIRECTORY
        }

        is EngineAssetRequirement.Format,
        is EngineAssetRequirement.SourceFile,
        is EngineAssetRequirement.OptionalSourceFile,
        -> {
            InspectionEvent.Asset.Kind.FORMAT_SOURCE
        }

        is EngineAssetRequirement.ComponentFile -> {
            componentKind.assetKind()
        }
    }

private data class EngineDirectoryAssets(
    val missing: List<EngineAssetRequirement>,
    val resolvedPaths: Map<EngineAssetRequirement, String>,
    val workingDirectoryAvailable: Boolean,
)

private data class EngineHostAssets(
    val missing: List<EngineAssetRequirement>,
    val resolvedPaths: Map<EngineAssetRequirement, String>,
    val engineVersion: String?,
    val toolVersion: String?,
    val toolPath: String?,
    val toolAvailable: Boolean,
)

private data class EngineEngineAssets(
    val missing: List<EngineAssetRequirement>,
    val resolvedPaths: Map<EngineAssetRequirement, String>,
    val engineVersion: String?,
)

private data class EngineTexAssets(
    val missing: List<EngineAssetRequirement>,
    val resolvedPaths: Map<EngineAssetRequirement, String>,
)

private fun ComponentKind.assetKind(): InspectionEvent.Asset.Kind =
    when (this) {
        ComponentKind.PACKAGE -> InspectionEvent.Asset.Kind.PACKAGE

        ComponentKind.CLASS -> InspectionEvent.Asset.Kind.DOCUMENT_CLASS

        ComponentKind.PRODUCT,
        ComponentKind.COMPONENT,
        -> InspectionEvent.Asset.Kind.INPUT
    }
