// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cli

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.islandoftex.cartouche.BackendCapabilities
import org.islandoftex.cartouche.Cartouche
import org.islandoftex.cartouche.ContextInspectionScope
import org.islandoftex.cartouche.InspectionContext
import org.islandoftex.cartouche.InspectionSession
import org.islandoftex.cartouche.InvalidRequestException
import org.islandoftex.cartouche.LaTeXInspectionScope
import org.islandoftex.cartouche.PlainTeXInspectionScope
import org.islandoftex.cartouche.ProcessException
import org.islandoftex.cartouche.ProcessRunner
import org.islandoftex.cartouche.ProcessUnavailableException
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.QueryReport
import org.islandoftex.cartouche.QueryResult
import org.islandoftex.cartouche.RheaProcessRunner
import org.islandoftex.cartouche.TeXDependency
import org.islandoftex.cartouche.TeXTarget
import org.islandoftex.cartouche.cache.CachedInspectionBackend
import org.islandoftex.cartouche.cache.TreasureMapInspectionCache
import org.islandoftex.cartouche.cache.TreasureMapProbeCache
import org.islandoftex.cartouche.engine.TeXEngineBackend
import org.islandoftex.cartouche.spi.InspectionBackend
import org.islandoftex.cartouche.texdef.TexdefBackend

