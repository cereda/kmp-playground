// SPDX-License-Identifier: BSD-3-Clause
@file:Suppress("TooManyFunctions")

package org.islandoftex.cartouche.cli

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.islandoftex.cartouche.BackendCapabilities
import org.islandoftex.cartouche.BackendFeature
import org.islandoftex.cartouche.ComponentDependency
import org.islandoftex.cartouche.ControlSequence
import org.islandoftex.cartouche.DefinitionCatalogDetail
import org.islandoftex.cartouche.DefinitionOrigin
import org.islandoftex.cartouche.DocumentClass
import org.islandoftex.cartouche.EnvironmentFileDependency
import org.islandoftex.cartouche.FactResult
import org.islandoftex.cartouche.InputDependency
import org.islandoftex.cartouche.InspectionContext
import org.islandoftex.cartouche.InspectionDiagnostic
import org.islandoftex.cartouche.InspectionSession
import org.islandoftex.cartouche.ModuleDependency
import org.islandoftex.cartouche.PackageDependency
import org.islandoftex.cartouche.ProductDependency
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.QueryKind
import org.islandoftex.cartouche.QueryResult
import org.islandoftex.cartouche.SourceExcerpt
import org.islandoftex.cartouche.TeXEngine
import org.islandoftex.cartouche.TeXFormat
import org.islandoftex.cartouche.TeXTarget

internal fun renderOutput(
    plans: List<ExecutedPlan>,
    output: OutputFormat,
    exitCode: ExitCode,
): String =
    when (output) {
        OutputFormat.TEXT -> renderText(plans)
        OutputFormat.JSON -> renderJson(plans, exitCode)
    }

internal fun exitCodeFor(plans: List<ExecutedPlan>): ExitCode =
    ExitCode.fromDiagnostics(
        plans.flatMap { it.report.diagnostics },
    )

private fun renderText(plans: List<ExecutedPlan>): String = renderTextResults(plans.flatMap { it.report.results })

internal fun renderTextResults(
    results: List<QueryResult>,
    meaningSeparator: String = "->",
    wrapWidth: Int? = null,
    wrapMarker: String? = null,
): String =
    results
        .map { result -> renderTextResult(result, meaningSeparator, wrapWidth, wrapMarker) }
        .joinToString("\n\n")

private fun renderTextResult(
    result: QueryResult,
    meaningSeparator: String,
    wrapWidth: Int?,
    wrapMarker: String?,
): String =
    when (result) {
        is QueryResult.Meaning -> {
            renderSimpleTextLine(
                "meaning: ${result.query.controlSequence} $meaningSeparator ",
                result.text,
                wrapWidth,
                wrapMarker,
            )
        }

        is QueryResult.Value -> {
            renderSimpleTextLine("value: ", result.text, wrapWidth, wrapMarker)
        }

        is QueryResult.Origin -> {
            renderSimpleTextLine("origin: ", result.origin.path, wrapWidth, wrapMarker)
        }

        is QueryResult.Source -> {
            renderSource("source", result.excerpt)
        }

        is QueryResult.Inspect -> {
            renderInspect(result)
        }

        is QueryResult.EnvironmentEndpoints -> {
            renderEnvironment(result)
        }

        is QueryResult.PGFKey -> {
            renderPgfKey(result)
        }

        is QueryResult.DefinitionCatalog -> {
            renderCatalog(result)
        }

        is QueryResult.ComponentMetadata -> {
            renderMetadata(result)
        }

        is QueryResult.Failure -> {
            renderDiagnostic(result.diagnostic, "failure")
        }
    }

private fun renderSimpleTextLine(
    prefix: String,
    payload: String,
    wrapWidth: Int?,
    wrapMarker: String?,
): String =
    if (wrapWidth == null) {
        "$prefix$payload"
    } else {
        TerminalText.wrapWithHangingIndent(prefix, payload, wrapWidth, wrapMarker ?: "")
    }

private fun renderInspect(result: QueryResult.Inspect): String =
    listOf(
        renderFact("meaning", result.meaning) { it },
        renderFact("value", result.value) { it },
        renderOriginFact("origin", result.origin, ""),
        renderSourceFact("source", result.source, ""),
    ).joinToString("\n")

