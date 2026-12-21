// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cache

import okio.Buffer
import okio.ByteString
import org.islandoftex.cartouche.BackendCapabilities
import org.islandoftex.cartouche.ComponentDependency
import org.islandoftex.cartouche.ControlSequence
import org.islandoftex.cartouche.EnvironmentFileDependency
import org.islandoftex.cartouche.FactResult
import org.islandoftex.cartouche.InputDependency
import org.islandoftex.cartouche.InspectionFailureKind
import org.islandoftex.cartouche.InspectionSession
import org.islandoftex.cartouche.ModuleDependency
import org.islandoftex.cartouche.PackageDependency
import org.islandoftex.cartouche.ProductDependency
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.QueryResult
import org.islandoftex.cartouche.TeXTarget
import org.islandoftex.cartouche.spi.InspectionBackend

/**
 * One deterministic cache address: a backend identity, complete session, and
 * query.
 *
 * The cache key is deliberately made from public API values only. Backends
 * and cache implementations do not introduce their own private key schemes.
 *
 * @property backend the backend's stable name.
 * @property session the complete inspection session.
 * @property query the exact query being answered.
 */
public data class InspectionCacheKey(
    public val backend: String,
    public val session: InspectionSession,
    public val query: Query<*>,
)

/**
 * The cache port: where inspection answers are kept between calls.
 *
 * Only public Cartouche types cross this port. A cache implementation may use
 * any storage internally, and cache failures must be treated as misses by
 * [CachedInspectionBackend].
 */
public interface InspectionCache {
    /**
     * Returns the kept answer for [key], or null when no fresh answer exists.
     *
     * @param key the deterministic cache address.
     */
    public fun get(key: InspectionCacheKey): QueryResult?

    /**
     * Keeps [result] as the answer for [key].
     *
     * @param key the deterministic cache address.
     * @param result the answer to keep.
     */
    public fun put(
        key: InspectionCacheKey,
        result: QueryResult,
    )

    /**
     * Reports whether a kept entry refers to [controlSequence].
     *
     * @param controlSequence the control sequence to look for.
     */
    public fun contains(controlSequence: ControlSequence): Boolean

    /**
     * Drops every kept entry that refers to [controlSequence].
     *
     * @param controlSequence the control sequence to invalidate.
     * @return the number of entries dropped.
     */
    public fun invalidate(controlSequence: ControlSequence): Int

    /** Drops every kept entry. */
    public fun invalidateAll()

    /** The number of currently fresh entries. */
    public val size: Int
}

/**
 * A backend decorator that answers from [cache] when possible and delegates on
 * misses.
 *
 * Successful answers and deterministic `NOT_FOUND` failures are cached.
 * Environment-dependent failures, malformed answers, and process exceptions
 * are not cached. Any exception thrown by the cache degrades to a miss or a
 * skipped write.
 *
 * @property delegate the backend that actually performs inspections.
 * @property cache the optional cache behind the backend.
 */
public class CachedInspectionBackend(
    private val delegate: InspectionBackend,
    private val cache: InspectionCache,
) : InspectionBackend {
    private val treasureMapCache: TreasureMapInspectionCache?
        get() = cache as? TreasureMapInspectionCache

    private val backendVersionMarker: String by lazy {
        try {
            delegate.version()
        } catch (_: Exception) {
            ""
        }
    }

    /** The delegate backend's stable name. */
    override val name: String
        get() = delegate.name

    /**
     * Executes one query, serving cached answers before reaching the delegate.
     *
     * @param session the complete inspection session.
     * @param query the query to execute.
     * @return the typed query answer.
     */
    override fun execute(
        session: InspectionSession,
        query: Query<*>,
    ): QueryResult {
        session.validate(query)
        val key = InspectionCacheKey(name, session, query)
        val stampedCache = treasureMapCache
        val versionMarker = if (stampedCache != null) backendVersionMarker else null
        val cached =
            try {
                if (stampedCache != null && versionMarker != null) {
                    stampedCache.get(key, versionMarker)
                } else {
                    cache.get(key)
                }
            } catch (_: Exception) {
                null
            }
        if (cached != null) {
            return cached
        }
        val result = delegate.execute(session, query)
        if (shouldCache(result)) {
            try {
                if (stampedCache != null && versionMarker != null) {
                    stampedCache.put(key, result, versionMarker, delegatedStampPaths(session, query))
                } else {
                    cache.put(key, result)
                }
            } catch (_: Exception) {
                // Cache failures never turn a successful inspection into a failure.
            }
        }
        return result
    }

    /** Forwards the delegate's resolved stamp paths. */
    override fun resolvedStampPaths(
        session: InspectionSession,
        query: Query<*>,
    ): List<String> = delegate.resolvedStampPaths(session, query)

    private fun delegatedStampPaths(
        session: InspectionSession,
        query: Query<*>,
    ): List<String> =
        try {
            delegate.resolvedStampPaths(session, query)
        } catch (_: Exception) {
            emptyList()
        }

    /** The delegate backend's reported version. */
    override fun version(): String = delegate.version()

    /** Whether the delegate backend can be reached. */
    override fun isAvailable(): Boolean = delegate.isAvailable()

    /** The delegate backend's machine-readable capabilities. */
    override fun capabilities(): BackendCapabilities = delegate.capabilities()
}

