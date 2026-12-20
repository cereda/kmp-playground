// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.internal

import org.islandoftex.cartouche.ComponentKind
import org.islandoftex.cartouche.InputDependency
import org.islandoftex.cartouche.InspectionDiagnostic
import org.islandoftex.cartouche.InspectionFailureKind
import org.islandoftex.cartouche.InspectionSession
import org.islandoftex.cartouche.PackageDependency
import org.islandoftex.cartouche.ProcessResult
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.TeXTarget

/** Classifies missing texdef assets without guessing at unrelated files. */
internal object TexdefFailureClassifier {
    /** Classifies one failed process result, when its output is sufficient. */
    fun classify(
        session: InspectionSession,
        query: Query<*>,
        result: ProcessResult,
    ): InspectionDiagnostic? {
        val selectedAssets = session.selectedAssets(query)
        val diagnosticStreams =
            if (result.exitCode == 0) {
                // A successful texdef run may describe packages in prose on
                // standard output. Only standard error is attributable
                // diagnostic output when the process itself reports success.
                listOf(result.standardError)
            } else {
                listOf(result.standardError, result.standardOutput)
            }
        diagnosticStreams
            .filter { it.isNotBlank() }
            .forEach { output ->
                val kind =
                    diagnosticKind(
                        query = query,
                        selectedAssets = selectedAssets,
                        missingFiles = missingFileNames(output),
                        missingComponents = missingComponentNames(output),
                    )
                if (kind != null) {
                    return InspectionDiagnostic(
                        kind = kind,
                        message = output.trim(),
                        exitCode = result.exitCode,
                    )
                }
            }
        return null
    }

    private fun diagnosticKind(
        query: Query<*>,
        selectedAssets: SelectedAssets,
        missingFiles: List<String>,
        missingComponents: List<MissingComponent>,
    ): InspectionFailureKind? =
        when {
            selectedAssets.isMissing(missingFiles, missingComponents) -> {
                InspectionFailureKind.MISSING_ASSET
            }

            query.isQueriedComponentMissing(missingFiles, missingComponents) -> {
                InspectionFailureKind.NOT_FOUND
            }

            else -> {
                null
            }
        }

    private fun missingFileNames(output: String): List<String> =
        MISSING_FILE
            .findAll(output)
            .map { match -> match.groupValues[1] }
            .plus(CANNOT_FIND_FILE.findAll(output).map { match -> match.groupValues[1] })
            .toList()

    private fun missingComponentNames(output: String): List<MissingComponent> =
        buildList {
            addAll(
                MISSING_PACKAGE
                    .findAll(output)
                    .map { match ->
                        MissingComponent(
                            kind = ComponentKind.PACKAGE,
                            name =
                                normalizeComponentName(
                                    match.groupValues[1],
                                    ComponentKind.PACKAGE,
                                ),
                        )
                    },
            )
            addAll(
                MISSING_CLASS
                    .findAll(output)
                    .map { match ->
                        MissingComponent(
                            kind = ComponentKind.CLASS,
                            name =
                                normalizeComponentName(
                                    match.groupValues[1],
                                    ComponentKind.CLASS,
                                ),
                        )
                    },
            )
        }

    private fun normalizeComponentName(
        rawName: String,
        kind: ComponentKind,
    ): String {
        val unwrapped =
            rawName
                .trim()
                .trim('`', '\'', '"')
                .trimEnd('.', ',', ':', ';')
        return if (kind == ComponentKind.PACKAGE) {
            unwrapped.removeExtension(".sty")
        } else {
            unwrapped.removeExtension(".cls")
        }
    }

    private fun String.removeExtension(extension: String): String =
        if (endsWith(extension, ignoreCase = true)) {
            dropLast(extension.length)
        } else {
            this
        }

    private fun InspectionSession.selectedAssets(query: Query<*>): SelectedAssets {
        val explicitPackages =
            dependencies
                .filterIsInstance<PackageDependency>()
                .map { dependency -> dependency.name }
                .toSet()
        val explicitClasses = documentClass?.let { setOf(it.name) } ?: emptySet()
        val requiredPackages =
            explicitPackages + if (query is Query.PGFKey) setOf(PGF_KEYS_PACKAGE) else emptySet()
        val requiredClasses =
            explicitClasses +
                if (usesDefaultLaTeXClass(query)) setOf(DEFAULT_LATEX_CLASS) else emptySet()
        val inputs =
            dependencies
                .filterIsInstance<InputDependency>()
                .map { dependency -> inputCandidates(dependency.name) }
        return SelectedAssets(
            requiredPackages = requiredPackages,
            requiredClasses = requiredClasses,
            inputPaths = inputs.flatMap { it.paths }.toSet(),
            inputNames = inputs.flatMap { it.names }.toSet(),
        )
    }