internal class FacadeInspectionExecutor(
    private val runnerFactory: () -> ProcessRunner = { RheaProcessRunner() },
    private val cacheDirectory: String? = null,
) : InspectionExecutor {
    constructor(runnerFactory: () -> ProcessRunner) : this(runnerFactory, null)

    private val facades = mutableMapOf<BackendChoice, Cartouche>()
    private val probeCaches = mutableListOf<WarmingProbeCache>()

    private fun facade(backend: BackendChoice): Cartouche =
        facades.getOrPut(backend) {
            createCartouche(backend, runnerFactory(), cacheDirectory) { cache -> probeCaches += cache }
        }

    private fun flushProbes() {
        probeCaches.forEach(WarmingProbeCache::flush)
    }

    override fun shutdown() {
        probeCaches.forEach(WarmingProbeCache::close)
    }

    override fun ensureAvailable(backend: BackendChoice) {
        try {
            if (!facade(backend).isAvailable) {
                throw CliFailureException(
                    ExitCode.MISSING_ASSET,
                    "The ${backend.cliName} backend is unavailable.",
                )
            }
        } catch (unavailable: ProcessUnavailableException) {
            flushProbes()
            throw CliFailureException(
                ExitCode.MISSING_ASSET,
                "The ${backend.cliName} backend command could not be started.",
                unavailable,
            )
        } catch (process: ProcessException) {
            flushProbes()
            throw CliFailureException(
                ExitCode.TOOL_FAILURE,
                "The ${backend.cliName} backend process failed.",
                process,
            )
        } catch (failure: CliFailureException) {
            flushProbes()
            throw failure
        }
    }

    override fun execute(request: InspectionRequest): QueryReport = executeAll(listOf(request), 1).single()

    override fun executeAll(
        requests: List<InspectionRequest>,
        jobs: Int,
    ): List<QueryReport> {
        require(jobs > 0) { "The job count must be positive." }
        requests.forEach(::validateBackendTargetCompatibility)
        val localFacades = mutableMapOf<BackendChoice, Cartouche>()
        requests.forEach { request ->
            localFacades.getOrPut(request.backend) {
                facade(request.backend)
            }
        }
        return try {
            runBlocking {
                val results =
                    requests.map { request ->
                        MutableList<QueryResult?>(request.queries.size) { null }
                    }
                coroutineScope {
                    val memo = InvocationQueryMemo(this)
                    if (jobs == 1) {
                        executeSequentially(requests, localFacades, memo, results)
                    } else {
                        executeInParallel(requests, localFacades, memo, results, jobs)
                    }
                }
                requests.mapIndexed { index, request ->
                    QueryReport(
                        session = request.session,
                        results = results[index].map { result -> requireNotNull(result) },
                    )
                }
            }
        } finally {
            flushProbes()
        }
    }

    private suspend fun executeSequentially(
        requests: List<InspectionRequest>,
        localFacades: Map<BackendChoice, Cartouche>,
        memo: InvocationQueryMemo,
        results: List<MutableList<QueryResult?>>,
    ) {
        requests.forEachIndexed { requestIndex, request ->
            request.queries.forEachIndexed { queryIndex, query ->
                results[requestIndex][queryIndex] =
                    executeMemoized(request, query, localFacades.getValue(request.backend), memo)
            }
        }
    }

    private suspend fun executeInParallel(
        requests: List<InspectionRequest>,
        localFacades: Map<BackendChoice, Cartouche>,
        memo: InvocationQueryMemo,
        results: List<MutableList<QueryResult?>>,
        jobs: Int,
    ) {
        val tasks = mutableListOf<QueryTask>()
        requests.forEachIndexed { requestIndex, request ->
            request.queries.forEachIndexed { queryIndex, query ->
                tasks += QueryTask(requestIndex, queryIndex, request, query)
            }
        }
        val semaphore = Semaphore(jobs)
        coroutineScope {
            tasks
                .map { task ->
                    async(platformIoDispatcher) {
                        semaphore.withPermit {
                            results[task.requestIndex][task.queryIndex] =
                                executeMemoized(
                                    task.request,
                                    task.query,
                                    localFacades.getValue(task.request.backend),
                                    memo,
                                )
                        }
                    }
                }.awaitAll()
        }
    }

    @Suppress("LongParameterList")
    private suspend fun executeMemoized(
        request: InspectionRequest,
        query: Query<*>,
        facade: Cartouche,
        memo: InvocationQueryMemo,
    ): QueryResult =
        memo.execute(InvocationQueryKey(request.backend, request.session, query)) {
            executeSingle(request, query, facade)
        }

    private fun executeSingle(
        request: InspectionRequest,
        query: Query<*>,
        facade: Cartouche,
    ): QueryResult =
        try {
            facade.executeSession(request.session, listOf(query)).results.single()
        } catch (invalid: InvalidRequestException) {
            throw invalidFailure(invalid)
        } catch (unavailable: ProcessUnavailableException) {
            throw unavailableFailure(request.backend, unavailable)
        } catch (process: ProcessException) {
            throw processFailure(request.backend, process)
        }

    private fun invalidFailure(invalid: InvalidRequestException): CliFailureException =
        CliFailureException(
            ExitCode.USAGE,
            invalid.message ?: "The inspection request is invalid.",
            invalid,
        )

    private fun unavailableFailure(
        backend: BackendChoice,
        unavailable: ProcessUnavailableException,
    ): CliFailureException =
        CliFailureException(
            ExitCode.MISSING_ASSET,
            "The ${backend.cliName} backend command could not be started.",
            unavailable,
        )

    private fun processFailure(
        backend: BackendChoice,
        process: ProcessException,
    ): CliFailureException =
        CliFailureException(
            ExitCode.TOOL_FAILURE,
            "The ${backend.cliName} backend process failed.",
            process,
        )

    override fun capabilities(backend: BackendChoice): BackendCapabilities =
        try {
            facade(backend).capabilities
        } catch (unavailable: ProcessUnavailableException) {
            throw CliFailureException(
                ExitCode.MISSING_ASSET,
                "The ${backend.cliName} backend command could not be started.",
                unavailable,
            )
        } catch (process: ProcessException) {
            throw CliFailureException(
                ExitCode.TOOL_FAILURE,
                "The ${backend.cliName} backend process failed.",
                process,
            )
        } finally {
            flushProbes()
        }

    private data class QueryTask(
        val requestIndex: Int,
        val queryIndex: Int,
        val request: InspectionRequest,
        val query: Query<*>,
    )
}

