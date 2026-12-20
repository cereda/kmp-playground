// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche

import org.islandoftex.cartouche.spi.InspectionBackend
import org.islandoftex.cartouche.texdef.TexdefBackend

/**
 * Builds and runs one Cartouche DSL query over the selected backend.
 *
 * @param backend the backend that executes the queries.
 * @param block the target-scoped query description.
 * @return the ordered query report.
 * @throws InvalidRequestException when no target is selected, more
 *   than one target is selected, or the query is otherwise invalid.
 * @throws ProcessUnavailableException when the backend command cannot be
 *   launched.
 * @throws ProcessException when the process boundary itself fails.
 */
public fun cartoucheWithBackend(
    backend: InspectionBackend,
    block: CartoucheDslScope.() -> Unit,
): QueryReport {
    val scope = CartoucheDslScopeImpl(DslState())
    scope.block()
    val state = scope.state
    val session = state.buildSession()
    state.queries.forEach(session::validate)
    return QueryReport(
        session = session,
        results = state.queries.map { backend.execute(session, it) },
    )
}

/**
 * Builds and runs one Cartouche DSL query over the transitional `texdef`
 * backend.
 *
 * @param runner the process boundary used by the transitional backend.
 * @param block the target-scoped query description.
 * @return the ordered query report.
 * @throws InvalidRequestException when no target is selected, more
 *   than one target is selected, or the query is otherwise invalid.
 * @throws ProcessUnavailableException when the backend command cannot be
 *   launched.
 * @throws ProcessException when the process boundary itself fails.
 */
public fun cartouche(
    runner: ProcessRunner = RheaProcessRunner(),
    block: CartoucheDslScope.() -> Unit,
): QueryReport = cartoucheWithBackend(TexdefBackend(runner), block)

/** The façade's outer DSL receiver. */
internal class CartoucheDslScopeImpl(
    internal val state: DslState,
) : CartoucheDslScope {
    override fun plainTeX(
        engine: TeXEngine,
        block: PlainTeXScope.() -> Unit,
    ) {
        state.selectTarget(TeXTarget.Plain(engine))
        PlainTeXScopeImpl(state).block()
    }

    override fun latex(
        engine: TeXEngine,
        development: Boolean,
        block: LaTeXScope.() -> Unit,
    ) {
        state.selectTarget(TeXTarget.LaTeX(engine, development))
        LaTeXScopeImpl(state).block()
    }

    override fun context(
        engine: TeXEngine,
        block: ContextScope.() -> Unit,
    ) {
        state.selectTarget(TeXTarget.Context(engine))
        ContextScopeImpl(state).block()
    }
}

/** The plain-TeX DSL receiver implementation. */
@Suppress("TooManyFunctions")
internal class PlainTeXScopeImpl(
    private val state: DslState,
) : PlainTeXScope {
    override fun input(name: String) {
        state.addDependency(InputDependency(name))
    }

    override fun environment(name: String) {
        state.addContext(InspectionContext.Environment(name))
    }

    override fun before(code: String) {
        state.addContext(InspectionContext.Before(code))
    }

    override fun after(code: String) {
        state.addContext(InspectionContext.After(code))
    }

    override fun otherCode(code: String) {
        state.addContext(InspectionContext.OtherCode(code))
    }

    override fun texOption(option: String) {
        state.addTexOption(option)
    }

    override fun temporaryDirectory(directory: String) {
        state.temporaryDirectory = directory
    }

    override fun inspect(controlSequence: ControlSequence) {
        state.addQuery(Query.Inspect(controlSequence))
    }

    override fun inspect(name: String) {
        inspect(ControlSequence(name))
    }

    override fun meaning(controlSequence: ControlSequence) {
        state.addQuery(Query.Meaning(controlSequence))
    }

    override fun meaning(name: String) {
        meaning(ControlSequence(name))
    }

    override fun value(controlSequence: ControlSequence) {
        state.addQuery(Query.Value(controlSequence))
    }

    override fun value(name: String) {
        value(ControlSequence(name))
    }

    override fun origin(controlSequence: ControlSequence) {
        state.addQuery(Query.Origin(controlSequence))
    }

    override fun origin(name: String) {
        origin(ControlSequence(name))
    }

    override fun source(controlSequence: ControlSequence) {
        state.addQuery(Query.Source(controlSequence))
    }

    override fun source(name: String) {
        source(ControlSequence(name))
    }

    override fun environmentEndpoints(name: String) {
        state.addQuery(Query.EnvironmentEndpoints(name))
    }

    override fun definitions(
        scope: DefinitionCatalogScope,
        visibility: DefinitionVisibility,
        detail: DefinitionCatalogDetail,
        ignoredCommands: Set<ControlSequence>,
        ignoredPatterns: List<String>,
    ) {
        state.addQuery(
            Query.DefinitionCatalog(
                scope = scope,
                visibility = visibility,
                detail = detail,
                ignoredCommands = ignoredCommands,
                ignoredPatterns = ignoredPatterns,
            ),
        )
    }
}

