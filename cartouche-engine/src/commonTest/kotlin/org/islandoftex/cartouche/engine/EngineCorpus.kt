// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine

import com.goncalossilva.resources.Resource
import org.islandoftex.cartouche.ComponentDependency
import org.islandoftex.cartouche.DocumentClass
import org.islandoftex.cartouche.EnvironmentFileDependency
import org.islandoftex.cartouche.InputDependency
import org.islandoftex.cartouche.InspectionContext
import org.islandoftex.cartouche.InspectionFailureKind
import org.islandoftex.cartouche.ModuleDependency
import org.islandoftex.cartouche.PackageDependency
import org.islandoftex.cartouche.ProductDependency
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.QueryKind
import org.islandoftex.cartouche.TeXDependency
import org.islandoftex.cartouche.TeXEngine
import org.islandoftex.cartouche.TeXTarget

/** One resource-backed engine inspection case. */
internal data class EngineCorpusCase(
    val id: String,
    val query: Query<*>,
    val target: TeXTarget,
    val documentClass: DocumentClass?,
    val dependencies: List<TeXDependency<*>>,
    val contexts: List<InspectionContext<*>>,
    val meaning: String?,
    val value: String?,
    val origin: String?,
    val expectedOriginPath: String?,
    val sourcePath: String?,
    val sourcePathSuffix: String?,
    val sourceLine: Int?,
    val sourceText: String?,
    val files: List<CorpusFile>,
    val loadedSources: List<String>,
    val recorderInputs: List<String>,
    val failure: InspectionFailureKind?,
    val messageContains: String?,
    val diagnosticExitCode: Int?,
    val stdoutResource: String?,
    val valueStdoutResource: String?,
    val stderrResource: String?,
    val processExitCode: Int,
)

/** One fake host file backed by a test resource. */
internal data class CorpusFile(
    val path: String,
    val resource: String,
)

/** Loads and parses the checked-in engine corpus. */
internal object EngineCorpus {
    private const val ROOT = "engine"

    /** Loads every case in manifest order. */
    fun load(): List<EngineCorpusCase> = Resource("$ROOT/corpus.txt").readText().normalizeNewlines().let(::parse)

    /** Reads one corpus resource relative to the corpus root. */
    fun resourceText(path: String): String = Resource("$ROOT/$path").readText().normalizeNewlines()