private fun renderEnvironment(result: QueryResult.EnvironmentEndpoints): String =
    listOf(
        renderEndpoint(
            "begin",
            result.begin.controlSequence,
            result.begin.meaning,
            result.begin.origin,
            result.begin.source,
        ),
        renderEndpoint(
            "end",
            result.end.controlSequence,
            result.end.meaning,
            result.end.origin,
            result.end.source,
        ),
    ).joinToString("\n")

private fun renderEndpoint(
    label: String,
    controlSequence: ControlSequence,
    meaning: FactResult<String>,
    origin: FactResult<DefinitionOrigin>,
    source: FactResult<SourceExcerpt>,
): String =
    listOf(
        "$label ($controlSequence):",
        renderFact("meaning", meaning, "  ") { it },
        renderOriginFact("origin", origin, "  "),
        renderSourceFact("source", source, "  "),
    ).joinToString("\n")

private fun renderPgfKey(result: QueryResult.PGFKey): String =
    listOf(
        "handler: ${result.handler}",
        renderFact("meaning", result.meaning) { it },
        renderOriginFact("origin", result.origin, ""),
        renderSourceFact("source", result.source, ""),
    ).joinToString("\n")

private fun renderCatalog(result: QueryResult.DefinitionCatalog): String {
    if (result.files.isEmpty()) return "catalog: <empty>"
    return result.files.joinToString("\n\n") { file ->
        val lines = mutableListOf("file: ${file.origin.path}")
        file.definitions.forEach { definition ->
            lines += renderDefinition(definition, result.query.detail)
        }
        lines.joinToString("\n")
    }
}

private fun renderDefinition(
    definition: QueryResult.DefinitionEntry,
    detail: DefinitionCatalogDetail,
): String =
    when (detail) {
        DefinitionCatalogDetail.NAMES -> {
            "  ${definition.controlSequence}"
        }

        DefinitionCatalogDetail.MEANINGS -> {
            "  ${definition.controlSequence}: ${definition.meaning ?: "<unknown>"}"
        }

        DefinitionCatalogDetail.FULL -> {
            val lines = mutableListOf("  ${definition.controlSequence}: ${definition.meaning ?: "<unknown>"}")
            definition.source?.let { lines += renderSource("  source", it) }
            lines.joinToString("\n")
        }
    }

private fun renderMetadata(result: QueryResult.ComponentMetadata): String =
    listOf(
        "name: ${result.query.name}",
        "kind: ${result.query.componentKind.cliName}",
        "version: ${result.version ?: "<unknown>"}",
        "date: ${result.date ?: "<unknown>"}",
        "description: ${result.description ?: "<unknown>"}",
        "file: ${result.file?.path ?: "<unknown>"}",
    ).joinToString("\n")

private fun renderFact(
    label: String,
    fact: FactResult<String>,
    indent: String = "",
    renderSuccess: (String) -> String = { it },
): String =
    when (fact) {
        is FactResult.Success -> "$indent$label: ${renderSuccess(fact.value)}"
        is FactResult.Unsupported -> "$indent$label: unsupported (${fact.message})"
        is FactResult.NotApplicable -> "$indent$label: not applicable (${fact.message})"
        is FactResult.Failure -> "$indent$label: ${renderDiagnostic(fact.diagnostic, "failure")}"
    }

private fun renderOriginFact(
    label: String,
    fact: FactResult<DefinitionOrigin>,
    indent: String,
): String =
    when (fact) {
        is FactResult.Success -> "$indent$label: ${fact.value.path}"
        is FactResult.Unsupported -> "$indent$label: unsupported (${fact.message})"
        is FactResult.NotApplicable -> "$indent$label: not applicable (${fact.message})"
        is FactResult.Failure -> "$indent$label: ${renderDiagnostic(fact.diagnostic, "failure")}"
    }

private fun renderSourceFact(
    label: String,
    fact: FactResult<SourceExcerpt>,
    indent: String,
): String =
    when (fact) {
        is FactResult.Success -> renderSource("$indent$label", fact.value)
        is FactResult.Unsupported -> "$indent$label: unsupported (${fact.message})"
        is FactResult.NotApplicable -> "$indent$label: not applicable (${fact.message})"
        is FactResult.Failure -> "$indent$label: ${renderDiagnostic(fact.diagnostic, "failure")}"
    }

