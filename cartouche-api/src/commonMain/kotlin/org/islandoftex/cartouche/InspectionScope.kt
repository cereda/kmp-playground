// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche

/**
 * An immutable, configured inspection scope.
 *
 * Every configuration method returns a new scope and leaves the original
 * unchanged. The target type parameter constrains configuration values and
 * query execution to the selected target at compile time.
 *
 * @param T the target supported by this scope.
 */
public interface InspectionScope<T : TeXTarget> {
    /** The complete session under which queries run. */
    public val session: InspectionSession

    /** The selected target. */
    public val target: T

    /**
     * Adds a dependency compatible with this scope's target.
     *
     * @param dependency the file or package to load.
     * @return a new scope carrying the dependency.
     */
    public fun withDependency(dependency: TeXDependency<T>): InspectionScope<T>

    /**
     * Adds an inspection context compatible with this scope's target.
     *
     * @param context the context around the inspected sequence.
     * @return a new scope carrying the context.
     */
    public fun withContext(context: InspectionContext<T>): InspectionScope<T>

    /**
     * Adds one exact TeX invocation argument.
     *
     * @param option the argument, without shell or whitespace splitting.
     * @return a new scope carrying the option.
     */
    public fun withTexOption(option: String): InspectionScope<T>

    /**
     * Adds exact TeX invocation arguments in caller order.
     *
     * @param options the arguments, without shell or whitespace splitting.
     * @return a new scope carrying the options.
     */
    public fun withTexOptions(options: Iterable<String>): InspectionScope<T>

    /**
     * Selects the directory for temporary inspection files.
     *
     * @param directory the existing temporary directory.
     * @return a new scope carrying the directory.
     */
    public fun withTemporaryDirectory(directory: String): InspectionScope<T>

    /**
     * Executes one query compatible with this scope's target.
     *
     * @param query the query to execute.
     * @return the typed query result.
     * @throws InvalidRequestException when the query is incompatible with
     *   the session.
     * @throws ProcessUnavailableException when the backend command cannot be
     *   launched.
     * @throws ProcessException when the process boundary itself fails.
     */
    public fun execute(query: Query<T>): QueryResult

    /**
     * Executes queries compatible with this scope's target in caller order.
     *
     * @param queries the queries to execute.
     * @return the ordered query report.
     * @throws InvalidRequestException when a query is incompatible with the
     *   session.
     * @throws ProcessUnavailableException when the backend command cannot be
     *   launched.
     * @throws ProcessException when the process boundary itself fails.
     */
    public fun executeAll(queries: Iterable<Query<T>>): QueryReport
}

/**
 * An immutable fluent scope for plain-TeX inspections.
 *
 * Only plain-TeX dependencies, contexts, and queries are accepted.
 */
public interface PlainTeXInspectionScope : InspectionScope<TeXTarget.Plain> {
    override val target: TeXTarget.Plain

    override fun withDependency(dependency: TeXDependency<TeXTarget.Plain>): PlainTeXInspectionScope

    override fun withContext(context: InspectionContext<TeXTarget.Plain>): PlainTeXInspectionScope

    override fun withTexOption(option: String): PlainTeXInspectionScope

    override fun withTexOptions(options: Iterable<String>): PlainTeXInspectionScope

    override fun withTemporaryDirectory(directory: String): PlainTeXInspectionScope
}

/**
 * An immutable fluent scope for LaTeX inspections.
 *
 * In addition to common configuration, LaTeX-specific dependencies, contexts,
 * classes, and queries are accepted.
 */
public interface LaTeXInspectionScope : InspectionScope<TeXTarget.LaTeX> {
    override val target: TeXTarget.LaTeX

    /**
     * Selects the LaTeX document class.
     *
     * @param documentClass the class and its options.
     * @return a new scope carrying the document class.
     * @throws InvalidRequestException when the scope already has a class.
     */
    public fun withClass(documentClass: DocumentClass): LaTeXInspectionScope

    override fun withDependency(dependency: TeXDependency<TeXTarget.LaTeX>): LaTeXInspectionScope

    override fun withContext(context: InspectionContext<TeXTarget.LaTeX>): LaTeXInspectionScope

    override fun withTexOption(option: String): LaTeXInspectionScope

    override fun withTexOptions(options: Iterable<String>): LaTeXInspectionScope

    override fun withTemporaryDirectory(directory: String): LaTeXInspectionScope
}

/**
 * An immutable fluent scope for ConTeXt inspections.
 *
 * Only ConTeXt dependencies, common contexts, and common queries are
 * accepted. ConTeXt has no document class and no LaTeX package model.
 */
public interface ContextInspectionScope : InspectionScope<TeXTarget.Context> {
    override val target: TeXTarget.Context

    override fun withDependency(dependency: TeXDependency<TeXTarget.Context>): ContextInspectionScope

    override fun withContext(context: InspectionContext<TeXTarget.Context>): ContextInspectionScope

    override fun withTexOption(option: String): ContextInspectionScope

    override fun withTexOptions(options: Iterable<String>): ContextInspectionScope

    override fun withTemporaryDirectory(directory: String): ContextInspectionScope
}
