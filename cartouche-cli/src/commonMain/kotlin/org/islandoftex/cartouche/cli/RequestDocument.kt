// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cli

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import org.islandoftex.cartouche.ComponentDependency
import org.islandoftex.cartouche.ComponentKind
import org.islandoftex.cartouche.ControlSequence
import org.islandoftex.cartouche.DefinitionCatalogDetail
import org.islandoftex.cartouche.DefinitionCatalogScope
import org.islandoftex.cartouche.DefinitionVisibility
import org.islandoftex.cartouche.DocumentClass
import org.islandoftex.cartouche.EnvironmentFileDependency
import org.islandoftex.cartouche.InputDependency
import org.islandoftex.cartouche.InspectionContext
import org.islandoftex.cartouche.InspectionSession
import org.islandoftex.cartouche.ModuleDependency
import org.islandoftex.cartouche.PGFKeyMode
import org.islandoftex.cartouche.PackageDependency
import org.islandoftex.cartouche.ProductDependency
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.TeXDependency
import org.islandoftex.cartouche.TeXEngine
import org.islandoftex.cartouche.TeXTarget

internal class MalformedRequestException(
    override val message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

internal object RequestDocumentCodec {
    const val SCHEMA_VERSION: Int = 1

    fun decode(text: String): List<InspectionRequest> {
        val element =
            try {
                StrictJsonMemberValidator.validate(text)
                Json.parseToJsonElement(text)
            } catch (duplicate: DuplicateJsonMemberException) {
                malformed("The request document contains an ambiguous JSON object: ${duplicate.message}", duplicate)
            } catch (tooDeep: JsonNestingLimitException) {
                malformed("The request document exceeds the supported JSON nesting depth.", tooDeep)
            } catch (failure: SerializationException) {
                malformed("The request document is not valid JSON: ${failure.message}", failure)
            } catch (failure: IllegalArgumentException) {
                malformed("The request document is not valid JSON: ${failure.message}", failure)
            }
        val document = element.asObject("request document")
        document.requireOnlyKeys("request document", setOf("schemaVersion", "plans"))
        val schemaVersion = document.requireInt("schemaVersion", "request document")
        if (schemaVersion != SCHEMA_VERSION) {
            malformed("Unsupported request-document schema version: $schemaVersion.")
        }
        val plans = document.requireArray("plans", "request document")
        if (plans.isEmpty()) {
            malformed("A request document must contain at least one plan.")
        }
        return plans.mapIndexed { index, plan -> parsePlan(plan, index) }
    }

    private fun parsePlan(
        element: JsonElement,
        index: Int,
    ): InspectionRequest {
        val where = "plans[$index]"
        val plan = element.asObject(where)
        plan.requireOnlyKeys(where, setOf("backend", "session", "queries"))
        val backendName = plan.requireString("backend", where)
        val backend =
            BackendChoice.fromCliName(backendName)
                ?: malformed("$where.backend must be 'texdef' or 'engine'.")
        val session = parseSession(plan.requireField("session", where), "$where.session")
        val queryArray = plan.requireArray("queries", where)
        if (queryArray.isEmpty()) {
            malformed("$where.queries must contain at least one query.")
        }
        val queries = queryArray.mapIndexed { queryIndex, query -> parseQuery(query, "$where.queries[$queryIndex]") }
        return try {
            InspectionRequest(backend, session, queries)
        } catch (failure: IllegalArgumentException) {
            malformed("$where contains an invalid inspection: ${failure.message}", failure)
        }
    }

    private fun parseSession(
        element: JsonElement,
        where: String,
    ): InspectionSession {
        val session = element.asObject(where)
        session.requireOnlyKeys(
            where,
            setOf(
                "target",
                "documentClass",
                "dependencies",
                "contexts",
                "texOptions",
                "temporaryDirectory",
            ),
        )
        val target = parseTarget(session.requireField("target", where), "$where.target")
        val documentClass =
            session["documentClass"]?.takeUnless { it is JsonNull }?.let {
                parseDocumentClass(it, "$where.documentClass")
            }
        val dependencies =
            session.optionalArray("dependencies", where).mapIndexed { index, dependency ->
                parseDependency(dependency, "$where.dependencies[$index]")
            }
        val packages = dependencies.filterIsInstance<PackageDependency>().map { it.name }
        if (packages.size != packages.distinct().size) {
            malformed("$where.dependencies selects a package name more than once.")
        }
        val contexts =
            session.optionalArray("contexts", where).mapIndexed { index, context ->
                parseContext(context, "$where.contexts[$index]")
            }
        val texOptions = session.optionalStringArray("texOptions", where)
        val temporaryDirectory = session.optionalString("temporaryDirectory", where)
        return try {
            InspectionSession(
                target = target,
                documentClass = documentClass,
                dependencies = dependencies,
                contexts = contexts,
                texOptions = texOptions,
                temporaryDirectory = temporaryDirectory,
            )
        } catch (failure: IllegalArgumentException) {
            malformed("$where is not a valid inspection session: ${failure.message}", failure)
        }
    }

    private fun parseTarget(
        element: JsonElement,
        where: String,
    ): TeXTarget {
        val target = element.asObject(where)
        target.requireOnlyKeys(where, setOf("format", "engine", "development"))
        val format = target.requireString("format", where)
        val selectedEngine = parseTargetEngine(target.requireString("engine", where), where)
        val development = target.optionalBoolean("development", where, false)
        return when (format) {
            "plain" -> {
                rejectDevelopment(development, where)
                rejectContextEngine(selectedEngine, where)
                TeXTarget.Plain(selectedEngine)
            }

            "latex" -> {
                rejectContextEngine(selectedEngine, where)
                TeXTarget.LaTeX(selectedEngine, development)
            }

            "context" -> {
                rejectDevelopment(development, where)
                requireContextEngine(selectedEngine, where)
                TeXTarget.Context(selectedEngine)
            }

            else -> {
                malformed("$where.format must be 'plain', 'latex', or 'context'.")
            }
        }
    }

    private fun parseTargetEngine(
        engine: String,
        where: String,
    ): TeXEngine =
        when (engine) {
            "pdf" -> TeXEngine.PDF
            "lua" -> TeXEngine.LUA
            "xe" -> TeXEngine.XE
            "luametatex" -> TeXEngine.LUAMETATEX
            else -> malformed("$where.engine must be 'pdf', 'lua', 'xe', or 'luametatex'.")
        }

    private fun rejectDevelopment(
        development: Boolean,
        where: String,
    ) {
        if (development) {
            malformed("$where.development is valid only for LaTeX targets.")
        }
    }

    private fun rejectContextEngine(
        engine: TeXEngine,
        where: String,
    ) {
        if (engine == TeXEngine.LUAMETATEX) {
            malformed("$where.engine 'luametatex' is valid only for ConTeXt targets.")
        }
    }

    private fun requireContextEngine(
        engine: TeXEngine,
        where: String,
    ) {
        if (engine != TeXEngine.LUAMETATEX) {
            malformed("$where.engine must be 'luametatex' for ConTeXt targets.")
        }
    }

    private fun parseDocumentClass(
        element: JsonElement,
        where: String,
    ): DocumentClass {
        val documentClass = element.asObject(where)
        documentClass.requireOnlyKeys(where, setOf("name", "options"))
        val name = documentClass.requireString("name", where)
        val options = documentClass.optionalStringArray("options", where)
        return try {
            DocumentClass(name, options)
        } catch (failure: IllegalArgumentException) {
            malformed("$where is not a valid document class: ${failure.message}", failure)
        }
    }

    private fun parseDependency(
        element: JsonElement,
        where: String,
    ): TeXDependency<*> {
        val dependency = element.asObject(where)
        return when (val kind = dependency.requireString("kind", where)) {
            "package" -> {
                dependency.requireOnlyKeys(where, setOf("kind", "name", "options"))
                try {
                    PackageDependency(
                        name = dependency.requireString("name", where),
                        options = dependency.optionalStringArray("options", where),
                    )
                } catch (failure: IllegalArgumentException) {
                    malformed("$where is not a valid package dependency: ${failure.message}", failure)
                }
            }

            "input" -> {
                dependency.requireOnlyKeys(where, setOf("kind", "path"))
                try {
                    InputDependency(dependency.requireString("path", where))
                } catch (failure: IllegalArgumentException) {
                    malformed("$where is not a valid input dependency: ${failure.message}", failure)
                }
            }

            "module" -> {
                parseNamedDependency(dependency, where, kind, ::ModuleDependency)
            }

            "environment-file" -> {
                parseNamedDependency(dependency, where, kind, ::EnvironmentFileDependency)
            }

            "product" -> {
                parseNamedDependency(dependency, where, kind, ::ProductDependency)
            }

            "component" -> {
                parseNamedDependency(dependency, where, kind, ::ComponentDependency)
            }

            else -> {
                malformed(
                    "$where.kind must be 'package', 'input', 'module', 'environment-file', " +
                        "'product', or 'component', not '$kind'.",
                )
            }
        }
    }

    private fun parseNamedDependency(
        dependency: JsonObject,
        where: String,
        kind: String,
        factory: (String) -> TeXDependency<*>,
    ): TeXDependency<*> {
        dependency.requireOnlyKeys(where, setOf("kind", "name"))
        return try {
            factory(dependency.requireString("name", where))
        } catch (failure: IllegalArgumentException) {
            malformed("$where is not a valid $kind dependency: ${failure.message}", failure)
        }
    }

    private fun parseContext(
        element: JsonElement,
        where: String,
    ): InspectionContext<*> {
        val context = element.asObject(where)
        val kind = context.requireString("kind", where)
        return try {
            when (kind) {
                "environment" -> {
                    context.requireOnlyKeys(where, setOf("kind", "name"))
                    InspectionContext.Environment(context.requireString("name", where))
                }

                "before" -> {
                    context.requireOnlyKeys(where, setOf("kind", "code"))
                    InspectionContext.Before(context.requireString("code", where))
                }

                "after" -> {
                    context.requireOnlyKeys(where, setOf("kind", "code"))
                    InspectionContext.After(context.requireString("code", where))
                }

                "other" -> {
                    context.requireOnlyKeys(where, setOf("kind", "code"))
                    InspectionContext.OtherCode(context.requireString("code", where))
                }

                "preamble" -> {
                    context.requireOnlyKeys(where, setOf("kind"))
                    InspectionContext.Preamble
                }

                "before-class" -> {
                    context.requireOnlyKeys(where, setOf("kind"))
                    InspectionContext.BeforeClass
                }

                else -> {
                    malformed("$where.kind is not a supported context kind: '$kind'.")
                }
            }
        } catch (failure: IllegalArgumentException) {
            malformed("$where is not a valid inspection context: ${failure.message}", failure)
        }
    }

    private fun parseQuery(
        element: JsonElement,
        where: String,
    ): Query<*> {
        val query = element.asObject(where)
        val kind = query.requireString("kind", where)
        return try {
            when (kind) {
                "inspect" -> parseControlSequenceQuery(query, where) { Query.Inspect(it) }
                "meaning" -> parseControlSequenceQuery(query, where) { Query.Meaning(it) }
                "value" -> parseControlSequenceQuery(query, where) { Query.Value(it) }
                "origin" -> parseControlSequenceQuery(query, where) { Query.Origin(it) }
                "source" -> parseControlSequenceQuery(query, where) { Query.Source(it) }
                "environment-endpoints" -> parseEnvironmentQuery(query, where)
                "pgf-key" -> parsePgfQuery(query, where)
                "definition-catalog" -> parseDefinitionCatalog(query, where)
                "component-metadata" -> parseMetadataQuery(query, where)
                else -> malformed("$where.kind is not a supported query kind: '$kind'.")
            }
        } catch (failure: IllegalArgumentException) {
            malformed("$where is not a valid query: ${failure.message}", failure)
        }
    }

    private fun parseControlSequenceQuery(
        query: JsonObject,
        where: String,
        factory: (ControlSequence) -> Query<*>,
    ): Query<*> {
        query.requireOnlyKeys(where, setOf("kind", "controlSequence"))
        return factory(ControlSequence(query.requireString("controlSequence", where)))
    }

    private fun parseEnvironmentQuery(
        query: JsonObject,
        where: String,
    ): Query<*> {
        query.requireOnlyKeys(where, setOf("kind", "environmentName"))
        return Query.EnvironmentEndpoints(query.requireString("environmentName", where))
    }

    private fun parsePgfQuery(
        query: JsonObject,
        where: String,
    ): Query<*> {
        query.requireOnlyKeys(where, setOf("kind", "path", "mode"))
        val mode =
            when (val value = query.optionalString("mode", where) ?: "common") {
                "common" -> PGFKeyMode.COMMON
                "exact" -> PGFKeyMode.EXACT
                else -> malformed("$where.mode must be 'common' or 'exact'.")
            }
        return Query.PGFKey(query.requireString("path", where), mode)
    }

    private fun parseMetadataQuery(
        query: JsonObject,
        where: String,
    ): Query<*> {
        query.requireOnlyKeys(where, setOf("kind", "componentKind", "name"))
        val componentKind =
            when (val value = query.requireString("componentKind", where)) {
                "package" -> {
                    ComponentKind.PACKAGE
                }

                "class" -> {
                    ComponentKind.CLASS
                }

                "product" -> {
                    ComponentKind.PRODUCT
                }

                "component" -> {
                    ComponentKind.COMPONENT
                }

                else -> {
                    malformed(
                        "$where.componentKind must be 'package', 'class', 'product', or 'component'.",
                    )
                }
            }
        return Query.ComponentMetadata(query.requireString("name", where), componentKind)
    }

    private fun parseDefinitionCatalog(
        query: JsonObject,
        where: String,
    ): Query.DefinitionCatalog {
        query.requireOnlyKeys(
            where,
            setOf(
                "kind",
                "scope",
                "visibility",
                "detail",
                "ignoredCommands",
                "ignoredPatterns",
            ),
        )
        val scope =
            when (val value = query.optionalString("scope", where) ?: "selected-components") {
                "selected-components" -> DefinitionCatalogScope.SELECTED_COMPONENTS
                "session" -> DefinitionCatalogScope.SESSION
                else -> malformed("$where.scope must be 'selected-components' or 'session'.")
            }
        val visibility =
            when (val value = query.optionalString("visibility", where) ?: "user") {
                "user" -> DefinitionVisibility.USER_LEVEL
                "complete" -> DefinitionVisibility.COMPLETE
                else -> malformed("$where.visibility must be 'user' or 'complete'.")
            }
        val detail =
            when (val value = query.optionalString("detail", where) ?: "meanings") {
                "names" -> DefinitionCatalogDetail.NAMES
                "meanings" -> DefinitionCatalogDetail.MEANINGS
                "full" -> DefinitionCatalogDetail.FULL
                else -> malformed("$where.detail must be 'names', 'meanings', or 'full'.")
            }
        val ignoredCommands =
            query.optionalStringArray("ignoredCommands", where).map { ControlSequence(it) }.toSet()
        val ignoredPatterns = query.optionalStringArray("ignoredPatterns", where)
        return Query.DefinitionCatalog(
            scope = scope,
            visibility = visibility,
            detail = detail,
            ignoredCommands = ignoredCommands,
            ignoredPatterns = ignoredPatterns,
        )
    }

    private fun malformed(
        message: String,
        cause: Throwable? = null,
    ): Nothing = throw MalformedRequestException(message, cause)
}

private fun malformedRequest(
    message: String,
    cause: Throwable? = null,
): Nothing = throw MalformedRequestException(message, cause)

private fun JsonElement.asObject(where: String): JsonObject =
    this as? JsonObject
        ?: malformedRequest("$where must be a JSON object.")

private fun JsonObject.requireField(
    key: String,
    where: String,
): JsonElement = this[key] ?: malformedRequest("$where is missing required field '$key'.")

private fun JsonObject.requireOnlyKeys(
    where: String,
    allowed: Set<String>,
) {
    val unknown = keys.filterNot { it in allowed }.sorted()
    if (unknown.isNotEmpty()) {
        malformedRequest("$where contains unknown field(s): ${unknown.joinToString(", ")}.")
    }
}

private fun JsonObject.requireString(
    key: String,
    where: String,
): String {
    val primitive =
        requireField(key, where) as? JsonPrimitive
            ?: malformedRequest("$where.$key must be a string.")
    return primitive.stringContentOrNull(where, key)
        ?: malformedRequest("$where.$key must be a string.")
}

private fun JsonPrimitive.stringContentOrNull(
    where: String,
    key: String,
): String? = if (isString) content else malformedRequest("$where.$key must be a string.")

private fun JsonObject.optionalString(
    key: String,
    where: String,
): String? {
    val raw = this[key]
    if (raw == null || raw is JsonNull) return null
    val primitive = raw as? JsonPrimitive ?: malformedRequest("$where.$key must be a string or null.")
    return primitive.stringContentOrNull(where, key)
        ?: malformedRequest("$where.$key must be a string or null.")
}

private fun JsonObject.requireInt(
    key: String,
    where: String,
): Int {
    val primitive =
        requireField(key, where) as? JsonPrimitive
            ?: malformedRequest("$where.$key must be an integer.")
    if (primitive.isString) malformedRequest("$where.$key must be an integer.")
    return primitive.intOrNull ?: malformedRequest("$where.$key must be an integer.")
}

private fun JsonObject.optionalBoolean(
    key: String,
    where: String,
    default: Boolean,
): Boolean {
    val raw = this[key] ?: return default
    val primitive = raw as? JsonPrimitive ?: malformedRequest("$where.$key must be a boolean.")
    if (primitive.isString) malformedRequest("$where.$key must be a boolean.")
    return primitive.booleanOrNull ?: malformedRequest("$where.$key must be a boolean.")
}

private fun JsonObject.requireArray(
    key: String,
    where: String,
): JsonArray {
    val value = requireField(key, where)
    return value as? JsonArray ?: malformedRequest("$where.$key must be an array.")
}

private fun JsonObject.optionalArray(
    key: String,
    where: String,
): List<JsonElement> {
    val raw = this[key] ?: return emptyList()
    return raw as? JsonArray ?: malformedRequest("$where.$key must be an array.")
}

private fun JsonObject.optionalStringArray(
    key: String,
    where: String,
): List<String> =
    optionalArray(key, where).mapIndexed { index, element ->
        val primitive = element as? JsonPrimitive ?: malformedRequest("$where.$key[$index] must be a string.")
        primitive.stringContentOrNull(where, "$key[$index]")
            ?: malformedRequest("$where.$key[$index] must be a string.")
    }
