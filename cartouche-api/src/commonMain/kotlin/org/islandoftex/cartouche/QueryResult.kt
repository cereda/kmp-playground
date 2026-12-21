// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche

/**
 * The file where a control sequence was first defined.
 *
 * @property fileName the file's name without its directory.
 * @property path the file's resolved path.
 */
public data class DefinitionOrigin(
    public val fileName: String,
    public val path: String,
) {
    init {
        require(fileName.isNotBlank()) {
            "A definition origin's file name cannot be blank."
        }
        require(path.isNotBlank()) {
            "A definition origin's path cannot be blank."
        }
    }
}

/**
 * A source file and line containing a definition.
 *
 * @property file the source file's path.
 * @property line the line's positive number.
 */
public data class SourceLocation(
    public val file: String,
    public val line: Int,
) {
    init {
        require(file.isNotBlank()) {
            "A source location's file cannot be blank."
        }
        require(line > 0) {
            "A source location's line must be positive."
        }
    }
}

/**
 * The original source excerpt that defines a control sequence.
 *
 * @property text the source text.
 * @property location the excerpt's location, when the backend can recover it.
 */
public data class SourceExcerpt(
    public val text: String,
    public val location: SourceLocation? = null,
)

/** The kinds of failure an inspection backend can report. */
public enum class InspectionFailureKind {
    /** The generated TeX document did not compile. */
    COMPILE_ERROR,

    /** The backend failed or rejected its arguments. */
    TOOL_ERROR,

    /** The requested information was not present in the answer. */
    NOT_FOUND,

    /** The answer did not have the shape Cartouche understands. */
    MALFORMED_OUTPUT,

    /** One or more assets required by the inspection were unavailable. */
    MISSING_ASSET,

    /** The selected backend does not support the requested capability. */
    UNSUPPORTED,
}

/**
 * A diagnostic explaining why an inspection did not succeed.
 *
 * @property kind the failure's kind.
 * @property message the diagnostic's text.
 * @property exitCode the backend's exit code, when it reported one.
 */
public data class InspectionDiagnostic(
    public val kind: InspectionFailureKind,
    public val message: String,
    public val exitCode: Int?,
)

/** One fact within a composite query result. */
public sealed interface FactResult<out T> {
    /**
     * A successfully obtained fact.
     *
     * @property value the obtained value.
     */
    public data class Success<out T>(
        public val value: T,
    ) : FactResult<T>

    /**
     * A fact the selected backend deliberately does not provide.
     *
     * @property message the explanation of the unsupported capability.
     */
    public data class Unsupported(
        public val message: String,
    ) : FactResult<Nothing>

    /**
     * A fact that does not apply to the inspected control sequence.
     *
     * @property message the explanation of why the fact is not applicable.
     */
    public data class NotApplicable(
        public val message: String,
    ) : FactResult<Nothing>

    /**
     * A fact that could not be obtained.
     *
     * @property diagnostic the actual failure's diagnostic.
     */
    public data class Failure(
        public val diagnostic: InspectionDiagnostic,
    ) : FactResult<Nothing>
}

/**
 * The typed answer to one query.
 *
 * Backend failures are values in this hierarchy, not exceptions. Only a
 * failure of the process boundary itself escapes as an exception.
 */
public sealed interface QueryResult {
    /** The query that produced this answer. */
    public val query: Query<*>

    /** Whether this answer contains an actual fact failure. */
    public val hasFailure: Boolean

    /**
     * A control sequence's TeX meaning.
     *
     * @property query the answered query.
     * @property text the meaning as TeX printed it.
     */
    public data class Meaning(
        override val query: Query.Meaning,
        public val text: String,
    ) : QueryResult {
        override val hasFailure: Boolean = false
    }

    /**
     * A control sequence's TeX value.
     *
     * @property query the answered query.
     * @property text the value as TeX printed it.
     */
    public data class Value(
        override val query: Query.Value,
        public val text: String,
    ) : QueryResult {
        override val hasFailure: Boolean = false
    }

    /**
     * The file where a control sequence was first defined.
     *
     * @property query the answered query.
     * @property origin the defining file.
     */
    public data class Origin(
        override val query: Query.Origin,
        public val origin: DefinitionOrigin,
    ) : QueryResult {
        override val hasFailure: Boolean = false
    }

    /**
     * The source excerpt defining a control sequence.
     *
     * @property query the answered query.
     * @property excerpt the defining source excerpt.
     */
    public data class Source(
        override val query: Query.Source,
        public val excerpt: SourceExcerpt,
    ) : QueryResult {
        override val hasFailure: Boolean = false
    }