private fun renderSource(
    label: String,
    excerpt: SourceExcerpt,
): String {
    val location = excerpt.location
    val header =
        if (location == null) {
            "$label:"
        } else {
            "$label (${location.file}:${location.line}):"
        }
    val indent = label.takeWhile { it == ' ' }
    return "$header\n$indent${excerpt.text}"
}

private fun renderDiagnostic(
    diagnostic: InspectionDiagnostic,
    prefix: String,
): String = "$prefix (${diagnostic.kind.cliName}): ${diagnostic.message}"

internal fun diagnosticSummaryLine(diagnostic: InspectionDiagnostic): String = renderDiagnostic(diagnostic, "failure")

internal fun capabilitiesTextRows(capabilities: BackendCapabilities): List<Pair<String, String>> =
    listOf(
        "backend" to capabilities.backendName,
        "version" to capabilities.backendVersion,
        "available" to capabilities.available.toString(),
        "formats" to joinNames(TeXFormat.entries.filter { it in capabilities.formats }.map { it.cliName }),
        "engines" to joinNames(TeXEngine.entries.filter { it in capabilities.engines }.map { it.cliName }),
        "queries" to joinNames(QueryKind.entries.filter { it in capabilities.queries }.map { it.cliName }),
        "features" to joinNames(BackendFeature.entries.filter { it in capabilities.features }.map { it.cliName }),
    )

internal fun renderCapabilitiesText(capabilities: BackendCapabilities): String {
    val rows = capabilitiesTextRows(capabilities)
    return formatKeyValues(rows)
}

internal fun componentsTextRows(session: InspectionSession): List<Pair<String, String>> =
    buildList {
        add("target" to session.target.format.cliName)
        add("engine" to session.target.engine.cliName)
        add("development" to ((session.target as? TeXTarget.LaTeX)?.development ?: false).toString())
        session.documentClass?.let { documentClass ->
            add("class" to documentClass.name)
            documentClass.options.forEach { option -> add("class-option" to option) }
        }
        session.dependencies.forEach { dependency ->
            when (dependency) {
                is InputDependency -> {
                    add("input" to dependency.name)
                }

                is PackageDependency -> {
                    add("package" to dependency.name)
                    dependency.options.forEach { option -> add("package-option" to option) }
                }

                is ModuleDependency -> {
                    add("module" to dependency.name)
                }

                is EnvironmentFileDependency -> {
                    add("environment-file" to dependency.name)
                }

                is ProductDependency -> {
                    add("product" to dependency.name)
                }

                is ComponentDependency -> {
                    add("component" to dependency.name)
                }
            }
        }
    }

internal fun renderComponentsJson(session: InspectionSession): String =
    buildJsonObject {
        put("schemaVersion", 1)
        put("target", targetJson(session.target))
        put("documentClass", documentClassJson(session.documentClass))
        put(
            "dependencies",
            buildJsonArray {
                session.dependencies.forEach { dependency -> add(dependencyJson(dependency)) }
            },
        )
    }.toString()

internal fun renderCapabilitiesJson(capabilities: BackendCapabilities): String =
    buildJsonObject {
        put("schemaVersion", 1)
        put("backendName", capabilities.backendName)
        put("backendVersion", capabilities.backendVersion)
        put("available", capabilities.available)
        put(
            "formats",
            JsonArray(TeXFormat.entries.filter { it in capabilities.formats }.map { JsonPrimitive(it.cliName) }),
        )
        put(
            "engines",
            JsonArray(TeXEngine.entries.filter { it in capabilities.engines }.map { JsonPrimitive(it.cliName) }),
        )
        put(
            "queries",
            JsonArray(QueryKind.entries.filter { it in capabilities.queries }.map { JsonPrimitive(it.cliName) }),
        )
        put(
            "features",
            JsonArray(BackendFeature.entries.filter { it in capabilities.features }.map { JsonPrimitive(it.cliName) }),
        )
    }.toString()

