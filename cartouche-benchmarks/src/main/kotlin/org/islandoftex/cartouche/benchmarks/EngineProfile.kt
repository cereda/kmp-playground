// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.benchmarks

import org.islandoftex.cartouche.ControlSequence
import org.islandoftex.cartouche.InspectionFailureKind
import org.islandoftex.cartouche.InspectionSession
import org.islandoftex.cartouche.ProcessCommand
import org.islandoftex.cartouche.ProcessResult
import org.islandoftex.cartouche.ProcessRunner
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.QueryResult
import org.islandoftex.cartouche.RheaProcessRunner
import org.islandoftex.cartouche.TeXEngine
import org.islandoftex.cartouche.TeXTarget
import org.islandoftex.cartouche.cache.InspectionCacheKey
import org.islandoftex.cartouche.cache.TreasureMapInspectionCache
import org.islandoftex.cartouche.cache.TreasureMapProbeCache
import org.islandoftex.cartouche.engine.EngineProbeCache
import org.islandoftex.cartouche.engine.TeXEngineBackend
import org.islandoftex.cartouche.engine.TeXEngineConfiguration
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale

/** Profiles one engine-backed CLI-equivalent invocation without process reuse. */
public fun main() {
    val root = Files.createTempDirectory("cartouche-engine-profile-")
    try {
        val plainSession = InspectionSession(target = TeXTarget.Plain(TeXEngine.PDF))
        val meaningNoindent = Query.Meaning(ControlSequence("noindent"))
        val meaningParindent = Query.Meaning(ControlSequence("parindent"))
        val valueHsize = Query.Value(ControlSequence("hsize"))
        val inspectNoindent = Query.Inspect(ControlSequence("noindent"))

        val meaningRoot = root.resolve("plain-meaning")
        report("plain meaning noindent (cold)", profileInvocation(meaningRoot, plainSession, meaningNoindent))
        report("plain meaning noindent (warm answer)", profileInvocation(meaningRoot, plainSession, meaningNoindent))
        report(
            "plain meaning parindent (warm probes, new query)",
            profileInvocation(meaningRoot, plainSession, meaningParindent),
        )

        val valueRoot = root.resolve("plain-value")
        report("plain value hsize (cold)", profileInvocation(valueRoot, plainSession, valueHsize))
        report("plain value hsize (warm answer)", profileInvocation(valueRoot, plainSession, valueHsize))

        val inspectRoot = root.resolve("plain-inspect")
        report("plain inspect noindent (cold)", profileInvocation(inspectRoot, plainSession, inspectNoindent))

        val latexSession = InspectionSession(target = TeXTarget.LaTeX(TeXEngine.PDF))
        val originSection = Query.Origin(ControlSequence("section"))
        val sourceSection = Query.Source(ControlSequence("section"))
        val latexRoot = root.resolve("latex-origin-source")
        report("latex origin section (cold)", profileInvocation(latexRoot, latexSession, originSection))
        report(
            "latex source section (warm probes, new query)",
            profileInvocation(latexRoot, latexSession, sourceSection),
        )
    } finally {
        deleteRecursively(root)
    }
}

private data class ProcessCall(
    val label: String,
    val durationNanos: Long,
    val exitCode: Int?,
)

private class RecordingProcessRunner(
    private val delegate: ProcessRunner = RheaProcessRunner(),
) : ProcessRunner {
    val calls: MutableList<ProcessCall> = mutableListOf()

    override fun run(command: ProcessCommand): ProcessResult {
        val started = System.nanoTime()
        return try {
            val result = delegate.run(command)
            calls +=
                ProcessCall(
                    label = command.label(),
                    durationNanos = System.nanoTime() - started,
                    exitCode = result.exitCode,
                )
            result
        } catch (failure: Throwable) {
            calls +=
                ProcessCall(
                    label = command.label(),
                    durationNanos = System.nanoTime() - started,
                    exitCode = null,
                )
            throw failure
        }
    }
}

private class CountingProbeCache(
    private val delegate: EngineProbeCache,
) : EngineProbeCache {
    var loads: Int = 0
        private set
    var hits: Int = 0
        private set
    var stores: Int = 0
        private set
    var durationNanos: Long = 0L
        private set

    override fun load(
        key: String,
        environment: Map<String, String>,
    ): String? {
        loads += 1
        val started = System.nanoTime()
        val value = delegate.load(key, environment)
        durationNanos += System.nanoTime() - started
        if (value != null) {
            hits += 1
        }
        return value
    }

    override fun store(
        key: String,
        value: String,
        files: List<String>,
        environment: Map<String, String>,
    ) {
        stores += 1
        val started = System.nanoTime()
        delegate.store(key, value, files, environment)
        durationNanos += System.nanoTime() - started
    }
}

private data class InvocationProfile(
    val totalNanos: Long,
    val availabilityNanos: Long,
    val versionNanos: Long,
    val cacheLookupNanos: Long,
    val executeNanos: Long,
    val cachePutNanos: Long,
    val available: Boolean,
    val cacheHit: Boolean,
    val result: String,
    val processes: List<ProcessCall>,
    val probeLoads: Int,
    val probeHits: Int,
    val probeStores: Int,
    val probeNanos: Long,
)

