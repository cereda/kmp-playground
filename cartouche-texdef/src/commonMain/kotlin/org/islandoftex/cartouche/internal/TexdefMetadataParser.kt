// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.internal

import org.islandoftex.cartouche.ComponentKind
import org.islandoftex.cartouche.DefinitionOrigin
import org.islandoftex.cartouche.InspectionDiagnostic
import org.islandoftex.cartouche.InspectionFailureKind
import org.islandoftex.cartouche.ProcessResult
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.QueryResult

/** Parses component metadata from `texdef` output. */
internal object TexdefMetadataParser {
    /** Parses one component-metadata answer. */
    fun parse(
        query: Query.ComponentMetadata,
        result: ProcessResult,
    ): QueryResult {
        val matching =
            result.standardOutput
                .lines()
                .metadataCandidates(query.componentKind)
                .filter { candidate -> candidate.name == query.name }
        val candidate =
            matching.firstOrNull { it.kind == query.componentKind }
                ?: matching.firstOrNull { it.kind == null }
        return if (candidate == null) {
            failure(
                query,
                InspectionFailureKind.NOT_FOUND,
                "texdef did not report metadata for '${query.name}'.",
                result.exitCode,
            )
        } else {
            val block = candidate.lines.joinToString("\n")
            val path = block.metadataPath()
            val file = path?.let(::origin)
            if (path != null && file == null) {
                failure(
                    query,
                    InspectionFailureKind.MALFORMED_OUTPUT,
                    "texdef reported an invalid metadata path for '${query.name}'.",
                    result.exitCode,
                )
            } else {
                QueryResult.ComponentMetadata(
                    query = query,
                    version = block.metadataVersion(),
                    date = block.metadataDate(),
                    description = block.metadataDescription(),
                    file = file,
                )
            }
        }
    }

    private fun List<String>.metadataCandidates(expectedKind: ComponentKind): List<MetadataCandidate> {
        val candidates = mutableListOf<MetadataCandidate>()
        var current: MetadataCandidate? = null
        for (line in this) {
            val component = line.metadataComponentHeader()
            val version = line.metadataVersionHeader()
            val bracedProvides = line.bracedMetadataProvidesHeader()
            val genericProvides = line.genericMetadataProvidesHeader()
            val startsCandidate =
                component != null ||
                    bracedProvides != null ||
                    (version != null && !version.continues(current, expectedKind)) ||
                    (genericProvides != null && !genericProvides.continues(current))
            if (startsCandidate) {
                current?.let(candidates::add)
                val header = component ?: version ?: bracedProvides ?: genericProvides
                current =
                    header?.let {
                        MetadataCandidate(
                            kind = it.first,
                            name = it.second,
                            lines = mutableListOf(line),
                        )
                    }
            } else {
                current?.lines?.add(line)
            }
        }
        current?.let(candidates::add)
        return candidates
    }

    private fun Pair<ComponentKind?, String>.continues(
        current: MetadataCandidate?,
        expectedKind: ComponentKind,
    ): Boolean =
        current != null &&
            current.name == second &&
            current.kind == expectedKind &&
            (first == null || current.kind == first)

    private fun Pair<ComponentKind?, String>.continues(current: MetadataCandidate?): Boolean =
        current != null && current.name == second && current.kind == first

    private fun String.metadataComponentHeader(): Pair<ComponentKind, String>? {
        filenameHeader()?.let { header ->
            return header.kind to header.name
        }
        return PACKAGE_HEADER.find(this)?.let { match ->
            ComponentKind.PACKAGE to match.groupValues[1].metadataName(ComponentKind.PACKAGE)
        } ?: CLASS_HEADER.find(this)?.let { match ->
            ComponentKind.CLASS to match.groupValues[1].metadataName(ComponentKind.CLASS)
        }
    }

    private fun String.metadataVersionHeader(): Pair<ComponentKind?, String>? =
        VERSION_HEADER.find(this)?.let { match ->
            val declaration = match.groupValues[1].trim()
            val kind = declaration.componentKind() ?: declaration.componentSuffixKind()
            kind to declaration.declarationName(kind)
        }

    private fun String.bracedMetadataProvidesHeader(): Pair<ComponentKind?, String>? {
        val match = BRACED_PROVIDES_HEADER.find(this) ?: return null
        val kind =
            when (match.groupValues[1].lowercase()) {
                "package" -> ComponentKind.PACKAGE
                else -> ComponentKind.CLASS
            }
        return kind to match.groupValues[2].metadataName(kind)
    }

    private fun String.genericMetadataProvidesHeader(): Pair<ComponentKind?, String>? {
        val match = PROVIDES_HEADER.find(this) ?: return null
        val declaration = match.groupValues[1].trim()
        val kind = componentKind() ?: declaration.componentSuffixKind()
        return kind to declaration.declarationName(kind)
    }