internal fun versionTextRows(
    cliVersion: String,
    target: TeXTarget,
    capabilities: BackendCapabilities,
): List<Pair<String, String>> =
    listOf(
        "version" to cliVersion,
        "backend" to capabilities.backendName,
        "backend-version" to capabilities.backendVersion,
        "available" to capabilities.available.toString(),
        "target" to target.format.cliName,
        "engine" to target.engine.cliName,
    )

internal fun renderVersionText(
    cliVersion: String,
    target: TeXTarget,
    capabilities: BackendCapabilities,
): String = formatKeyValues(versionTextRows(cliVersion, target, capabilities))

internal fun renderVersionJson(
    cliVersion: String,
    target: TeXTarget,
    capabilities: BackendCapabilities,
): String =
    buildJsonObject {
        put("schemaVersion", 1)
        put("version", cliVersion)
        put("backend", capabilities.backendName)
        put("backendVersion", capabilities.backendVersion)
        put("available", capabilities.available)
        put("target", target.format.cliName)
        put("engine", target.engine.cliName)
    }.toString()

private fun joinNames(names: List<String>): String =
    if (names.isEmpty()) {
        "<none>"
    } else {
        names.joinToString(", ")
    }

internal fun cacheStatusTextRows(status: CacheStatus): List<Pair<String, String>> =
    listOf(
        "directory" to (status.directory ?: "<unavailable>"),
        "available" to status.available.toString(),
        "entries" to status.entries.toString(),
        "bytes" to cacheByteSizeText(status.bytes),
        "schema" to status.schema.toString(),
    )

internal fun cacheByteSizeText(bytes: Long): String {
    val human = humanByteSize(bytes) ?: return bytes.toString()
    return "$bytes ($human)"
}

internal fun humanByteSize(bytes: Long): String? {
    if (bytes < CACHE_BYTE_SIZE_THRESHOLD) {
        return null
    }
    var value = bytes / CACHE_BYTE_UNIT_STEP
    var unit = 0
    while (value >= CACHE_BYTE_UNIT_STEP && unit < CACHE_BYTE_UNITS.lastIndex) {
        value /= CACHE_BYTE_UNIT_STEP
        unit += 1
    }
    val hundredths = (value * CACHE_BYTE_FRACTION_SCALE + CACHE_BYTE_ROUNDING).toLong()
    val fraction =
        (hundredths % CACHE_BYTE_FRACTION_SCALE_LONG)
            .toString()
            .padStart(CACHE_BYTE_FRACTION_DIGITS, '0')
    return "${hundredths / CACHE_BYTE_FRACTION_SCALE_LONG}.$fraction ${CACHE_BYTE_UNITS[unit]}"
}

private const val CACHE_BYTE_SIZE_THRESHOLD: Long = 10_000L
private const val CACHE_BYTE_UNIT_STEP: Double = 1_000.0
private const val CACHE_BYTE_FRACTION_SCALE: Double = 100.0
private const val CACHE_BYTE_FRACTION_SCALE_LONG: Long = 100L
private const val CACHE_BYTE_ROUNDING: Double = 0.5
private const val CACHE_BYTE_FRACTION_DIGITS: Int = 2
private val CACHE_BYTE_UNITS: List<String> = listOf("KB", "MB", "GB", "TB", "PB")

internal fun cacheActionResultTextRows(
    status: CacheStatus,
    label: String,
    count: Int,
): List<Pair<String, String>> =
    listOf(
        "directory" to (status.directory ?: "<unavailable>"),
        "available" to status.available.toString(),
        label to count.toString(),
    )

internal fun renderCacheStatusJson(status: CacheStatus): String =
    buildJsonObject {
        put("schemaVersion", 1)
        put("action", "status")
        put("directory", status.directory?.let(::JsonPrimitive) ?: JsonNull)
        put("available", status.available)
        put("entries", status.entries)
        put("bytes", status.bytes)
        put("schema", status.schema)
    }.toString()

internal fun renderCacheActionJson(
    action: String,
    status: CacheStatus,
    label: String,
    count: Int,
): String =
    buildJsonObject {
        put("schemaVersion", 1)
        put("action", action)
        put("directory", status.directory?.let(::JsonPrimitive) ?: JsonNull)
        put("available", status.available)
        put(label, count)
    }.toString()