/** The LaTeX DSL receiver implementation. */
@Suppress("TooManyFunctions")
internal class LaTeXScopeImpl(
    private val state: DslState,
) : LaTeXScope {
    override fun documentClass(
        name: String,
        vararg options: String,
    ) {
        state.addDocumentClass(DocumentClass(name, options.toList()))
    }

    override fun usePackage(
        name: String,
        vararg options: String,
    ) {
        state.addDependency(PackageDependency(name, options.toList()))
    }

    override fun environment(name: String) {
        state.addContext(InspectionContext.Environment(name))
    }

    override fun before(code: String) {
        state.addContext(InspectionContext.Before(code))
    }

    override fun after(code: String) {
        state.addContext(InspectionContext.After(code))
    }

    override fun otherCode(code: String) {
        state.addContext(InspectionContext.OtherCode(code))
    }

    override fun preamble() {
        state.addContext(InspectionContext.Preamble)
    }

    override fun beforeClass() {
        state.addContext(InspectionContext.BeforeClass)
    }

    override fun texOption(option: String) {
        state.addTexOption(option)
    }

    override fun temporaryDirectory(directory: String) {
        state.temporaryDirectory = directory
    }

    override fun inspect(controlSequence: ControlSequence) {
        state.addQuery(Query.Inspect(controlSequence))
    }

    override fun inspect(name: String) {
        inspect(ControlSequence(name))
    }

    override fun meaning(controlSequence: ControlSequence) {
        state.addQuery(Query.Meaning(controlSequence))
    }

    override fun meaning(name: String) {
        meaning(ControlSequence(name))
    }

    override fun value(controlSequence: ControlSequence) {
        state.addQuery(Query.Value(controlSequence))
    }

    override fun value(name: String) {
        value(ControlSequence(name))
    }

    override fun origin(controlSequence: ControlSequence) {
        state.addQuery(Query.Origin(controlSequence))
    }

    override fun origin(name: String) {
        origin(ControlSequence(name))
    }

    override fun source(controlSequence: ControlSequence) {
        state.addQuery(Query.Source(controlSequence))
    }

    override fun source(name: String) {
        source(ControlSequence(name))
    }

    override fun environmentEndpoints(name: String) {
        state.addQuery(Query.EnvironmentEndpoints(name))
    }

    override fun pgfKey(
        path: String,
        mode: PGFKeyMode,
    ) {
        state.addQuery(Query.PGFKey(path, mode))
    }

    override fun definitions(
        scope: DefinitionCatalogScope,
        visibility: DefinitionVisibility,
        detail: DefinitionCatalogDetail,
        ignoredCommands: Set<ControlSequence>,
        ignoredPatterns: List<String>,
    ) {
        state.addQuery(
            Query.DefinitionCatalog(
                scope = scope,
                visibility = visibility,
                detail = detail,
                ignoredCommands = ignoredCommands,
                ignoredPatterns = ignoredPatterns,
            ),
        )
    }

    override fun componentMetadata(
        name: String,
        componentKind: ComponentKind,
    ) {
        state.addQuery(Query.ComponentMetadata(name, componentKind))
    }
}

