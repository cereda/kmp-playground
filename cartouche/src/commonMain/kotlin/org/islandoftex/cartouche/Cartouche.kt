// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche

import org.islandoftex.cartouche.spi.InspectionBackend
import org.islandoftex.cartouche.texdef.TexdefBackend

/**
 * Cartouche's fluent inspection facade.
 *
 * A Cartouche instance creates immutable scopes for plain TeX, LaTeX, or
 * ConTeXt. Every configuration method returns a new scope, and the same
 * instance can safely be reused.
 */
public class Cartouche private constructor(
    private val backend: InspectionBackend,
) {
    /**
     * Creates a Cartouche facade over the transitional `texdef` backend.
     *
     * @param runner the process boundary used by the transitional
     *   backend.
     */
    public constructor(runner: ProcessRunner = RheaProcessRunner()) :
        this(TexdefBackend(runner))

    /**
     * Selects plain TeX.
     *
     * @param engine the engine interpreting the plain format.
     * @return the configured plain-TeX scope.
     */
    public fun forPlainTeX(engine: TeXEngine = TeXEngine.PDF): PlainTeXInspectionScope {
        val target = TeXTarget.Plain(engine)
        return PlainTeXInspectionScopeImpl(
            backend,
            InspectionSession(target = target),
            target,
        )
    }

    /**
     * Selects LaTeX.
     *
     * @param engine the engine interpreting the LaTeX format.
     * @param development whether to load the development format.
     * @return the configured LaTeX scope.
     */
    public fun forLaTeX(
        engine: TeXEngine = TeXEngine.PDF,
        development: Boolean = false,
    ): LaTeXInspectionScope {
        val target = TeXTarget.LaTeX(engine, development)
        return LaTeXInspectionScopeImpl(
            backend,
            InspectionSession(target = target),
            target,
        )
    }

    /**
     * Selects ConTeXt.
     *
     * @param engine the engine interpreting ConTeXt. Only
     *   [TeXEngine.LUAMETATEX] is supported.
     * @return the configured ConTeXt scope.
     */
    public fun forConTeXt(engine: TeXEngine = TeXEngine.LUAMETATEX): ContextInspectionScope {
        val target = TeXTarget.Context(engine)
        return ContextInspectionScopeImpl(
            backend,
            InspectionSession(target = target),
            target,
        )
    }

    /**
     * The version reported by the selected inspection backend.
     *
     * @return the backend's version.
     * @throws ProcessUnavailableException when the backend command cannot be
     *   launched.
     * @throws ProcessException when the process boundary itself fails.
     */
    public val backendVersion: String
        get() = backend.version()

    /**
     * Whether the selected inspection backend can be reached.
     *
     * @return `true` when the backend's availability probe succeeds.
     * @throws ProcessUnavailableException when the backend command cannot be
     *   launched.
     * @throws ProcessException when the process boundary itself fails.
     */
    public val isAvailable: Boolean
        get() = backend.isAvailable()

    /**
     * The selected backend's machine-readable capabilities.
     *
     * @return the backend's capabilities.
     * @throws ProcessUnavailableException when the backend command cannot be
     *   launched.
     * @throws ProcessException when the process boundary itself fails.
     */
    public val capabilities: BackendCapabilities
        get() = backend.capabilities()

    /** Factory methods for selecting Cartouche's inspection backend. */
    public companion object {
        /**
         * Creates a Cartouche facade over a custom inspection backend.
         *
         * @param backend the backend that executes the queries.
         * @return a facade using the selected backend.
         */
        public fun withBackend(backend: InspectionBackend): Cartouche = Cartouche(backend)
    }
}