private fun renderJson(
    plans: List<ExecutedPlan>,
    exitCode: ExitCode,
): String =
    buildJsonObject {
        put("schemaVersion", 1)
        put("status", overallStatus(plans))
        put("plans", buildJsonArray { plans.forEach { add(renderJsonPlan(it)) } })
        put("exitCode", exitCode.code)
    }.toString()

private fun overallStatus(plans: List<ExecutedPlan>): String {
    val results = plans.flatMap { it.report.results }
    return when {
        results.any { it is QueryResult.Failure || it.hasFailure } -> "failure"
        results.any { it.hasUnsupportedFact() } -> "partial"
        else -> "success"
    }
}

private fun renderJsonPlan(plan: ExecutedPlan): JsonObject =
    buildJsonObject {
        put("backend", plan.request.backend.cliName)
        put("session", sessionJson(plan.request.session))
        put("results", buildJsonArray { plan.report.results.forEach { add(resultJson(it)) } })
    }

private fun resultJson(result: QueryResult): JsonObject =
    buildJsonObject {
        put("kind", resultKind(result))
        put("query", queryJson(result.query))
        put("status", resultStatus(result))
        appendResultFields(this, result)
    }

private fun appendResultFields(
    builder: kotlinx.serialization.json.JsonObjectBuilder,
    result: QueryResult,
) {
    when (result) {
        is QueryResult.Meaning -> builder.put("value", result.text)
        is QueryResult.Value -> builder.put("value", result.text)
        is QueryResult.Origin -> builder.put("value", originJson(result.origin))
        is QueryResult.Source -> builder.put("value", sourceJson(result.excerpt))
        is QueryResult.Inspect -> appendInspectFields(builder, result)
        is QueryResult.EnvironmentEndpoints -> appendEnvironmentFields(builder, result)
        is QueryResult.PGFKey -> appendPgfFields(builder, result)
        is QueryResult.DefinitionCatalog -> appendCatalogFields(builder, result)
        is QueryResult.ComponentMetadata -> appendMetadataFields(builder, result)
        is QueryResult.Failure -> builder.put("failure", diagnosticJson(result.diagnostic))
    }
}

private fun appendInspectFields(
    builder: kotlinx.serialization.json.JsonObjectBuilder,
    result: QueryResult.Inspect,
) {
    builder.put("meaning", factJson(result.meaning) { JsonPrimitive(it) })
    builder.put("value", factJson(result.value) { JsonPrimitive(it) })
    builder.put("origin", factJson(result.origin) { originJson(it) })
    builder.put("source", factJson(result.source) { sourceJson(it) })
}

private fun appendEnvironmentFields(
    builder: kotlinx.serialization.json.JsonObjectBuilder,
    result: QueryResult.EnvironmentEndpoints,
) {
    builder.put("begin", endpointJson(result.begin))
    builder.put("end", endpointJson(result.end))
}

private fun appendPgfFields(
    builder: kotlinx.serialization.json.JsonObjectBuilder,
    result: QueryResult.PGFKey,
) {
    builder.put("handler", result.handler.toString())
    builder.put("meaning", factJson(result.meaning) { JsonPrimitive(it) })
    builder.put("origin", factJson(result.origin) { originJson(it) })
    builder.put("source", factJson(result.source) { sourceJson(it) })
}

private fun appendCatalogFields(
    builder: kotlinx.serialization.json.JsonObjectBuilder,
    result: QueryResult.DefinitionCatalog,
) {
    builder.put(
        "files",
        buildJsonArray {
            result.files.forEach { file -> add(definitionFileJson(file)) }
        },
    )
}

private fun definitionFileJson(file: QueryResult.DefinitionFile): JsonObject =
    buildJsonObject {
        put("origin", originJson(file.origin))
        put(
            "definitions",
            buildJsonArray {
                file.definitions.forEach { entry -> add(definitionEntryJson(entry)) }
            },
        )
    }

private fun definitionEntryJson(entry: QueryResult.DefinitionEntry): JsonObject =
    buildJsonObject {
        put("controlSequence", entry.controlSequence.toString())
        putNullableString("meaning", entry.meaning)
        put("source", entry.source?.let(::sourceJson) ?: JsonNull)
    }