    private fun String.componentKind(): ComponentKind? {
        val providesKind = PROVIDES_COMPONENT_KIND.find(this)?.groupValues?.get(1)
        if (providesKind != null) {
            return if (providesKind.equals("package", ignoreCase = true)) {
                ComponentKind.PACKAGE
            } else {
                ComponentKind.CLASS
            }
        }
        return COMPONENT_KEYWORD.find(this)?.groupValues?.get(1)?.let { keyword ->
            if (keyword.equals("package", ignoreCase = true)) {
                ComponentKind.PACKAGE
            } else {
                ComponentKind.CLASS
            }
        }
    }

    private fun String.componentSuffixKind(): ComponentKind? =
        when {
            endsWith(".sty", ignoreCase = true) -> ComponentKind.PACKAGE
            endsWith(".cls", ignoreCase = true) -> ComponentKind.CLASS
            else -> null
        }

    private fun String.declarationName(kind: ComponentKind?): String {
        var declaration = trim()
        DECLARATION_PREFIX.find(declaration)?.let { prefix ->
            declaration = declaration.removeRange(prefix.range)
        }
        declaration = declaration.trim().trim('`', '\'', '"', '{', '}')
        val name = declaration.substringBefore(' ').trimEnd('.', ',', ':', ';')
        return name.metadataName(kind)
    }

    private fun String.metadataName(kind: ComponentKind?): String {
        val normalized =
            trim()
                .trim('`', '\'', '"', '{', '}')
                .trimEnd('.', ',', ':', ';')
        return when {
            kind == ComponentKind.PACKAGE -> normalized.removeExtension(".sty")
            kind == ComponentKind.CLASS -> normalized.removeExtension(".cls")
            else -> normalized
        }
    }

    private fun String.removeExtension(extension: String): String =
        if (endsWith(extension, ignoreCase = true)) {
            dropLast(extension.length)
        } else {
            this
        }

    private data class MetadataCandidate(
        val kind: ComponentKind?,
        val name: String,
        val lines: MutableList<String>,
    )

    private data class FilenameHeader(
        val kind: ComponentKind,
        val name: String,
        val file: String,
        val remainder: String,
    )

    private fun String.filenameHeader(): FilenameHeader? =
        (BRACED_FILENAME_HEADER.find(this) ?: PLAIN_FILENAME_HEADER.find(this))?.let { match ->
            filenameHeader(
                base = match.groupValues[1],
                extension = match.groupValues[2],
                remainder = match.groupValues[REST_GROUP],
            )
        }

    private fun filenameHeader(
        base: String,
        extension: String,
        remainder: String,
    ): FilenameHeader {
        val kind =
            if (extension.equals("sty", ignoreCase = true)) {
                ComponentKind.PACKAGE
            } else {
                ComponentKind.CLASS
            }
        val file = "$base.$extension"
        val name =
            file
                .substringAfterLast('/')
                .substringAfterLast('\\')
                .removeExtension(".${extension.lowercase()}")
                .trim('`', '\'', '"', '{', '}')
        return FilenameHeader(
            kind = kind,
            name = name,
            file = file,
            remainder = remainder,
        )
    }

    private fun String.metadataVersion(): String? =
        VERSION_LABEL
            .capture(this)
            ?.removePrefix("v")
            ?.removePrefix("V")
            ?.trim()
            ?.trimEnd('.', ',', ':', ';')
            ?.ifEmpty { null }
            ?: VERSION_NUMBER.capture(this)?.trimEnd('.', ',', ':', ';')?.ifEmpty { null }

    private fun String.metadataDate(): String? =
        DATE_LABEL.capture(this)?.trim()?.ifEmpty { null }
            ?: DATE_NUMBER.capture(this)?.ifEmpty { null }

    private fun String.metadataDescription(): String? =
        DESCRIPTION_LABEL.capture(this)?.trim()?.ifEmpty { null }
            ?: lines().firstNotNullOfOrNull { it.filenameHeader() }?.let { header ->
                header.remainder.withoutMetadataTokens().ifEmpty { null }
            }
            ?: lines().firstNotNullOfOrNull { it.bracedProvidesDescription() }
            ?: PROVIDES_DESCRIPTION.capture(this)?.trim()?.ifEmpty { null }
            ?: lines().firstNotNullOfOrNull { it.componentHeaderDescription() }

    private fun String.bracedProvidesDescription(): String? =
        BRACED_PROVIDES_HEADER
            .find(this)
            ?.groupValues
            ?.get(REST_GROUP)
            ?.withoutDeclarationBrackets()
            ?.withoutMetadataTokens()
            ?.replace(EMPTY_BRACKETS, " ")
            ?.trim()
            ?.ifEmpty { null }

    private fun String.componentHeaderDescription(): String? {
        val header =
            when {
                PACKAGE_HEADER.containsMatchIn(this) -> PACKAGE_HEADER
                CLASS_HEADER.containsMatchIn(this) -> CLASS_HEADER
                else -> null
            }
        val match = header?.find(this) ?: return null
        val componentName = match.groupValues[1]
        return match.groupValues[2]
            .removePrefix(componentName)
            .withoutMetadataTokens()
            .replace(FILE_TOKEN, "")
            .trim()
            .removePrefix("Provides")
            .trim()
            .ifEmpty { null }
    }

