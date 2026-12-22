// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cli

import org.islandoftex.cartouche.BackendCapabilities
import org.islandoftex.cartouche.InspectionDiagnostic
import org.islandoftex.cartouche.QueryReport
import org.islandoftex.cartouche.QueryResult

/** Lazily creates an inspection executor on the first backend operation. */
internal class LazyInspectionExecutor(
    private val factory: () -> InspectionExecutor,
) : InspectionExecutor {
    private var created: InspectionExecutor? = null
    private val delegate: InspectionExecutor by lazy(LazyThreadSafetyMode.NONE) { factory().also { created = it } }

    override fun ensureAvailable(backend: BackendChoice) = delegate.ensureAvailable(backend)

    override fun execute(request: InspectionRequest): QueryReport = delegate.execute(request)

    override fun executeAll(
        requests: List<InspectionRequest>,
        jobs: Int,
    ): List<QueryReport> = delegate.executeAll(requests, jobs)

    override fun capabilities(backend: BackendChoice): BackendCapabilities = delegate.capabilities(backend)

    override fun shutdown() {
        created?.shutdown()
    }
}

/** Lazily creates a presentation on the first human-facing render or progress call. */
internal class LazyCliPresentation(
    private val factory: () -> CliPresentation,
) : CliPresentation {
    private val delegate: CliPresentation by lazy(LazyThreadSafetyMode.NONE) { factory() }

    override fun renderText(
        text: String,
        options: ResolvedGlobalOptions,
    ): String = delegate.renderText(text, options)

    override fun renderPanel(
        title: String,
        rows: List<Pair<String, String>>,
        options: ResolvedGlobalOptions,
    ): String = delegate.renderPanel(title, rows, options)

    override fun renderResults(
        results: List<QueryResult>,
        options: ResolvedGlobalOptions,
    ): String = delegate.renderResults(results, options)

    override fun renderDiagnostics(
        diagnostics: List<InspectionDiagnostic>,
        options: ResolvedGlobalOptions,
    ): String = delegate.renderDiagnostics(diagnostics, options)

    override fun separatesDiagnostics(options: ResolvedGlobalOptions): Boolean = delegate.separatesDiagnostics(options)

    override fun <T> withProgress(
        message: String,
        options: ResolvedGlobalOptions,
        block: () -> T,
    ): T = delegate.withProgress(message, options, block)
}

/** Lazily creates a request loader on the first request-document read. */
internal class LazyRequestLoader(
    private val factory: () -> RequestLoader,
) : RequestLoader {
    private val delegate: RequestLoader by lazy(LazyThreadSafetyMode.NONE) { factory() }

    override fun load(path: String): String = delegate.load(path)
}

/** Lazily creates an editor launcher on the first edit launch. */
internal class LazyEditorLauncher(
    private val factory: () -> EditorLauncher,
) : EditorLauncher {
    private val delegate: EditorLauncher by lazy(LazyThreadSafetyMode.NONE) { factory() }

    override fun launch(
        executable: String,
        arguments: List<String>,
    ): Int = delegate.launch(executable, arguments)
}