internal fun shouldCache(result: QueryResult): Boolean =
    when (result) {
        is QueryResult.Failure -> {
            result.diagnostic.kind == InspectionFailureKind.NOT_FOUND
        }

        is QueryResult.Inspect -> {
            shouldCacheFacts(result.meaning, result.value, result.origin, result.source)
        }

        is QueryResult.EnvironmentEndpoints -> {
            shouldCacheEndpoint(result.begin) && shouldCacheEndpoint(result.end)
        }

        is QueryResult.PGFKey -> {
            shouldCacheFacts(result.meaning, result.origin, result.source)
        }

        else -> {
            true
        }
    }

private fun shouldCacheEndpoint(endpoint: QueryResult.EnvironmentEndpoint): Boolean =
    shouldCacheFacts(endpoint.meaning, endpoint.origin, endpoint.source)

private fun shouldCacheFacts(vararg facts: FactResult<*>): Boolean =
    facts.all { fact ->
        fact !is FactResult.Failure || fact.diagnostic.kind == InspectionFailureKind.NOT_FOUND
    }

internal fun InspectionCacheKey.names(): Set<String> =
    when (val requested = query) {
        is Query.Inspect -> {
            setOf(requested.controlSequence.name)
        }

        is Query.Meaning -> {
            setOf(requested.controlSequence.name)
        }

        is Query.Value -> {
            setOf(requested.controlSequence.name)
        }

        is Query.Origin -> {
            setOf(requested.controlSequence.name)
        }

        is Query.Source -> {
            setOf(requested.controlSequence.name)
        }

        is Query.EnvironmentEndpoints -> {
            val name = requested.environmentName
            if (session.target is TeXTarget.Context) {
                setOf(name, "start$name", "stop$name")
            } else {
                setOf(name, "end$name")
            }
        }

        is Query.PGFKey,
        is Query.DefinitionCatalog,
        is Query.ComponentMetadata,
        -> {
            emptySet()
        }
    }

internal fun InspectionCacheKey.encodedBytes(): ByteString {
    val buffer = Buffer()
    buffer.writeText(KEY_SCHEMA)
    buffer.writeText(backend)
    buffer.writeText(session.target.format.name)
    buffer.writeText(session.target.engine.name)
    buffer.writeText(
        (session.target as? TeXTarget.LaTeX)?.development?.toString() ?: "false",
    )
    buffer.writeNullableText(session.documentClass?.name)
    buffer.writeStrings(session.documentClass?.options.orEmpty())
    buffer.writeInt(session.dependencies.size)
    session.dependencies.forEach { dependency ->
        when (dependency) {
            is PackageDependency -> {
                buffer.writeText("package")
                buffer.writeText(dependency.name)
                buffer.writeStrings(dependency.options)
            }

            is InputDependency -> {
                buffer.writeText("input")
                buffer.writeText(dependency.name)
                buffer.writeStrings(emptyList())
            }

            is ModuleDependency -> {
                buffer.writeText("module")
                buffer.writeText(dependency.name)
                buffer.writeStrings(emptyList())
            }

            is EnvironmentFileDependency -> {
                buffer.writeText("environment-file")
                buffer.writeText(dependency.name)
                buffer.writeStrings(emptyList())
            }

            is ProductDependency -> {
                buffer.writeText("product")
                buffer.writeText(dependency.name)
                buffer.writeStrings(emptyList())
            }

            is ComponentDependency -> {
                buffer.writeText("component")
                buffer.writeText(dependency.name)
                buffer.writeStrings(emptyList())
            }
        }
    }
    buffer.writeInt(session.contexts.size)
    session.contexts.forEach { context ->
        buffer.writeContext(context)
    }
    buffer.writeStrings(session.texOptions)
    buffer.writeNullableText(session.temporaryDirectory)
    buffer.writeQuery(query)
    return buffer.readByteString()
}