    private fun String.withoutMetadataTokens(): String =
        DATE_TOKEN
            .replace(this, " ")
            .replace(VERSION_TOKEN, " ")
            .trim()

    private fun String.withoutDeclarationBrackets(): String {
        val trimmed = trim()
        return if (trimmed.startsWith('[') && trimmed.endsWith(']')) {
            trimmed.drop(1).dropLast(1).trim()
        } else {
            trimmed
        }
    }

    private fun String.metadataPath(): String? =
        FILE_LABEL.capture(this)?.trim()?.ifEmpty { null }
            ?: lines().firstNotNullOfOrNull { it.filenameHeader() }?.file
            ?: FILE_NAME
                .find(this)
                ?.groups
                ?.get(1)
                ?.value
                ?.trimEnd('.', ',', ':', ';')
                ?.ifEmpty { null }

    private fun origin(path: String): DefinitionOrigin? {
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
        query: Query.ComponentMetadata,
        kind: InspectionFailureKind,
        message: String,
        exitCode: Int,
    ): QueryResult.Failure =
        QueryResult.Failure(
            query,
            InspectionDiagnostic(kind, message, exitCode),
        )

    private val BRACED_FILENAME_HEADER =
        Regex(
            "^\\s*\\{([^}]+)}\\.(sty|cls)\\s*:(.*)$",
            RegexOption.IGNORE_CASE,
        )
    private val PLAIN_FILENAME_HEADER =
        Regex(
            "^\\s*((?:[A-Za-z]:)?[^\\s{}:]+(?:[\\\\/][^\\s{}:]+)*)\\.(sty|cls)\\s*:(.*)$",
            RegexOption.IGNORE_CASE,
        )
    private val PACKAGE_HEADER =
        Regex("^\\s*Package:\\s*([^\\s]+)(.*)$", RegexOption.IGNORE_CASE)
    private val CLASS_HEADER =
        Regex(
            "^\\s*(?:Document Class|Class):\\s*([^\\s]+)(.*)$",
            RegexOption.IGNORE_CASE,
        )
    private val VERSION_HEADER =
        Regex("^\\s*Version:.*\\(([^()]+)\\).*$", RegexOption.IGNORE_CASE)
    private val PROVIDES_COMPONENT_KIND =
        Regex("^\\s*Provides(Package|Class)\\b", RegexOption.IGNORE_CASE)
    private val COMPONENT_KEYWORD =
        Regex("\\b(package|class)\\b", RegexOption.IGNORE_CASE)
    private val BRACED_PROVIDES_HEADER =
        Regex(
            "^\\s*Provides(Package|Class)\\{([^}]+)\\}(.*)$",
            RegexOption.IGNORE_CASE,
        )
    private val PROVIDES_HEADER =
        Regex("^\\s*Provides(?:Package|Class)?\\s+(.+)$", RegexOption.IGNORE_CASE)
    private val DECLARATION_PREFIX =
        Regex(
            "^(?:Provides(?:Package|Class)?\\s+)?(?:(?:LaTeX2e|LaTeX)\\s+)?(?:package|class)\\s+",
            RegexOption.IGNORE_CASE,
        )
    private val VERSION_LABEL =
        Regex(
            "^\\s*Version:\\s*(\\S+)",
            setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE),
        )
    private val VERSION_NUMBER = Regex("(?:^|\\s)[vV](\\d[^\\s]*)")
    private val DATE_LABEL =
        Regex(
            "^\\s*Date:\\s*(\\S+)",
            setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE),
        )
    private val DATE_NUMBER = Regex("\\b(\\d{4}[-/]\\d{2}[-/]\\d{2})\\b")
    private val DESCRIPTION_LABEL =
        Regex(
            "^\\s*Description:\\s*(.+)$",
            setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE),
        )
    private val PROVIDES_DESCRIPTION =
        Regex("\\bProvides(?:Package|Class)?\\s+(.+)$", RegexOption.IGNORE_CASE)
    private val FILE_LABEL =
        Regex(
            "^\\s*File:\\s*(\\S+)",
            setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE),
        )
    private val FILE_NAME = Regex("(\\S+\\.(?:sty|cls))", RegexOption.IGNORE_CASE)
    private val FILE_TOKEN = Regex("\\S+\\.(?:sty|cls)", RegexOption.IGNORE_CASE)
    private val DATE_TOKEN = Regex("\\b\\d{4}[-/]\\d{2}[-/]\\d{2}\\b")
    private val VERSION_TOKEN = Regex("\\b[vV]\\d[^\\s]*")
    private val EMPTY_BRACKETS = Regex("\\[[\\s]*]")
    private const val REST_GROUP = 3
}

private fun Regex.capture(text: String): String? = find(text)?.groups?.get(1)?.value
