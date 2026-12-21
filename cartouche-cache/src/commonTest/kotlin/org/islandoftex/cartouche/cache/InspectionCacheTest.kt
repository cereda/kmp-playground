// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cache

import org.islandoftex.cartouche.ComponentKind
import org.islandoftex.cartouche.ControlSequence
import org.islandoftex.cartouche.DefinitionOrigin
import org.islandoftex.cartouche.FactResult
import org.islandoftex.cartouche.InspectionDiagnostic
import org.islandoftex.cartouche.InspectionFailureKind
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.QueryKind
import org.islandoftex.cartouche.QueryResult
import org.islandoftex.cartouche.SourceExcerpt
import org.islandoftex.cartouche.TeXTarget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class InspectionCacheTest {
    @Test
    fun `cache keys capture session and query and vary deterministically`() {
        val sequence = ControlSequence("section")
        val plain = InspectionCacheKey("engine", plainSession(), Query.Meaning(sequence))
        val latex = InspectionCacheKey("engine", latexSession(), Query.Meaning(sequence))
        val context = InspectionCacheKey("engine", contextSession(), Query.Meaning(sequence))
        val otherBackend = InspectionCacheKey("texdef", plainSession(), Query.Meaning(sequence))

        assertNotNull(plain.encodedBytes())
        assertEquals(
            plain.encodedBytes(),
            InspectionCacheKey("engine", plainSession(), Query.Meaning(sequence)).encodedBytes(),
        )
        assertTrue(plain.encodedBytes() != latex.encodedBytes())
        assertTrue(plain.encodedBytes() != context.encodedBytes())
        assertTrue(plain.encodedBytes() != otherBackend.encodedBytes())
        assertEquals(plain.encodedBytes().fnv1aHex().length, 16)

        val ignoredA =
            Query.DefinitionCatalog(
                ignoredCommands = setOf(ControlSequence("a"), ControlSequence("b")),
            )
        val ignoredB =
            Query.DefinitionCatalog(
                ignoredCommands = setOf(ControlSequence("b"), ControlSequence("a")),
            )
        assertEquals(
            InspectionCacheKey("engine", plainSession(), ignoredA).encodedBytes(),
            InspectionCacheKey("engine", plainSession(), ignoredB).encodedBytes(),
        )
    }

    @Test
    fun `cache keys include the temporary directory`() {
        val query = Query.Meaning(ControlSequence("section"))
        val withoutDirectory = InspectionCacheKey("engine", plainSession(), query)
        val firstDirectory =
            InspectionCacheKey("engine", plainSession().copy(temporaryDirectory = "/tmp/first"), query)
        val secondDirectory =
            InspectionCacheKey("engine", plainSession().copy(temporaryDirectory = "/tmp/second"), query)

        assertTrue(withoutDirectory.encodedBytes() != firstDirectory.encodedBytes())
        assertTrue(firstDirectory.encodedBytes() != secondDirectory.encodedBytes())
        assertEquals(
            firstDirectory.encodedBytes(),
            InspectionCacheKey("engine", plainSession().copy(temporaryDirectory = "/tmp/first"), query).encodedBytes(),
        )
    }

    @Test
    fun `cache keys include ConTeXt product and component dependencies and metadata kinds`() {
        val base = contextSession()
        val product =
            InspectionCacheKey(
                "engine",
                base,
                Query.ComponentMetadata("myproduct", ComponentKind.PRODUCT),
            )
        val component =
            InspectionCacheKey(
                "engine",
                base,
                Query.ComponentMetadata("mycomponent", ComponentKind.COMPONENT),
            )
        val withProduct =
            InspectionCacheKey(
                "engine",
                base.copy(
                    dependencies =
                        base.dependencies + org.islandoftex.cartouche.ProductDependency("other"),
                ),
                Query.Meaning(ControlSequence("section")),
            )
        val withComponent =
            InspectionCacheKey(
                "engine",
                base.copy(
                    dependencies =
                        base.dependencies + org.islandoftex.cartouche.ComponentDependency("other"),
                ),
                Query.Meaning(ControlSequence("section")),
            )

        assertTrue(product.encodedBytes() != component.encodedBytes())
        assertTrue(withProduct.encodedBytes() != withComponent.encodedBytes())
        assertTrue(
            withProduct.encodedBytes() !=
                InspectionCacheKey(
                    "engine",
                    base,
                    Query.Meaning(ControlSequence("section")),
                ).encodedBytes(),
        )
    }

    @Test
    fun `cache key names cover control sequences and environment endpoints`() {
        val sequence = ControlSequence("section")
        assertEquals(
            setOf("section"),
            InspectionCacheKey("engine", plainSession(), Query.Meaning(sequence)).names(),
        )
        assertEquals(
            setOf("section"),
            InspectionCacheKey("engine", plainSession(), Query.Inspect(sequence)).names(),
        )
        assertEquals(
            setOf("itemize", "enditemize"),
            InspectionCacheKey(
                "engine",
                plainSession(),
                Query.EnvironmentEndpoints("itemize"),
            ).names(),
        )
        assertEquals(
            setOf("itemize", "startitemize", "stopitemize"),
            InspectionCacheKey(
                "engine",
                contextSession(),
                Query.EnvironmentEndpoints("itemize"),
            ).names(),
        )
        assertTrue(
            InspectionCacheKey(
                "engine",
                plainSession(),
                Query.PGFKey("/key"),
            ).names().isEmpty(),
        )
        assertTrue(
            InspectionCacheKey(
                "engine",
                plainSession(),
                Query.DefinitionCatalog(),
            ).names().isEmpty(),
        )
        assertTrue(
            InspectionCacheKey(
                "engine",
                plainSession(),
                Query.ComponentMetadata("x", ComponentKind.PACKAGE),
            ).names().isEmpty(),
        )
    }

    @Test
    fun `every query result round trips through the codec`() {
        allQueryResults().forEach { result ->
            val decoded = decodeResult(result.query, encodeResult(result))
            assertEquals(result, decoded)
        }
    }

    @Test
    fun `corrupt or mismatched cached payloads decode as misses`() {
        val result = allQueryResults().first()
        val bytes = encodeResult(result)

        assertNull(decodeResult(Query.Value(ControlSequence("section")), bytes))
        assertNull(decodeResult(result.query, bytes.substring(0, bytes.size - 1)))
        assertNull(decodeResult(result.query, "garbage".encodeToByteArray().let { okio.ByteString.of(*it) }))
        assertNull(decodeResult(result.query, okio.ByteString.EMPTY))
        val trailing =
            okio
                .Buffer()
                .write(bytes)
                .writeByte(1)
                .readByteString()
        assertNull(decodeResult(result.query, trailing))
    }

    @Test
    fun `cached backend answers hits and delegates misses`() {
        val cache = InMemoryInspectionCache()
        val backend = RecordingBackend()
        val cached = CachedInspectionBackend(backend, cache)
        val session = plainSession()
        val query = Query.Meaning(ControlSequence("section"))

        val first = cached.execute(session, query)
        val second = cached.execute(session, query)

        assertEquals(first, second)
        assertEquals(1, backend.executions)
        assertEquals("recording", cached.name)
        assertEquals("1.2.3", cached.version())
        assertTrue(cached.isAvailable())
        assertEquals(QueryKind.MEANING, cached.capabilities().queries.single())
    }

    @Test
    fun `cached backend uses different keys for different sessions and queries`() {
        val cache = InMemoryInspectionCache()
        val backend = RecordingBackend()
        val cached = CachedInspectionBackend(backend, cache)

        cached.execute(plainSession(), Query.Meaning(ControlSequence("section")))
        cached.execute(plainSession(), Query.Value(ControlSequence("section")))
        cached.execute(contextSession(), Query.Meaning(ControlSequence("section")))

        assertEquals(3, backend.executions)
    }

    @Test
    fun `cached backend validates queries before consulting the cache`() {
        val cache = InMemoryInspectionCache()
        val backend = RecordingBackend()
        val cached = CachedInspectionBackend(backend, cache)

        assertFailsWith<org.islandoftex.cartouche.InvalidRequestException> {
            cached.execute(
                org.islandoftex.cartouche.InspectionSession(TeXTarget.Plain()),
                Query.PGFKey("/tikz/draw"),
            )
        }
        assertEquals(0, backend.executions)
    }

    @Test
    fun `cached backend caches deterministic failures but not environment failures`() {
        val cache = InMemoryInspectionCache()
        val notFound =
            RecordingBackend(
                result = { _, query ->
                    QueryResult.Failure(
                        query,
                        org.islandoftex.cartouche.InspectionDiagnostic(
                            InspectionFailureKind.NOT_FOUND,
                            "absent",
                            null,
                        ),
                    )
                },
            )
        val cachedNotFound = CachedInspectionBackend(notFound, cache)
        val query = Query.Meaning(ControlSequence("section"))
        cachedNotFound.execute(plainSession(), query)
        cachedNotFound.execute(plainSession(), query)
        assertEquals(1, notFound.executions)

        val toolFailure =
            RecordingBackend(
                result = { _, query ->
                    QueryResult.Failure(
                        query,
                        org.islandoftex.cartouche.InspectionDiagnostic(
                            InspectionFailureKind.TOOL_ERROR,
                            "failed",
                            null,
                        ),
                    )
                },
            )
        val cachedTool = CachedInspectionBackend(toolFailure, InMemoryInspectionCache())
        cachedTool.execute(plainSession(), query)
        cachedTool.execute(plainSession(), query)
        assertEquals(2, toolFailure.executions)
    }

    @Test
    fun `cached backend caches deterministic composite failures but not environment failures`() {
        val cache = InMemoryInspectionCache()
        val sequence = ControlSequence("section")
        val inspect = Query.Inspect(sequence)
        val notFound = InspectionDiagnostic(InspectionFailureKind.NOT_FOUND, "absent", null)
        val compile = InspectionDiagnostic(InspectionFailureKind.COMPILE_ERROR, "failed", 1)
        val deterministic =
            RecordingBackend(
                result = { _, query ->
                    QueryResult.Inspect(
                        query = query as Query.Inspect,
                        meaning = FactResult.Success("meaning"),
                        value = FactResult.Failure(notFound),
                        origin = FactResult.Success(DefinitionOrigin("defs.tex", "/tex/defs.tex")),
                        source = FactResult.Success(SourceExcerpt("src")),
                    )
                },
            )
        val cachedDeterministic = CachedInspectionBackend(deterministic, cache)
        cachedDeterministic.execute(plainSession(), inspect)
        cachedDeterministic.execute(plainSession(), inspect)
        assertEquals(1, deterministic.executions)

        val transient =
            RecordingBackend(
                result = { _, query ->
                    QueryResult.Inspect(
                        query = query as Query.Inspect,
                        meaning = FactResult.Failure(compile),
                        value = FactResult.Failure(compile),
                        origin = FactResult.Failure(compile),
                        source = FactResult.Failure(compile),
                    )
                },
            )
        val cachedTransient = CachedInspectionBackend(transient, InMemoryInspectionCache())
        cachedTransient.execute(plainSession(), inspect)
        cachedTransient.execute(plainSession(), inspect)
        assertEquals(2, transient.executions)
    }

    @Test
    fun `cache policy checks environment endpoint and PGF facts`() {
        val notFound = InspectionDiagnostic(InspectionFailureKind.NOT_FOUND, "absent", null)
        val missing = InspectionDiagnostic(InspectionFailureKind.MISSING_ASSET, "missing", null)
        val endpoint =
            QueryResult.EnvironmentEndpoint(
                ControlSequence("quote"),
                FactResult.Success("meaning"),
                FactResult.Failure(notFound),
                FactResult.Success(SourceExcerpt("src")),
            )
        val environmentQuery = Query.EnvironmentEndpoints("quote")
        assertTrue(shouldCache(QueryResult.EnvironmentEndpoints(environmentQuery, endpoint, endpoint)))
        val failingEndpoint = endpoint.copy(origin = FactResult.Failure(missing))
        assertFalse(shouldCache(QueryResult.EnvironmentEndpoints(environmentQuery, endpoint, failingEndpoint)))

        val pgf =
            QueryResult.PGFKey(
                Query.PGFKey("/key"),
                ControlSequence("handler"),
                FactResult.Success("meaning"),
                FactResult.Failure(notFound),
                FactResult.Success(SourceExcerpt("src")),
            )
        assertTrue(shouldCache(pgf))
        assertFalse(shouldCache(pgf.copy(origin = FactResult.Failure(missing))))

        val notApplicable =
            QueryResult.Inspect(
                Query.Inspect(ControlSequence("par")),
                FactResult.Success("meaning"),
                FactResult.NotApplicable("value not applicable"),
                FactResult.Success(DefinitionOrigin("defs.tex", "/tex/defs.tex")),
                FactResult.Success(SourceExcerpt("src")),
            )
        assertTrue(shouldCache(notApplicable))
    }

    @Test
    fun `cached backend degrades cache failures to misses and skipped writes`() {
        val throwing =
            object : InspectionCache {
                override fun get(key: InspectionCacheKey): QueryResult? = error("get failed")

                override fun put(
                    key: InspectionCacheKey,
                    result: QueryResult,
                ) {
                    error("put failed")
                }

                override fun contains(controlSequence: ControlSequence): Boolean = false

                override fun invalidate(controlSequence: ControlSequence): Int = 0

                override fun invalidateAll() = Unit

                override val size: Int = 0
            }
        val backend = RecordingBackend()
        val cached = CachedInspectionBackend(backend, throwing)
        val result = cached.execute(plainSession(), Query.Meaning(ControlSequence("section")))

        assertIs<QueryResult.Meaning>(result)
        assertEquals(1, backend.executions)
    }

    @Test
    fun `in memory cache honors ttl and invalidation`() {
        val time = FakeTimeSource()
        val cache =
            InMemoryInspectionCache(
                timeToLive = kotlin.time.Duration.parse("1h"),
                maxBytes = 10_000,
                timeSource = time,
            )
        val sequence = ControlSequence("section")
        val key = InspectionCacheKey("engine", plainSession(), Query.Meaning(sequence))
        val result = QueryResult.Meaning(Query.Meaning(sequence), "meaning")

        assertNull(cache.get(key))
        assertTrue(!cache.contains(sequence))
        cache.put(key, result)
        assertEquals(result, cache.get(key))
        assertTrue(cache.contains(sequence))
        assertEquals(1, cache.size)
        assertEquals(1, cache.invalidate(sequence))
        assertNull(cache.get(key))
        assertEquals(0, cache.invalidate(sequence))

        cache.put(key, result)
        time.advance(kotlin.time.Duration.parse("2h"))
        assertNull(cache.get(key))
        assertEquals(0, cache.size)
        assertTrue(!cache.contains(sequence))

        cache.put(key, result)
        cache.invalidateAll()
        assertEquals(0, cache.size)
    }

    @Test
    fun `in memory cache evicts least recently used entries over budget`() {
        val sequence = ControlSequence("a")
        val keyA = InspectionCacheKey("engine", plainSession(), Query.Meaning(sequence))
        val keyB = InspectionCacheKey("engine", plainSession(), Query.Meaning(ControlSequence("b")))
        val keyC = InspectionCacheKey("engine", plainSession(), Query.Meaning(ControlSequence("c")))
        val result = QueryResult.Meaning(Query.Meaning(sequence), "a".repeat(200))
        val cache = InMemoryInspectionCache(maxBytes = encodeResult(result).size.toLong() * 2)

        cache.put(keyA, QueryResult.Meaning(Query.Meaning(sequence), "a".repeat(200)))
        cache.put(keyB, QueryResult.Meaning(Query.Meaning(ControlSequence("b")), "b".repeat(200)))
        assertEquals(2, cache.size)
        assertEquals(
            QueryResult.Meaning(Query.Meaning(sequence), "a".repeat(200)),
            cache.get(keyA),
        )
        cache.put(keyC, QueryResult.Meaning(Query.Meaning(ControlSequence("c")), "c".repeat(200)))
        assertTrue(cache.size <= 2)
        assertNotNull(cache.get(keyC))
        assertNull(cache.get(keyB))
    }

    @Test
    fun `in memory cache rejects invalid configuration`() {
        assertFailsWith<IllegalArgumentException> {
            InMemoryInspectionCache(timeToLive = kotlin.time.Duration.ZERO)
        }
        assertFailsWith<IllegalArgumentException> {
            InMemoryInspectionCache(maxBytes = 0L)
        }
    }
}