/** The ConTeXt DSL receiver implementation. */
@Suppress("TooManyFunctions")
internal class ContextScopeImpl(
    private val state: DslState,
) : ContextScope {
    override fun module(name: String) {
        state.addDependency(ModuleDependency(name))
    }

    override fun environmentFile(name: String) {
        state.addDependency(EnvironmentFileDependency(name))
    }

    override fun product(name: String) {
        state.addDependency(ProductDependency(name))
    }

    override fun component(name: String) {
        state.addDependency(ComponentDependency(name))
    }

    override fun environment(name: String) {
        state.addContext(InspectionContext.Environment(name))
    }

    override fun before(code: String) {
        state.addContext(InspectionContext.Before(code))
    }

    override fun after(code: String) {
        state.addContext(InspectionContext.After(code))
    }

    override fun otherCode(code: String) {
        state.addContext(InspectionContext.OtherCode(code))
    }

    override fun texOption(option: String) {
        state.addTexOption(option)
    }

    override fun temporaryDirectory(directory: String) {
        state.temporaryDirectory = directory
    }

    override fun inspect(controlSequence: ControlSequence) {
        state.addQuery(Query.Inspect(controlSequence))
    }

    override fun inspect(name: String) {
        inspect(ControlSequence(name))
    }

    override fun meaning(controlSequence: ControlSequence) {
        state.addQuery(Query.Meaning(controlSequence))
    }

    override fun meaning(name: String) {
        meaning(ControlSequence(name))
    }

    override fun value(controlSequence: ControlSequence) {
        state.addQuery(Query.Value(controlSequence))
    }

    override fun value(name: String) {
        value(ControlSequence(name))
    }

    override fun origin(controlSequence: ControlSequence) {
        state.addQuery(Query.Origin(controlSequence))
    }

    override fun origin(name: String) {
        origin(ControlSequence(name))
    }

    override fun source(controlSequence: ControlSequence) {
        state.addQuery(Query.Source(controlSequence))
    }

    override fun source(name: String) {
        source(ControlSequence(name))
    }

    override fun environmentEndpoints(name: String) {
        state.addQuery(Query.EnvironmentEndpoints(name))
    }

    override fun definitions(
        scope: DefinitionCatalogScope,
        visibility: DefinitionVisibility,
        detail: DefinitionCatalogDetail,
        ignoredCommands: Set<ControlSequence>,
        ignoredPatterns: List<String>,
    ) {
        state.addQuery(
            Query.DefinitionCatalog(
                scope = scope,
                visibility = visibility,
                detail = detail,
                ignoredCommands = ignoredCommands,
                ignoredPatterns = ignoredPatterns,
            ),
        )
    }

    override fun componentMetadata(
        name: String,
        componentKind: ComponentKind,
    ) {
        state.addQuery(Query.ComponentMetadata(name, componentKind))
    }
}

/** The mutable state behind one DSL invocation. */
internal class DslState {
    private var target: TeXTarget? = null
    private var documentClass: DocumentClass? = null
    private val dependencies = mutableListOf<TeXDependency<*>>()
    private val contexts = mutableListOf<InspectionContext<*>>()
    private val texOptions = mutableListOf<String>()
    internal val queries = mutableListOf<Query<*>>()
    internal var temporaryDirectory: String? = null

    fun selectTarget(selected: TeXTarget) {
        if (target != null) {
            throw InvalidRequestException(
                "A Cartouche DSL query must select exactly one target.",
            )
        }
        target = selected
    }

    fun addDocumentClass(selected: DocumentClass) {
        if (documentClass != null) {
            throw InvalidRequestException(
                "The LaTeX query already has a document class.",
            )
        }
        documentClass = selected
    }

    fun addDependency(dependency: TeXDependency<*>) {
        dependencies += dependency
    }

    fun addContext(context: InspectionContext<*>) {
        contexts += context
    }

    fun addTexOption(option: String) {
        texOptions += option
    }

    fun addQuery(query: Query<*>) {
        queries += query
    }

    fun buildSession(): InspectionSession {
        val selected =
            target ?: throw InvalidRequestException(
                "A Cartouche DSL query must select exactly one target.",
            )
        return InspectionSession(
            target = selected,
            documentClass = documentClass,
            dependencies = dependencies.toList(),
            contexts = contexts.toList(),
            texOptions = texOptions.toList(),
            temporaryDirectory = temporaryDirectory,
        )
    }
}