    /**
     * All applicable facts about one control sequence.
     *
     * @property query the answered query.
     * @property meaning the control sequence's meaning.
     * @property value the control sequence's value.
     * @property origin the control sequence's defining file.
     * @property source the control sequence's defining source excerpt.
     */
    public data class Inspect(
        override val query: Query.Inspect,
        public val meaning: FactResult<String>,
        public val value: FactResult<String>,
        public val origin: FactResult<DefinitionOrigin>,
        public val source: FactResult<SourceExcerpt>,
    ) : QueryResult {
        override val hasFailure: Boolean =
            listOf(meaning, value, origin, source).any { it is FactResult.Failure }
    }

    /**
     * One endpoint of an environment.
     *
     * @property controlSequence the endpoint's control sequence.
     * @property meaning the endpoint's TeX meaning.
     * @property origin the endpoint's defining file.
     * @property source the endpoint's defining source excerpt.
     */
    public data class EnvironmentEndpoint(
        public val controlSequence: ControlSequence,
        public val meaning: FactResult<String>,
        public val origin: FactResult<DefinitionOrigin>,
        public val source: FactResult<SourceExcerpt>,
    ) {
        /** Whether this endpoint contains an actual fact failure. */
        public val hasFailure: Boolean =
            listOf(meaning, origin, source).any { it is FactResult.Failure }
    }

    /**
     * The begin and end endpoints of an environment.
     *
     * @property query the answered query.
     * @property begin the environment's begin endpoint.
     * @property end the environment's end endpoint.
     */
    public data class EnvironmentEndpoints(
        override val query: Query.EnvironmentEndpoints,
        public val begin: EnvironmentEndpoint,
        public val end: EnvironmentEndpoint,
    ) : QueryResult {
        override val hasFailure: Boolean = begin.hasFailure || end.hasFailure
    }

    /**
     * The handler implementing a PGF key path.
     *
     * @property query the answered query.
     * @property handler the implementing control sequence.
     * @property meaning the handler's TeX meaning.
     * @property origin the handler's defining file.
     * @property source the handler's defining source excerpt.
     */
    public data class PGFKey(
        override val query: Query.PGFKey,
        public val handler: ControlSequence,
        public val meaning: FactResult<String>,
        public val origin: FactResult<DefinitionOrigin>,
        public val source: FactResult<SourceExcerpt>,
    ) : QueryResult {
        override val hasFailure: Boolean =
            listOf(meaning, origin, source).any { it is FactResult.Failure }
    }

    /**
     * One definition in a catalog.
     *
     * @property controlSequence the defined control sequence.
     * @property meaning the definition's TeX meaning, when requested.
     * @property source the definition's source excerpt, when requested and available.
     */
    public data class DefinitionEntry(
        public val controlSequence: ControlSequence,
        public val meaning: String?,
        public val source: SourceExcerpt?,
    )

    /**
     * Definitions attributed to one source file.
     *
     * @property origin the source file.
     * @property definitions the definitions attributed to the file.
     */
    public data class DefinitionFile(
        public val origin: DefinitionOrigin,
        public val definitions: List<DefinitionEntry>,
    )

    /**
     * A catalog of definitions.
     *
     * @property query the answered query.
     * @property files the catalog's source files and their definitions.
     */
    public data class DefinitionCatalog(
        override val query: Query.DefinitionCatalog,
        public val files: List<DefinitionFile>,
    ) : QueryResult {
        override val hasFailure: Boolean = false
    }

    /**
     * Metadata about a package or document class.
     *
     * Every fact is independently optional. A `null` fact means that the
     * backend did not establish it; it does not make the query fail.
     *
     * @property query the answered query.
     * @property version the component's version, when reported.
     * @property date the component's release date, when reported.
     * @property description the component's description, when reported.
     * @property file the component's defining file, when reported.
     */
    public data class ComponentMetadata(
        override val query: Query.ComponentMetadata,
        public val version: String?,
        public val date: String?,
        public val description: String?,
        public val file: DefinitionOrigin?,
    ) : QueryResult {
        override val hasFailure: Boolean = false
    }

    /**
     * A query that could not be completed.
     *
     * A whole query that the selected backend cannot represent uses this type
     * with an `UNSUPPORTED` diagnostic. Unlike an unsupported fact inside a
     * composite result, it contributes to [hasFailure].
     *
     * @property query the failed query.
     * @property diagnostic the failure's diagnostic.
     */
    public data class Failure(
        override val query: Query<*>,
        public val diagnostic: InspectionDiagnostic,
    ) : QueryResult {
        override val hasFailure: Boolean = true
    }
}
