// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.benchmarks

import org.islandoftex.cartouche.BackendCapabilities
import org.islandoftex.cartouche.BackendFeature
import org.islandoftex.cartouche.ControlSequence
import org.islandoftex.cartouche.InspectionSession
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.QueryKind
import org.islandoftex.cartouche.QueryResult
import org.islandoftex.cartouche.TeXEngine
import org.islandoftex.cartouche.TeXFormat
import org.islandoftex.cartouche.TeXTarget
import org.islandoftex.cartouche.cache.CachedInspectionBackend
import org.islandoftex.cartouche.cache.InMemoryInspectionCache
import org.islandoftex.cartouche.cache.InspectionCacheKey
import org.islandoftex.cartouche.spi.InspectionBackend
import org.openjdk.jmh.annotations.Benchmark
import org.openjdk.jmh.annotations.BenchmarkMode
import org.openjdk.jmh.annotations.Fork
import org.openjdk.jmh.annotations.Measurement
import org.openjdk.jmh.annotations.Mode
import org.openjdk.jmh.annotations.OutputTimeUnit
import org.openjdk.jmh.annotations.Scope
import org.openjdk.jmh.annotations.Setup
import org.openjdk.jmh.annotations.State
import org.openjdk.jmh.annotations.Warmup
import java.util.concurrent.TimeUnit

/** In-process benchmarks for cache key construction and cache hits. */
@State(Scope.Thread)
@BenchmarkMode(Mode.Throughput)
@OutputTimeUnit(TimeUnit.SECONDS)
@Warmup(iterations = 2, time = 1)
@Measurement(iterations = 3, time = 1)
@Fork(1)
open class CacheBenchmark {
    private lateinit var session: InspectionSession
    private lateinit var query: Query.Meaning
    private lateinit var result: QueryResult.Meaning
    private lateinit var cacheKey: InspectionCacheKey
    private lateinit var cache: InMemoryInspectionCache
    private lateinit var cachedBackend: CachedInspectionBackend

    @Setup
    open fun setup() {
        session = InspectionSession(TeXTarget.Plain())
        query = Query.Meaning(ControlSequence("section"))
        result = QueryResult.Meaning(query, "macro:->section")
        cacheKey = InspectionCacheKey("benchmark", session, query)
        cache = InMemoryInspectionCache()
        cache.put(cacheKey, result)
        cachedBackend =
            CachedInspectionBackend(
                benchmarkBackend(result),
                cache,
            )
    }

    @Benchmark
    open fun keyConstruction(): InspectionCacheKey = InspectionCacheKey("benchmark", session, query)

    @Benchmark
    open fun memoryCacheHit(): QueryResult? = cache.get(cacheKey)

    @Benchmark
    open fun cachedBackendHit(): QueryResult = cachedBackend.execute(session, query)

    private fun benchmarkBackend(result: QueryResult.Meaning): InspectionBackend =
        object : InspectionBackend {
            override val name: String = "benchmark"

            override fun execute(
                session: InspectionSession,
                query: Query<*>,
            ): QueryResult = result

            override fun version(): String = "benchmark"

            override fun isAvailable(): Boolean = true

            override fun capabilities(): BackendCapabilities =
                BackendCapabilities(
                    backendName = name,
                    backendVersion = version(),
                    available = true,
                    formats = setOf(TeXFormat.PLAIN),
                    engines = setOf(TeXEngine.PDF),
                    queries = setOf(QueryKind.MEANING),
                    features = setOf(BackendFeature.EXACT_TEX_OPTIONS),
                )
        }
}
