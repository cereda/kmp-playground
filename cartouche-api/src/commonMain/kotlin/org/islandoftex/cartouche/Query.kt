// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche

/** The kind of information requested by a [Query]. */
public enum class QueryKind {
    /** All applicable facts about one control sequence. */
    INSPECT,

    /** A control sequence's TeX meaning. */
    MEANING,

    /** A control sequence's TeX value. */
    VALUE,

    /** The file where a control sequence was first defined. */
    ORIGIN,

    /** The original source excerpt defining a control sequence. */
    SOURCE,

    /** The begin and end endpoints of an environment. */
    ENVIRONMENT_ENDPOINTS,

    /** The handler implementing a PGF key path. */
    PGF_KEY,

    /** A catalog of definitions. */
    DEFINITION_CATALOG,

    /** Metadata about a package, document class, product, or component. */
    COMPONENT_METADATA,
}

/** The scope from which a definition catalog is collected. */
public enum class DefinitionCatalogScope {
    /** Definitions attributed to the selected class and packages. */
    SELECTED_COMPONENTS,

    /** Definitions observed throughout the inspection session. */
    SESSION,
}

/** The visibility levels included in a definition catalog. */
public enum class DefinitionVisibility {
    /** Conventional user-level names; names containing `@` are excluded. */
    USER_LEVEL,

    /** Every discovered name, including conventional internals. */
    COMPLETE,
}

/** The amount of information included for each catalog definition. */
public enum class DefinitionCatalogDetail {
    /** Names only. */
    NAMES,

    /** Names and their TeX meanings. */
    MEANINGS,

    /** Names, meanings, and source excerpts when available. */
    FULL,
}

/** The way a PGF key path is mapped to its handler. */
public enum class PGFKeyMode {
    /** Apply PGF's conventional common-handler prefix. */
    COMMON,

    /** Treat the path as the complete handler suffix after PGF's `pgfk@` prefix. */
    EXACT,
}

/** The kind of TeX component whose metadata is requested. */
public enum class ComponentKind {
    /** A LaTeX package. */
    PACKAGE,

    /** A LaTeX document class. */
    CLASS,

    /** A ConTeXt product file. */
    PRODUCT,

    /** A ConTeXt component file. */
    COMPONENT,
}

/**
 * One information request within an [InspectionSession].
 *
 * The target requirement `T` constrains which target-scoped scopes accept the
 * query. Queries valid for every target use [TeXTarget]; origin and source
 * queries use [TeXTarget.SourceCapable]; LaTeX-only queries use
 * [TeXTarget.LaTeX].
 */
public sealed interface Query<in T : TeXTarget> {
    /** The query's stable kind. */
    public val kind: QueryKind

    /** Whether the query requires a LaTeX target. */
    public val requiresLaTeX: Boolean

    /** A human-readable name used in diagnostics. */
    public val kindName: String

    /**
     * Requests all applicable facts about a control sequence.
     *
     * @property controlSequence the inspected control sequence.
     */
    public data class Inspect(
        public val controlSequence: ControlSequence,
    ) : Query<TeXTarget> {
        override val kind: QueryKind = QueryKind.INSPECT
        override val requiresLaTeX: Boolean = false
        override val kindName: String = "inspect"
    }

    /**
     * Requests a control sequence's TeX meaning.
     *
     * @property controlSequence the inspected control sequence.
     */
    public data class Meaning(
        public val controlSequence: ControlSequence,
    ) : Query<TeXTarget> {
        override val kind: QueryKind = QueryKind.MEANING
        override val requiresLaTeX: Boolean = false
        override val kindName: String = "meaning"
    }

    /**
     * Requests a control sequence's TeX value.
     *
     * @property controlSequence the inspected control sequence.
     */
    public data class Value(
        public val controlSequence: ControlSequence,
    ) : Query<TeXTarget> {
        override val kind: QueryKind = QueryKind.VALUE
        override val requiresLaTeX: Boolean = false
        override val kindName: String = "value"
    }