internal fun InspectionCacheKey.fileHash(): String = encodedBytes().fnv1aHex()

private fun Buffer.writeContext(context: org.islandoftex.cartouche.InspectionContext<*>) {
    when (context) {
        is org.islandoftex.cartouche.InspectionContext.Environment -> {
            writeText("environment")
            writeText(context.name)
        }

        is org.islandoftex.cartouche.InspectionContext.Before -> {
            writeText("before")
            writeText(context.code)
        }

        is org.islandoftex.cartouche.InspectionContext.After -> {
            writeText("after")
            writeText(context.code)
        }

        is org.islandoftex.cartouche.InspectionContext.OtherCode -> {
            writeText("other")
            writeText(context.code)
        }

        is org.islandoftex.cartouche.InspectionContext.Preamble -> {
            writeText("preamble")
        }

        is org.islandoftex.cartouche.InspectionContext.BeforeClass -> {
            writeText("before-class")
        }
    }
}

private fun Buffer.writeQuery(query: Query<*>) {
    when (query) {
        is Query.Inspect -> {
            writeText("inspect")
            writeText(query.controlSequence.name)
        }

        is Query.Meaning -> {
            writeText("meaning")
            writeText(query.controlSequence.name)
        }

        is Query.Value -> {
            writeText("value")
            writeText(query.controlSequence.name)
        }

        is Query.Origin -> {
            writeText("origin")
            writeText(query.controlSequence.name)
        }

        is Query.Source -> {
            writeText("source")
            writeText(query.controlSequence.name)
        }

        is Query.EnvironmentEndpoints -> {
            writeText("environment-endpoints")
            writeText(query.environmentName)
        }

        is Query.PGFKey -> {
            writeText("pgf-key")
            writeText(query.path)
            writeText(query.mode.name)
        }

        is Query.DefinitionCatalog -> {
            writeText("definition-catalog")
            writeText(query.scope.name)
            writeText(query.visibility.name)
            writeText(query.detail.name)
            writeStrings(query.ignoredCommands.map { command -> command.name }.sorted())
            writeStrings(query.ignoredPatterns)
        }

        is Query.ComponentMetadata -> {
            writeText("component-metadata")
            writeText(query.name)
            writeText(query.componentKind.name)
        }
    }
}

internal fun Buffer.writeText(value: String) {
    val bytes = value.encodeToByteArray()
    writeInt(bytes.size)
    write(bytes)
}

internal fun Buffer.writeNullableText(value: String?) {
    if (value == null) {
        writeInt(-1)
    } else {
        writeText(value)
    }
}

internal fun Buffer.writeStrings(values: List<String>) {
    writeInt(values.size)
    values.forEach { value -> writeText(value) }
}

internal fun ByteString.fnv1aHex(): String = fnv1a().toString(HEX_RADIX).padStart(HASH_DIGITS, '0')

internal fun ByteString.fnv1a(): ULong {
    var hash = FNV_OFFSET
    for (index in 0 until size) {
        hash = mix(hash, this[index].toULong() and BYTE_MASK)
    }
    return hash
}

private fun mix(
    hash: ULong,
    value: ULong,
): ULong = (hash xor value) * FNV_PRIME

internal const val KEY_SCHEMA: String = "cartouche-cache-key/5"
private const val FNV_OFFSET: ULong = 0xcbf29ce484222325uL
private const val FNV_PRIME: ULong = 0x100000001b3uL
private const val BYTE_MASK: ULong = 0xFFuL
private const val HEX_RADIX: Int = 16
private const val HASH_DIGITS: Int = 16