    internal fun parse(text: String): List<EngineCorpusCase> {
        val sections = mutableListOf<CorpusSection>()
        var current: CorpusSection? = null
        text.lines().forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) {
                return@forEach
            }
            if (line.startsWith("[") && line.endsWith("]")) {
                val id = line.substring(1, line.length - 1)
                require(sections.none { section -> section.id == id }) {
                    "Duplicate corpus section '$id'"
                }
                current = CorpusSection(id)
                sections += current
                return@forEach
            }
            val section = requireNotNull(current) { "Corpus property before a section: $line" }
            val separator = line.indexOf('=')
            require(separator > 0) { "Invalid corpus property '$line' in ${section.id}" }
            val key = line.substring(0, separator)
            val value = line.substring(separator + 1)
            section.values.getOrPut(key) { mutableListOf() } += value
        }
        return sections.map(::caseFrom)
    }

    private fun caseFrom(section: CorpusSection): EngineCorpusCase {
        val kind = section.required("kind").toQueryKind()
        val query = engineQuery(section.required("request"), kind)
        val target = section.target()
        val documentClass = documentClass(section, target)
        return EngineCorpusCase(
            id = section.id,
            query = query,
            target = target,
            documentClass = documentClass,
            dependencies = section.dependencies(),
            contexts = section.contexts(),
            meaning = section.optional("meaning"),
            value = section.optional("value"),
            origin = section.optional("origin"),
            expectedOriginPath = section.optional("expected-origin-path"),
            sourcePath = section.optional("source-path"),
            sourcePathSuffix = section.optional("source-path-suffix"),
            sourceLine = section.optional("source-line")?.toInt(),
            sourceText = section.sourceText(),
            files = section.files(),
            loadedSources = section.values["loaded-source"].orEmpty(),
            recorderInputs = section.recorderInputs(),
            failure = section.optional("failure")?.toFailureKind(),
            messageContains = section.optional("message-contains"),
            diagnosticExitCode = section.optional("diagnostic-exit-code")?.toInt(),
            stdoutResource = section.optional("stdout"),
            valueStdoutResource = section.optional("value-stdout"),
            stderrResource = section.optional("stderr"),
            processExitCode = section.optional("exit-code")?.toInt() ?: 0,
        )
    }

    private fun documentClass(
        section: CorpusSection,
        target: TeXTarget,
    ): DocumentClass? {
        if (target !is TeXTarget.LaTeX) {
            return null
        }
        val name = section.optional("class") ?: "article"
        return DocumentClass(name, section.list("class-options"))
    }

    private fun CorpusSection.target(): TeXTarget {
        val engine = required("engine").toEngine()
        return when (required("target")) {
            "plain" -> TeXTarget.Plain(engine)
            "latex" -> TeXTarget.LaTeX(engine, optional("development") == "true")
            "context" -> TeXTarget.Context(engine)
            else -> error("Unknown corpus target in $id")
        }
    }

    private fun CorpusSection.dependencies(): List<TeXDependency<*>> =
        values["package"].orEmpty().map { value ->
            val parts = value.split('|')
            PackageDependency(parts.first(), parts.drop(1))
        } + values["input"].orEmpty().map(::InputDependency) +
            values["module"].orEmpty().map(::ModuleDependency) +
            values["environment-file"].orEmpty().map(::EnvironmentFileDependency) +
            values["product"].orEmpty().map(::ProductDependency) +
            values["component"].orEmpty().map(::ComponentDependency)

    private fun CorpusSection.contexts(): List<InspectionContext<*>> =
        values["context"].orEmpty().map { value ->
            val separator = value.indexOf('|')
            val type = if (separator >= 0) value.substring(0, separator) else value
            val argument = if (separator >= 0) value.substring(separator + 1) else ""
            when (type) {
                "environment" -> {
                    InspectionContext.Environment(argument)
                }

                "before" -> {
                    InspectionContext.Before(argument)
                }

                "after" -> {
                    InspectionContext.After(argument)
                }

                "other" -> {
                    InspectionContext.OtherCode(argument)
                }

                "preamble" -> {
                    InspectionContext.Preamble
                }

                "before-class" -> {
                    InspectionContext.BeforeClass
                }

                else -> {
                    error("Unknown corpus context '$type' in $id")
                }
            }
        }

    private fun CorpusSection.files(): List<CorpusFile> =
        values["file"].orEmpty().map { value ->
            val separator = value.indexOf('=')
            require(separator > 0) { "Invalid corpus file '$value' in $id" }
            CorpusFile(
                path = value.substring(0, separator),
                resource = value.substring(separator + 1),
            )
        }

    private fun CorpusSection.recorderInputs(): List<String> {
        val configured = values["recorder"].orEmpty()
        if (configured.isNotEmpty()) {
            return configured
        }
        val files = files()
        return files.map { it.path }.ifEmpty { listOf("/tex/article.cls") }
    }

    private fun CorpusSection.sourceText(): String? {
        val resource = optional("source-text-resource")
        if (resource != null) {
            return resourceText(resource)
        }
        return optional("source-text")
    }

    private fun CorpusSection.required(key: String): String {
        val value = optional(key)
        return value ?: error("Missing corpus property '$key' in $id")
    }

    private fun CorpusSection.optional(key: String): String? = values[key]?.singleOrNull()

    private fun CorpusSection.list(key: String): List<String> {
        val entries = values[key].orEmpty()
        return entries.flatMap { it.split('|') }.filter { it.isNotEmpty() }
    }

    private data class CorpusSection(
        val id: String,
        val values: MutableMap<String, MutableList<String>> = mutableMapOf(),
    )
}

private fun String.toQueryKind(): QueryKind =
    when (this) {
        "meaning" -> QueryKind.MEANING
        "value" -> QueryKind.VALUE
        "origin" -> QueryKind.ORIGIN
        "source" -> QueryKind.SOURCE
        else -> error("Unknown corpus inspection kind '$this'")
    }

private fun String.toEngine(): TeXEngine =
    when (this) {
        "pdf" -> TeXEngine.PDF
        "lua" -> TeXEngine.LUA
        "xe" -> TeXEngine.XE
        "luametatex" -> TeXEngine.LUAMETATEX
        else -> error("Unknown corpus engine '$this'")
    }

private fun String.normalizeNewlines(): String = replace("\r\n", "\n").replace('\r', '\n')

private fun String.toFailureKind(): InspectionFailureKind =
    when (this) {
        "compile-error" -> InspectionFailureKind.COMPILE_ERROR
        "tool-error" -> InspectionFailureKind.TOOL_ERROR
        "not-found" -> InspectionFailureKind.NOT_FOUND
        "malformed-output" -> InspectionFailureKind.MALFORMED_OUTPUT
        "missing-asset" -> InspectionFailureKind.MISSING_ASSET
        else -> error("Unknown corpus failure kind '$this'")
    }
