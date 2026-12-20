// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine.internal

/** One definition found in an original source file. */
internal data class EngineDefinitionLocation(
    val path: String,
    val line: Int,
    val excerpt: String,
)

/** Locates a definition by focused scanning of loaded source files. */
internal class EngineSourceLocator(
    private val fileSystem: EngineFileSystem,
    private val workingDirectory: String,
) {
    /** Resolves the file reported by the engine's origin hook. */
    fun resolveOriginFile(
        originFile: String,
        recorderPath: String,
    ): String? = resolveOriginFile(originFile, recorderInputs(recorderPath).inputs)

    /** Returns the source files recorded by one TeX recorder file. */
    fun recorderInputPaths(recorderPath: String): List<String> = recorderInputs(recorderPath).inputs

    /** Finds the first textual definition of one control sequence. */
    @Suppress("LongParameterList", "ReturnCount")
    fun locate(
        controlSequenceName: String,
        originFile: String?,
        recorderPath: String,
        formatSourcePath: String? = null,
        formatSourcePaths: List<String> = emptyList(),
        additionalSourcePaths: List<String> = emptyList(),
        fallbackSourcePaths: List<String> = emptyList(),
        documentText: String? = null,
        documentPath: String? = null,
        documentSourceRanges: List<EngineSourceRange> = emptyList(),
    ): EngineDefinitionLocation? {
        val recorder = recorderInputs(recorderPath)
        val resolvedOrigin =
            if (originFile == null) {
                null
            } else {
                resolveOriginFile(originFile, recorder.inputs) ?: return null
            }
        val candidates = linkedSetOf<String>()
        formatSourcePaths.forEach { path -> candidates += fileSystem.absolutePath(path) }
        formatSourcePath?.let { path -> candidates += fileSystem.absolutePath(path) }
        additionalSourcePaths.forEach { path -> candidates += fileSystem.absolutePath(path) }
        val excludedDocumentPath = documentPath?.let { path -> fileSystem.absolutePath(path) }
        recorder.inputs.forEach { path ->
            val absolute = fileSystem.absolutePath(path)
            if (absolute != excludedDocumentPath) {
                candidates += absolute
            }
        }
        resolvedOrigin?.let { path -> candidates += fileSystem.absolutePath(path) }

        candidates.forEach { path ->
            val definitions = definitionsIn(path, controlSequenceName)
            if (definitions.isNotEmpty()) {
                return definitions.first()
            }
        }
        val documentLocation =
            locateInDocument(
                controlSequenceName = controlSequenceName,
                documentText = documentText,
                documentPath = documentPath,
                documentSourceRanges = documentSourceRanges,
            )
        return documentLocation
            ?: locateInFallback(
                controlSequenceName = controlSequenceName,
                fallbackSourcePaths = fallbackSourcePaths,
                excluded = candidates,
            )
    }

    private fun locateInDocument(
        controlSequenceName: String,
        documentText: String?,
        documentPath: String?,
        documentSourceRanges: List<EngineSourceRange>,
    ): EngineDefinitionLocation? {
        if (documentText == null || documentPath == null) {
            return null
        }
        return EngineDefinitionScanner(fileSystem)
            .scanText(documentText, documentPath, documentSourceRanges)
            .firstOrNull { definition -> definition.name == controlSequenceName }
            ?.toLocation()
    }

    private fun locateInFallback(
        controlSequenceName: String,
        fallbackSourcePaths: List<String>,
        excluded: Set<String>,
    ): EngineDefinitionLocation? {
        fallbackSourcePaths.forEach { path ->
            val absolute = fileSystem.absolutePath(path)
            if (absolute !in excluded) {
                val definitions = definitionsIn(absolute, controlSequenceName)
                if (definitions.isNotEmpty()) {
                    return definitions.first()
                }
            }
        }
        return null
    }

    private fun recorderInputs(recorderPath: String): RecorderInputs {
        val text = fileSystem.readText(recorderPath) ?: return RecorderInputs(emptyList())
        val baseDirectory =
            text
                .lines()
                .firstOrNull { it.startsWith("PWD ") }
                ?.removePrefix("PWD ")
                ?.trim()
                ?.takeIf { it.isNotBlank() }
                ?: workingDirectory
        val inputs =
            text
                .lines()
                .mapNotNull { line ->
                    val trimmed = line.trim()
                    if (trimmed.startsWith("INPUT ")) {
                        trimmed.removePrefix("INPUT ").trim()
                    } else {
                        null
                    }
                }.map { path ->
                    if (isAbsolute(path)) path else joinEnginePath(baseDirectory, path)
                }.distinct()
        return RecorderInputs(inputs)
    }

    private fun resolveOriginFile(
        originFile: String,
        recorderInputs: List<String>,
    ): String? {
        if (isAbsolute(originFile)) {
            return fileSystem.absolutePath(originFile)
        }
        val normalized = originFile.replace('\\', '/')
        val matches =
            recorderInputs.filter { input ->
                val candidate = input.replace('\\', '/')
                candidate.endsWith("/$normalized") || candidate == normalized
            }
        return when (matches.size) {
            1 -> fileSystem.absolutePath(matches.single())
            0 -> fileSystem.absolutePath(joinEnginePath(workingDirectory, originFile))
            else -> null
        }
    }

    private fun definitionsIn(
        path: String,
        controlSequenceName: String,
    ): List<EngineDefinitionLocation> =
        EngineDefinitionScanner(fileSystem)
            .scan(path)
            .filter { definition -> definition.name == controlSequenceName }
            .map { definition -> definition.toLocation() }

    private fun EngineDiscoveredDefinition.toLocation(): EngineDefinitionLocation =
        EngineDefinitionLocation(
            path = path,
            line = line,
            excerpt = excerpt,
        )

    private fun isAbsolute(path: String): Boolean =
        path.startsWith('/') ||
            path.startsWith("\\") ||
            WINDOWS_ABSOLUTE.matches(path)

    private data class RecorderInputs(
        val inputs: List<String>,
    )

    private companion object {
        val WINDOWS_ABSOLUTE = Regex("^[A-Za-z]:[\\\\/].*")
    }
}