    private fun InspectionSession.usesDefaultLaTeXClass(query: Query<*>): Boolean =
        target is TeXTarget.LaTeX &&
            documentClass == null &&
            query !is Query.ComponentMetadata

    private fun inputCandidates(name: String): InputCandidates {
        val normalized = name.replace('\\', '/')
        val fileName = normalized.substringAfterLast('/')
        return if ('/' in normalized) {
            InputCandidates(
                paths =
                    if ('.' in fileName) {
                        setOf(normalized)
                    } else {
                        setOf(normalized, "$normalized.tex")
                    },
                names = emptySet(),
            )
        } else {
            InputCandidates(
                paths = emptySet(),
                names =
                    if ('.' in fileName) {
                        setOf(fileName)
                    } else {
                        setOf(fileName, "$fileName.tex")
                    },
            )
        }
    }

    private fun Query<*>.isQueriedComponentMissing(
        missingFiles: List<String>,
        missingComponents: List<MissingComponent>,
    ): Boolean {
        if (this !is Query.ComponentMetadata) {
            return false
        }
        val componentMatches =
            missingComponents.any { missing ->
                missing.kind == componentKind && missing.name == name
            }
        val fileMatches =
            missingFiles.any { file ->
                file.matchesComponent(componentKind, name)
            }
        return componentMatches || fileMatches
    }

    private fun String.matchesComponent(
        kind: ComponentKind,
        name: String,
    ): Boolean {
        val fileName = substringAfterLast('/').substringAfterLast('\\')
        val extension = fileName.substringAfterLast('.', "").lowercase()
        val stem = fileName.substringBeforeLast('.', fileName)
        return if (kind == ComponentKind.PACKAGE) {
            extension == "sty" && stem == name
        } else {
            extension == "cls" && stem == name
        }
    }

    private data class MissingComponent(
        val kind: ComponentKind,
        val name: String,
    )

    private data class InputCandidates(
        val paths: Set<String>,
        val names: Set<String>,
    )

    private data class SelectedAssets(
        val requiredPackages: Set<String>,
        val requiredClasses: Set<String>,
        val inputPaths: Set<String>,
        val inputNames: Set<String>,
    ) {
        fun isMissing(
            files: List<String>,
            components: List<MissingComponent>,
        ): Boolean = files.any(::containsFile) || components.any(::containsComponent)

        fun containsFile(file: String): Boolean {
            val normalized = file.replace('\\', '/')
            val fileName = normalized.substringAfterLast('/')
            val extension = fileName.substringAfterLast('.', "").lowercase()
            val stem = fileName.substringBeforeLast('.', fileName)
            return when {
                normalized in inputPaths -> true
                fileName in inputNames -> true
                extension == "sty" -> stem in requiredPackages
                extension == "cls" -> stem in requiredClasses
                else -> false
            }
        }

        fun containsComponent(component: MissingComponent): Boolean =
            if (component.kind == ComponentKind.PACKAGE) {
                component.name in requiredPackages
            } else {
                component.name in requiredClasses
            }
    }

    private const val DEFAULT_LATEX_CLASS = "article"
    private const val PGF_KEYS_PACKAGE = "pgfkeys"
    private val MISSING_FILE =
        Regex(
            "\\bfile\\b\\s+[`'\"]([^`'\"]+)[`'\"]\\s+not found\\b",
            RegexOption.IGNORE_CASE,
        )
    private val CANNOT_FIND_FILE =
        Regex(
            "\\b(?:can't|cannot|could not) find file\\b\\s+[`'\"]([^`'\"]+)",
            RegexOption.IGNORE_CASE,
        )
    private val MISSING_PACKAGE =
        Regex(
            "(?im)^.*\\bpackage\\s+([^\\s]+)\\s+not found[.!]?\\s*$",
            RegexOption.IGNORE_CASE,
        )
    private val MISSING_CLASS =
        Regex(
            "(?im)^.*\\bclass\\s+([^\\s]+)\\s+not found[.!]?\\s*$",
            RegexOption.IGNORE_CASE,
        )
}
