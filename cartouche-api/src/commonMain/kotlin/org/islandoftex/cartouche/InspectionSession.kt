// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche

/**
 * The complete, immutable description of one inspection session.
 *
 * @property target the target under which queries run.
 * @property documentClass the selected LaTeX document class, when any.
 * @property dependencies the files, packages, modules, environment files,
 *   products, or components loaded before queries.
 * @property contexts the ordered places around inspected control sequences.
 * @property texOptions exact TeX invocation arguments supplied by the caller.
 * @property temporaryDirectory the directory for temporary inspection files.
 */
public data class InspectionSession(
    public val target: TeXTarget,
    public val documentClass: DocumentClass? = null,
    public val dependencies: List<TeXDependency<*>> = emptyList(),
    public val contexts: List<InspectionContext<*>> = emptyList(),
    public val texOptions: List<String> = emptyList(),
    public val temporaryDirectory: String? = null,
) {
    init {
        validateTargetConfiguration()
        texOptions.forEach { option ->
            require(option.isNotBlank()) {
                "A TeX option cannot be blank."
            }
            require(option.none { it == '\u0000' }) {
                "A TeX option cannot contain a null character."
            }
        }
        require(temporaryDirectory == null || temporaryDirectory.isNotBlank()) {
            "The temporary directory cannot be blank."
        }
    }

    private fun validateTargetConfiguration() {
        when (target) {
            is TeXTarget.Plain -> validatePlainConfiguration()
            is TeXTarget.LaTeX -> validateLatexConfiguration()
            is TeXTarget.Context -> validateContextConfiguration()
        }
    }

    private fun validatePlainConfiguration() {
        rejectInvalid(documentClass != null, "A plain TeX session cannot have a document class.")
        rejectInvalid(
            dependencies.any { it is PackageDependency },
            "A plain TeX session cannot load packages.",
        )
        rejectInvalid(
            dependencies.any { dependency -> dependency.isConTeXtDependency },
            "A plain TeX session cannot load ConTeXt dependencies.",
        )
        rejectInvalid(
            contexts.any { it.isLaTeXOnly },
            "A plain TeX session cannot use LaTeX-only contexts.",
        )
    }

    private fun validateLatexConfiguration() {
        rejectInvalid(
            dependencies.any { it is InputDependency },
            "A LaTeX session cannot load plain TeX input files.",
        )
        rejectInvalid(
            dependencies.any { dependency -> dependency.isConTeXtDependency },
            "A LaTeX session cannot load ConTeXt dependencies.",
        )
    }

    private fun validateContextConfiguration() {
        rejectInvalid(documentClass != null, "A ConTeXt session cannot have a document class.")
        rejectInvalid(
            dependencies.any { it is PackageDependency },
            "A ConTeXt session cannot load LaTeX packages.",
        )
        rejectInvalid(
            dependencies.any { it is InputDependency },
            "A ConTeXt session cannot load plain TeX input files.",
        )
        rejectInvalid(
            contexts.any { it.isLaTeXOnly },
            "A ConTeXt session cannot use LaTeX-only contexts.",
        )
    }

    private fun rejectInvalid(
        condition: Boolean,
        message: String,
    ) {
        if (condition) {
            throw InvalidRequestException(message)
        }
    }

    /**
     * Checks that one query is compatible with this session.
     *
     * @param query the query that will be executed.
     * @throws InvalidRequestException when the query does not apply to the
     *   selected target.
     */
    public fun validate(query: Query<*>) {
        if (query is Query.ComponentMetadata) {
            validateComponentMetadata(query)
        }
        if (target !is TeXTarget.LaTeX && query.requiresLaTeX) {
            throw InvalidRequestException(
                "The ${query.kindName} query is available only for LaTeX targets.",
            )
        }
        if (query.requiresSourceCapable && target !is TeXTarget.SourceCapable) {
            throw InvalidRequestException(
                "The ${query.kindName} query requires a source-capable target.",
            )
        }
    }

    private fun validateComponentMetadata(query: Query.ComponentMetadata) {
        val compatible =
            when (target) {
                is TeXTarget.LaTeX -> query.componentKind in LATEX_COMPONENT_KINDS
                is TeXTarget.Context -> query.componentKind in CONTEXT_COMPONENT_KINDS
                is TeXTarget.Plain -> false
            }
        if (!compatible) {
            val requiredTarget =
                when (query.componentKind) {
                    ComponentKind.PACKAGE,
                    ComponentKind.CLASS,
                    -> "LaTeX"

                    ComponentKind.PRODUCT,
                    ComponentKind.COMPONENT,
                    -> "ConTeXt"
                }
            throw InvalidRequestException(
                "The ${query.kindName} query for '${query.componentKind}' requires a $requiredTarget target.",
            )
        }
    }
}

private val InspectionContext<*>.isLaTeXOnly: Boolean
    get() =
        when (this) {
            is InspectionContext.Preamble,
            is InspectionContext.BeforeClass,
            -> true

            else -> false
        }

private val TeXDependency<*>.isConTeXtDependency: Boolean
    get() =
        this is ModuleDependency ||
            this is EnvironmentFileDependency ||
            this is ProductDependency ||
            this is ComponentDependency

private val Query<*>.requiresSourceCapable: Boolean
    get() = this is Query.Origin || this is Query.Source

private val LATEX_COMPONENT_KINDS = setOf(ComponentKind.PACKAGE, ComponentKind.CLASS)
private val CONTEXT_COMPONENT_KINDS = setOf(ComponentKind.PRODUCT, ComponentKind.COMPONENT)
