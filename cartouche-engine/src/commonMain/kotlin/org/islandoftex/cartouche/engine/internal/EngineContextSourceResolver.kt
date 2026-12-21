// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine.internal

import org.islandoftex.cartouche.ProcessCommand
import org.islandoftex.cartouche.ProcessRunner
import org.islandoftex.cartouche.engine.EngineProbeCache
import org.islandoftex.cartouche.engine.TeXEngineConfiguration

/** Resolves ConTeXt source paths reported in LMTX open-source diagnostics. */
internal class EngineContextSourceResolver(
    private val runner: ProcessRunner,
    private val configuration: TeXEngineConfiguration,
    private val fileSystem: EngineFileSystem,
    probeCache: EngineProbeCache? = null,
    private val resolveToolPath: ((String) -> String?)? = null,
) {
    private val probeLookup = EngineProbeLookup(probeCache, fileSystem)

    /** Resolves reported source paths in load order. */
    fun resolve(
        paths: List<String>,
        workingDirectory: String,
    ): List<String> {
        if (paths.isEmpty()) {
            return emptyList()
        }
        val resolved = MutableList<String?>(paths.size) { null }
        val lookups = mutableListOf<Pair<Int, String>>()
        paths.forEachIndexed { index, path ->
            if (isAbsolute(path)) {
                resolved[index] = fileSystem.absolutePath(path)
            } else {
                val local = fileSystem.absolutePath(joinEnginePath(workingDirectory, path))
                if (fileSystem.isReadableFile(local)) {
                    resolved[index] = local
                } else {
                    lookups += index to path
                }
            }
        }
        if (lookups.isNotEmpty()) {
            resolveLookups(lookups, workingDirectory).forEach { (index, path) ->
                resolved[index] = path
            }
        }
        return resolved.filterNotNull()
    }

    /** Resolves preloaded format sources recorded in one LMTX format log. */
    fun resolveFormatSources(
        logPath: String,
        workingDirectory: String,
    ): List<String> {
        val text = if (logPath.isBlank()) null else fileSystem.readText(logPath)
        val names =
            text
                .orEmpty()
                .lines()
                .mapNotNull { rawLine ->
                    CONTEXT_FORMAT_OPEN_SOURCE.find(rawLine.trim())?.groupValues?.get(1)
                }.filter { name -> name.isNotBlank() }
        val resolved = MutableList<String?>(names.size) { null }
        val lookups = mutableListOf<Pair<Int, String>>()
        names.forEachIndexed { index, path ->
            if (isAbsolute(path)) {
                val absolute = fileSystem.absolutePath(path)
                if (fileSystem.isReadableFile(absolute)) {
                    resolved[index] = absolute
                }
            } else {
                lookups += index to path
            }
        }
        if (lookups.isNotEmpty()) {
            resolveLookups(lookups, workingDirectory).forEach { (index, path) ->
                resolved[index] = path
            }
        }
        return resolved.filterNotNull().distinct()
    }

    private fun resolveLookups(
        lookups: List<Pair<Int, String>>,
        workingDirectory: String,
    ): List<Pair<Int, String>> {
        val toolPath =
            resolveToolPath?.invoke(workingDirectory)
                ?: resolveCachedExecutable(
                    fileSystem = fileSystem,
                    probeLookup = probeLookup,
                    name = configuration.kpseWhich,
                    workingDirectory = workingDirectory,
                ) ?: return emptyList()
        val arguments = listOf("--format=tex", "--") + lookups.map { (_, path) -> path }
        val cacheKey =
            engineProbeKey(listOf("kpsewhich-batch", toolPath, workingDirectory) + arguments)
        return cachedLookups(lookups, cacheKey)
            ?: resolveLookupsUncached(lookups, workingDirectory, toolPath, arguments, cacheKey)
    }

    private fun resolveLookupsUncached(
        lookups: List<Pair<Int, String>>,
        workingDirectory: String,
        toolPath: String,
        arguments: List<String>,
        cacheKey: String,
    ): List<Pair<Int, String>> {
        val result =
            runner.run(
                ProcessCommand(
                    arguments = arguments,
                    executable = toolPath,
                    workingDirectory = workingDirectory,
                    timeout = configuration.timeout,
                ),
            )
        val answers =
            mapKpsewhichBatchAnswers(
                requested = lookups.map { (_, path) -> path },
                output = result.standardOutput,
                exitCode = result.exitCode,
            )
        if (answers == null) {
            return resolveLookupsIndividually(lookups, workingDirectory, toolPath)
        }
        val resolved =
            lookups.mapIndexedNotNull { index, (position, _) ->
                val answer =
                    answers.getOrNull(index)?.takeIf { it.isNotEmpty() }
                        ?: return@mapIndexedNotNull null
                val absolute =
                    if (isAbsolute(answer)) {
                        answer
                    } else {
                        joinEnginePath(workingDirectory, answer)
                    }
                val normalized = fileSystem.absolutePath(absolute)
                if (fileSystem.isReadableFile(normalized)) {
                    position to normalized
                } else {
                    null
                }
            }
        if (resolved.size == lookups.size) {
            val paths = resolved.map { (_, path) -> path }
            probeLookup.store(
                key = cacheKey,
                value = encodeEngineProbeValues(paths),
                files = listOf(toolPath) + paths,
            )
        }
        return resolved
    }

    private fun resolveLookupsIndividually(
        lookups: List<Pair<Int, String>>,
        workingDirectory: String,
        toolPath: String,
    ): List<Pair<Int, String>> =
        lookups.mapNotNull { (position, path) ->
            val result =
                runner.run(
                    ProcessCommand(
                        arguments = listOf("--format=tex", "--", path),
                        executable = toolPath,
                        workingDirectory = workingDirectory,
                        timeout = configuration.timeout,
                    ),
                )
            if (result.exitCode != 0) {
                return@mapNotNull null
            }
            val answer =
                kpsewhichOutputLines(result.standardOutput)
                    .firstOrNull { line -> line.isNotEmpty() }
                    ?: return@mapNotNull null
            val absolute =
                if (isAbsolute(answer)) {
                    answer
                } else {
                    joinEnginePath(workingDirectory, answer)
                }
            val normalized = fileSystem.absolutePath(absolute)
            if (fileSystem.isReadableFile(normalized)) {
                position to normalized
            } else {
                null
            }
        }

    private fun cachedLookups(
        lookups: List<Pair<Int, String>>,
        key: String,
    ): List<Pair<Int, String>>? {
        val paths = probeLookup.load(key)?.let(::decodeEngineProbeValues)
        if (paths == null ||
            paths.size != lookups.size ||
            paths.any { path -> !fileSystem.isReadableFile(path) }
        ) {
            return null
        }
        return lookups.mapIndexed { index, (position, _) -> position to paths[index] }
    }

    private fun isAbsolute(path: String): Boolean =
        path.startsWith('/') ||
            path.startsWith('\\') ||
            WINDOWS_ABSOLUTE.matches(path)

    private companion object {
        val WINDOWS_ABSOLUTE = Regex("^[A-Za-z]:[\\\\/].*")
        val CONTEXT_FORMAT_OPEN_SOURCE =
            Regex("^open source\\s+>\\s+level \\d+,\\s*order \\d+,\\s*name '(.*)'$")
    }
}