private fun appendMetadataFields(
    builder: kotlinx.serialization.json.JsonObjectBuilder,
    result: QueryResult.ComponentMetadata,
) {
    builder.put("name", result.query.name)
    builder.put("componentKind", result.query.componentKind.cliName)
    builder.putNullableString("version", result.version)
    builder.putNullableString("date", result.date)
    builder.putNullableString("description", result.description)
    builder.put("file", result.file?.let(::originJson) ?: JsonNull)
}

private fun resultKind(result: QueryResult): String =
    when (result) {
        is QueryResult.Meaning -> "meaning"
        is QueryResult.Value -> "value"
        is QueryResult.Origin -> "origin"
        is QueryResult.Source -> "source"
        is QueryResult.Inspect -> "inspect"
        is QueryResult.EnvironmentEndpoints -> "environment-endpoints"
        is QueryResult.PGFKey -> "pgf-key"
        is QueryResult.DefinitionCatalog -> "definition-catalog"
        is QueryResult.ComponentMetadata -> "component-metadata"
        is QueryResult.Failure -> "failure"
    }

private fun resultStatus(result: QueryResult): String =
    when {
        result is QueryResult.Failure || result.hasFailure -> "failure"
        result.hasUnsupportedFact() -> "partial"
        else -> "success"
    }

internal fun QueryResult.hasUnsupportedFact(): Boolean =
    when (this) {
        is QueryResult.Inspect -> {
            listOf(meaning, value, origin, source).any { it is FactResult.Unsupported }
        }

        is QueryResult.EnvironmentEndpoints -> {
            listOf(begin.meaning, begin.origin, begin.source, end.meaning, end.origin, end.source)
                .any { it is FactResult.Unsupported }
        }

        is QueryResult.PGFKey -> {
            listOf(meaning, origin, source).any { it is FactResult.Unsupported }
        }

        else -> {
            false
        }
    }

private fun endpointJson(endpoint: QueryResult.EnvironmentEndpoint): JsonObject =
    buildJsonObject {
        put("controlSequence", endpoint.controlSequence.toString())
        put("meaning", factJson(endpoint.meaning) { JsonPrimitive(it) })
        put("origin", factJson(endpoint.origin) { originJson(it) })
        put("source", factJson(endpoint.source) { sourceJson(it) })
    }

private fun <T> factJson(
    fact: FactResult<T>,
    valueJson: (T) -> JsonElement,
): JsonObject =
    buildJsonObject {
        when (fact) {
            is FactResult.Success -> {
                put("status", "success")
                put("value", valueJson(fact.value))
            }

            is FactResult.Unsupported -> {
                put("status", "unsupported")
                put("message", fact.message)
            }

            is FactResult.NotApplicable -> {
                put("status", "not-applicable")
                put("message", fact.message)
            }

            is FactResult.Failure -> {
                put("status", "failure")
                put("failure", diagnosticJson(fact.diagnostic))
            }
        }
    }

private fun diagnosticJson(diagnostic: InspectionDiagnostic): JsonObject =
    buildJsonObject {
        put("kind", diagnostic.kind.cliName)
        put("message", diagnostic.message)
        put("exitCode", diagnostic.exitCode?.let(::JsonPrimitive) ?: JsonNull)
    }

private fun originJson(origin: DefinitionOrigin): JsonObject =
    buildJsonObject {
        put("fileName", origin.fileName)
        put("path", origin.path)
    }

private fun sourceJson(excerpt: SourceExcerpt): JsonObject =
    buildJsonObject {
        put("text", excerpt.text)
        val location = excerpt.location
        put(
            "location",
            if (location == null) {
                JsonNull
            } else {
                buildJsonObject {
                    put("file", location.file)
                    put("line", location.line)
                }
            },
        )
    }