internal fun createCartouche(
    backend: BackendChoice,
    runner: ProcessRunner,
    cacheDirectory: String? = null,
    onProbeCache: (WarmingProbeCache) -> Unit = {},
): Cartouche {
    val usableCacheDirectory = cacheDirectory?.takeIf { path -> path.isNotBlank() }
    val delegated: InspectionBackend =
        when (backend) {
            BackendChoice.TEXDEF -> {
                TexdefBackend(runner)
            }

            BackendChoice.ENGINE -> {
                val probeCache =
                    usableCacheDirectory?.let(::TreasureMapProbeCache)
                if (probeCache == null) {
                    TeXEngineBackend(runner)
                } else {
                    val warming = WarmingProbeCache(probeCache)
                    onProbeCache(warming)
                    TeXEngineBackend(runner, warming)
                }
            }
        }
    val wrapped: InspectionBackend =
        if (usableCacheDirectory == null) {
            delegated
        } else {
            CachedInspectionBackend(delegated, TreasureMapInspectionCache(usableCacheDirectory))
        }
    return Cartouche.withBackend(wrapped)
}

internal fun Cartouche.executeSession(
    session: InspectionSession,
    queries: List<Query<*>>,
): QueryReport {
    queries.forEach(session::validate)
    return when (val target = session.target) {
        is TeXTarget.Plain -> {
            plainScopeFor(target, session).executeAll(queries.typedAs())
        }

        is TeXTarget.LaTeX -> {
            latexScopeFor(target, session).executeAll(queries.typedAs())
        }

        is TeXTarget.Context -> {
            contextScopeFor(target, session).executeAll(queries.typedAs())
        }
    }
}

private fun Cartouche.plainScopeFor(
    target: TeXTarget.Plain,
    session: InspectionSession,
): PlainTeXInspectionScope {
    var scope = forPlainTeX(target.engine)
    session.dependencies.forEach { scope = scope.withDependency(it.typedAs()) }
    session.contexts.forEach { scope = scope.withContext(it.typedAs()) }
    scope = scope.withTexOptions(session.texOptions)
    session.temporaryDirectory?.let { scope = scope.withTemporaryDirectory(it) }
    return scope
}

private fun Cartouche.latexScopeFor(
    target: TeXTarget.LaTeX,
    session: InspectionSession,
): LaTeXInspectionScope {
    var scope = forLaTeX(target.engine, target.development)
    session.documentClass?.let { scope = scope.withClass(it) }
    session.dependencies.forEach { scope = scope.withDependency(it.typedAs()) }
    session.contexts.forEach { scope = scope.withContext(it.typedAs()) }
    scope = scope.withTexOptions(session.texOptions)
    session.temporaryDirectory?.let { scope = scope.withTemporaryDirectory(it) }
    return scope
}

private fun Cartouche.contextScopeFor(
    target: TeXTarget.Context,
    session: InspectionSession,
): ContextInspectionScope {
    var scope = forConTeXt(target.engine)
    session.dependencies.forEach { scope = scope.withDependency(it.typedAs()) }
    session.contexts.forEach { scope = scope.withContext(it.typedAs()) }
    scope = scope.withTexOptions(session.texOptions)
    session.temporaryDirectory?.let { scope = scope.withTemporaryDirectory(it) }
    return scope
}

@Suppress("UNCHECKED_CAST")
private fun <T : TeXTarget> Query<*>.typedAs(): Query<T> = this as Query<T>

@Suppress("UNCHECKED_CAST")
private fun <T : TeXTarget> TeXDependency<*>.typedAs(): TeXDependency<T> = this as TeXDependency<T>

@Suppress("UNCHECKED_CAST")
private fun <T : TeXTarget> InspectionContext<*>.typedAs(): InspectionContext<T> = this as InspectionContext<T>

@Suppress("UNCHECKED_CAST")
private fun <T : TeXTarget> List<Query<*>>.typedAs(): List<Query<T>> = this as List<Query<T>>
