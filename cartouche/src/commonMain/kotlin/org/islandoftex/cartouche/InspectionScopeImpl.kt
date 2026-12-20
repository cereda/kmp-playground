// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche

import org.islandoftex.cartouche.spi.InspectionBackend

/** Shared immutable implementation for target-scoped fluent inspection scopes. */
internal abstract class ConfiguredInspectionScope<T : TeXTarget, S : ConfiguredInspectionScope<T, S>>(
    protected val backend: InspectionBackend,
    final override val session: InspectionSession,
    final override val target: T,
) : InspectionScope<T> {
    protected abstract fun recreate(updated: InspectionSession): S

    override fun withDependency(dependency: TeXDependency<T>): S =
        recreate(
            session.copy(
                dependencies = session.dependencies + dependency,
            ),
        )

    override fun withContext(context: InspectionContext<T>): S =
        recreate(
            session.copy(
                contexts = session.contexts + context,
            ),
        )

    override fun withTexOption(option: String): S = withTexOptions(listOf(option))

    override fun withTexOptions(options: Iterable<String>): S =
        recreate(
            session.copy(
                texOptions = session.texOptions + options.toList(),
            ),
        )

    override fun withTemporaryDirectory(directory: String): S =
        recreate(
            session.copy(
                temporaryDirectory = directory,
            ),
        )

    override fun execute(query: Query<T>): QueryResult {
        session.validate(query)
        return backend.execute(session, query)
    }

    override fun executeAll(queries: Iterable<Query<T>>): QueryReport {
        val requested = queries.toList()
        requested.forEach(session::validate)
        return QueryReport(
            session = session,
            results = requested.map { backend.execute(session, it) },
        )
    }
}

/** Immutable plain-TeX inspection scope implementation. */
internal class PlainTeXInspectionScopeImpl(
    backend: InspectionBackend,
    session: InspectionSession,
    target: TeXTarget.Plain,
) : ConfiguredInspectionScope<TeXTarget.Plain, PlainTeXInspectionScopeImpl>(backend, session, target),
    PlainTeXInspectionScope {
    override fun recreate(updated: InspectionSession) = PlainTeXInspectionScopeImpl(backend, updated, target)
}

/** Immutable LaTeX inspection scope implementation. */
internal class LaTeXInspectionScopeImpl(
    backend: InspectionBackend,
    session: InspectionSession,
    target: TeXTarget.LaTeX,
) : ConfiguredInspectionScope<TeXTarget.LaTeX, LaTeXInspectionScopeImpl>(backend, session, target),
    LaTeXInspectionScope {
    override fun recreate(updated: InspectionSession) = LaTeXInspectionScopeImpl(backend, updated, target)

    override fun withClass(documentClass: DocumentClass): LaTeXInspectionScopeImpl {
        if (session.documentClass != null) {
            throw InvalidRequestException(
                "The LaTeX scope already has a document class.",
            )
        }
        return recreate(session.copy(documentClass = documentClass))
    }
}

/** Immutable ConTeXt inspection scope implementation. */
internal class ContextInspectionScopeImpl(
    backend: InspectionBackend,
    session: InspectionSession,
    target: TeXTarget.Context,
) : ConfiguredInspectionScope<TeXTarget.Context, ContextInspectionScopeImpl>(backend, session, target),
    ContextInspectionScope {
    override fun recreate(updated: InspectionSession) = ContextInspectionScopeImpl(backend, updated, target)
}