private fun profileInvocation(
    cacheRoot: Path,
    session: InspectionSession,
    query: Query<*>,
): InvocationProfile {
    val processRunner = RecordingProcessRunner()
    val probeCache = CountingProbeCache(TreasureMapProbeCache(cacheRoot.toString()))
    val backend =
        TeXEngineBackend(
            runner = processRunner,
            configuration = TeXEngineConfiguration(),
            probeCache = probeCache,
        )
    val inspectionCache = TreasureMapInspectionCache(cacheRoot.toString())
    val totalStarted = System.nanoTime()

    val availabilityStarted = System.nanoTime()
    val available = backend.isAvailable()
    val availabilityNanos = System.nanoTime() - availabilityStarted

    val versionStarted = System.nanoTime()
    val backendVersion =
        try {
            backend.version()
        } catch (_: Exception) {
            ""
        }
    val versionNanos = System.nanoTime() - versionStarted

    val key = InspectionCacheKey(backend.name, session, query)
    val cacheLookupStarted = System.nanoTime()
    val cached =
        try {
            inspectionCache.get(key, backendVersion)
        } catch (_: Exception) {
            null
        }
    val cacheLookupNanos = System.nanoTime() - cacheLookupStarted

    val executeStarted = System.nanoTime()
    val result = cached ?: backend.execute(session, query)
    val executeNanos = System.nanoTime() - executeStarted

    val cachePutStarted = System.nanoTime()
    if (cached == null && shouldCache(result)) {
        try {
            inspectionCache.put(key, result, backendVersion)
        } catch (_: Exception) {
            // Cache failures are a miss/skipped write in the CLI as well.
        }
    }
    val cachePutNanos = System.nanoTime() - cachePutStarted
    val totalNanos = System.nanoTime() - totalStarted

    return InvocationProfile(
        totalNanos = totalNanos,
        availabilityNanos = availabilityNanos,
        versionNanos = versionNanos,
        cacheLookupNanos = cacheLookupNanos,
        executeNanos = executeNanos,
        cachePutNanos = cachePutNanos,
        available = available,
        cacheHit = cached != null,
        result = result.describe(),
        processes = processRunner.calls.toList(),
        probeLoads = probeCache.loads,
        probeHits = probeCache.hits,
        probeStores = probeCache.stores,
        probeNanos = probeCache.durationNanos,
    )
}

private fun shouldCache(result: QueryResult): Boolean =
    when (result) {
        is QueryResult.Failure -> result.diagnostic.kind == InspectionFailureKind.NOT_FOUND
        else -> true
    }

private fun QueryResult.describe(): String =
    when (this) {
        is QueryResult.Failure -> "Failure(${diagnostic.kind})"
        else -> this::class.simpleName.orEmpty()
    }

private fun ProcessCommand.label(): String {
    val executableName =
        executable
            ?.substringAfterLast('/')
            ?.substringAfterLast('\\')
            ?: "default"
    return when {
        arguments == listOf("--version") -> "version:$executableName"
        executableName == "kpsewhich" -> "kpsewhich:${arguments.joinToString(" ")}"
        else -> "engine:$executableName"
    }
}

private fun report(
    label: String,
    profile: InvocationProfile,
) {
    val processNanos = profile.processes.sumOf { call -> call.durationNanos }
    println("== $label ==")
    println(
        "total_ms=${formatMillis(profile.totalNanos)} " +
            "availability_ms=${formatMillis(profile.availabilityNanos)} " +
            "version_ms=${formatMillis(profile.versionNanos)} " +
            "cache_lookup_ms=${formatMillis(profile.cacheLookupNanos)} " +
            "execute_ms=${formatMillis(profile.executeNanos)} " +
            "cache_put_ms=${formatMillis(profile.cachePutNanos)}",
    )
    println(
        "available=${profile.available} cache_hit=${profile.cacheHit} " +
            "result=${profile.result} processes=${profile.processes.size} " +
            "process_ms=${formatMillis(processNanos)}",
    )
    profile.processes.forEach { call ->
        println(
            "  process ${call.label} " +
                "duration_ms=${formatMillis(call.durationNanos)} exit=${call.exitCode}",
        )
    }
    println(
        "probe loads=${profile.probeLoads} hits=${profile.probeHits} " +
            "stores=${profile.probeStores} probe_ms=${formatMillis(profile.probeNanos)}",
    )
}

private fun formatMillis(nanos: Long): String = String.format(Locale.ROOT, "%.3f", nanos.toDouble() / NANOS_PER_MILLI)

private fun deleteRecursively(root: Path) {
    if (!Files.exists(root)) {
        return
    }
    Files.walk(root).use { paths ->
        paths
            .sorted(Comparator.reverseOrder())
            .forEach { path -> Files.deleteIfExists(path) }
    }
}

private const val NANOS_PER_MILLI: Double = 1_000_000.0