    /**
     * Requests the file where a control sequence was first defined.
     *
     * @property controlSequence the inspected control sequence.
     */
    public data class Origin(
        public val controlSequence: ControlSequence,
    ) : Query<TeXTarget.SourceCapable> {
        override val kind: QueryKind = QueryKind.ORIGIN
        override val requiresLaTeX: Boolean = false
        override val kindName: String = "origin"
    }

    /**
     * Requests the source excerpt defining a control sequence.
     *
     * @property controlSequence the inspected control sequence.
     */
    public data class Source(
        public val controlSequence: ControlSequence,
    ) : Query<TeXTarget.SourceCapable> {
        override val kind: QueryKind = QueryKind.SOURCE
        override val requiresLaTeX: Boolean = false
        override val kindName: String = "source"
    }

    /**
     * Requests both endpoints of an environment.
     *
     * @property environmentName the environment's name.
     */
    public data class EnvironmentEndpoints(
        public val environmentName: String,
    ) : Query<TeXTarget> {
        init {
            DomainValidation.requireName(
                environmentName,
                "environment endpoint query's name",
            )
        }

        override val kind: QueryKind = QueryKind.ENVIRONMENT_ENDPOINTS
        override val requiresLaTeX: Boolean = false
        override val kindName: String = "environment endpoints"
    }

    /**
     * Requests the handler implementing a PGF key path.
     *
     * @property path the PGF key path.
     * @property mode the handler-resolution mode.
     */
    public data class PGFKey(
        public val path: String,
        public val mode: PGFKeyMode = PGFKeyMode.COMMON,
    ) : Query<TeXTarget.LaTeX> {
        init {
            require(path.isNotBlank()) {
                "A PGF key path cannot be blank."
            }
            require(path.none { it.isISOControl() }) {
                "A PGF key path cannot contain control characters."
            }
        }

        override val kind: QueryKind = QueryKind.PGF_KEY
        override val requiresLaTeX: Boolean = true
        override val kindName: String = "PGF key"
    }

    /**
     * Requests a catalog of definitions.
     *
     * @property scope the source scope of the catalog.
     * @property visibility the included visibility levels.
     * @property detail the information included for each definition.
     * @property ignoredCommands exact control-sequence names to omit.
     * @property ignoredPatterns regular expressions matching names to omit.
     */
    public data class DefinitionCatalog(
        public val scope: DefinitionCatalogScope = DefinitionCatalogScope.SELECTED_COMPONENTS,
        public val visibility: DefinitionVisibility = DefinitionVisibility.USER_LEVEL,
        public val detail: DefinitionCatalogDetail = DefinitionCatalogDetail.MEANINGS,
        public val ignoredCommands: Set<ControlSequence> = emptySet(),
        public val ignoredPatterns: List<String> = emptyList(),
    ) : Query<TeXTarget> {
        init {
            ignoredPatterns.forEach { pattern ->
                require(pattern.isNotBlank()) {
                    "A definition-catalog ignore pattern cannot be blank."
                }
                try {
                    Regex(pattern)
                } catch (_: IllegalArgumentException) {
                    throw InvalidRequestException(
                        "The definition-catalog ignore pattern is invalid: '$pattern'.",
                    )
                }
            }
        }

        override val kind: QueryKind = QueryKind.DEFINITION_CATALOG
        override val requiresLaTeX: Boolean = false
        override val kindName: String = "definition catalog"
    }

    /**
     * Requests metadata about a package, document class, product, or
     * component.
     *
     * @property name the component's name.
     * @property componentKind the kind of component.
     */
    public data class ComponentMetadata(
        public val name: String,
        public val componentKind: ComponentKind,
    ) : Query<TeXTarget> {
        init {
            DomainValidation.requireName(name, "component metadata query's name")
        }

        override val kind: QueryKind = QueryKind.COMPONENT_METADATA
        override val requiresLaTeX: Boolean = false
        override val kindName: String = "component metadata"
    }
}