private fun sessionJson(session: InspectionSession): JsonObject =
    buildJsonObject {
        put("target", targetJson(session.target))
        put("documentClass", documentClassJson(session.documentClass))
        put(
            "dependencies",
            buildJsonArray {
                session.dependencies.forEach { dependency ->
                    add(dependencyJson(dependency))
                }
            },
        )
        put(
            "contexts",
            buildJsonArray {
                session.contexts.forEach { context -> add(contextJson(context)) }
            },
        )
        put("texOptions", JsonArray(session.texOptions.map(::JsonPrimitive)))
        put("temporaryDirectory", session.temporaryDirectory?.let(::JsonPrimitive) ?: JsonNull)
    }

private fun documentClassJson(documentClass: DocumentClass?): JsonElement =
    if (documentClass == null) {
        JsonNull
    } else {
        buildJsonObject {
            put("name", documentClass.name)
            put("options", JsonArray(documentClass.options.map(::JsonPrimitive)))
        }
    }

private fun targetJson(target: TeXTarget): JsonObject =
    buildJsonObject {
        put("format", target.format.cliName)
        put("engine", target.engine.cliName)
        put("development", (target as? TeXTarget.LaTeX)?.development ?: false)
    }

private fun dependencyJson(dependency: org.islandoftex.cartouche.TeXDependency<*>): JsonObject =
    when (dependency) {
        is PackageDependency -> {
            buildJsonObject {
                put("kind", "package")
                put("name", dependency.name)
                put("options", JsonArray(dependency.options.map(::JsonPrimitive)))
            }
        }

        is InputDependency -> {
            buildJsonObject {
                put("kind", "input")
                put("path", dependency.name)
            }
        }

        is ModuleDependency -> {
            buildJsonObject {
                put("kind", "module")
                put("name", dependency.name)
            }
        }

        is EnvironmentFileDependency -> {
            buildJsonObject {
                put("kind", "environment-file")
                put("name", dependency.name)
            }
        }

        is ProductDependency -> {
            buildJsonObject {
                put("kind", "product")
                put("name", dependency.name)
            }
        }

        is ComponentDependency -> {
            buildJsonObject {
                put("kind", "component")
                put("name", dependency.name)
            }
        }
    }

private fun contextJson(context: InspectionContext<*>): JsonObject =
    buildJsonObject {
        when (context) {
            is InspectionContext.Environment -> {
                put("kind", "environment")
                put("name", context.name)
            }

            is InspectionContext.Before -> {
                put("kind", "before")
                put("code", context.code)
            }

            is InspectionContext.After -> {
                put("kind", "after")
                put("code", context.code)
            }

            is InspectionContext.OtherCode -> {
                put("kind", "other")
                put("code", context.code)
            }

            InspectionContext.Preamble -> {
                put("kind", "preamble")
            }

            InspectionContext.BeforeClass -> {
                put("kind", "before-class")
            }
        }
    }

private fun queryJson(query: Query<*>): JsonObject =
    buildJsonObject {
        put("kind", query.kind.cliName)
        when (query) {
            is Query.Inspect -> {
                put("controlSequence", query.controlSequence.toString())
            }

            is Query.Meaning -> {
                put("controlSequence", query.controlSequence.toString())
            }

            is Query.Value -> {
                put("controlSequence", query.controlSequence.toString())
            }

            is Query.Origin -> {
                put("controlSequence", query.controlSequence.toString())
            }

            is Query.Source -> {
                put("controlSequence", query.controlSequence.toString())
            }

            is Query.EnvironmentEndpoints -> {
                put("environmentName", query.environmentName)
            }

            is Query.PGFKey -> {
                put("path", query.path)
                put("mode", query.mode.cliName)
            }

            is Query.DefinitionCatalog -> {
                put("scope", query.scope.cliName)
                put("visibility", query.visibility.cliName)
                put("detail", query.detail.cliName)
                put(
                    "ignoredCommands",
                    JsonArray(
                        query.ignoredCommands
                            .map { it.toString() }
                            .sorted()
                            .map(::JsonPrimitive),
                    ),
                )
                put("ignoredPatterns", JsonArray(query.ignoredPatterns.map(::JsonPrimitive)))
            }

            is Query.ComponentMetadata -> {
                put("componentKind", query.componentKind.cliName)
                put("name", query.name)
            }
        }
    }

private fun JsonObjectBuilder.putNullableString(
    key: String,
    value: String?,
) {
    put(key, value?.let(::JsonPrimitive) ?: JsonNull)
}
