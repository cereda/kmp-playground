// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cache

import kotlinx.coroutines.runBlocking
import okio.FileSystem
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import org.islandoftex.cartouche.ComponentDependency
import org.islandoftex.cartouche.ComponentKind
import org.islandoftex.cartouche.ControlSequence
import org.islandoftex.cartouche.DefinitionOrigin
import org.islandoftex.cartouche.DocumentClass
import org.islandoftex.cartouche.EnvironmentFileDependency
import org.islandoftex.cartouche.InputDependency
import org.islandoftex.cartouche.InspectionDiagnostic
import org.islandoftex.cartouche.InspectionFailureKind
import org.islandoftex.cartouche.InspectionSession
import org.islandoftex.cartouche.ModuleDependency
import org.islandoftex.cartouche.PackageDependency
import org.islandoftex.cartouche.ProductDependency
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.QueryResult
import org.islandoftex.cartouche.SourceExcerpt
import org.islandoftex.cartouche.TeXTarget
import org.islandoftex.treasuremap.OpenMode
import org.islandoftex.treasuremap.Storage
import org.islandoftex.treasuremap.collection
import org.islandoftex.treasuremap.treasureMap
import org.islandoftex.treasuremap.use
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TreasureMapInspectionCacheTest {
    private val sequence = ControlSequence("section")
    private val key = InspectionCacheKey("engine", plainSession(), Query.Meaning(sequence))
    private val result = QueryResult.Meaning(Query.Meaning(sequence), "macro:->body")

    private fun writeDir(
        files: FileSystem,
        path: String,
    ) {
        files.createDirectories(path.toPath())
    }

    private fun corruptEntry(
        marker: String,
        schemaVersion: Int,
        keyBytes: String,
    ): StoredInspectionEntry =
        StoredInspectionEntry(
            marker = marker,
            schemaVersion = schemaVersion,
            key = keyBytes,
            payload = "!!",
            names = listOf("section"),
            backendVersion = "",
            stamps = emptyMap(),
        )

    private fun writeFile(
        files: FileSystem,
        path: String,
        text: String,
    ) {
        val target = path.toPath()
        target.parent?.let(files::createDirectories)
        files.write(target) { writeUtf8(text) }
    }

    private fun cache(
        files: FileSystem = SynchronizedFileSystem(FakeFileSystem()),
        directory: String = "/cache",
    ): TreasureMapInspectionCache = TreasureMapInspectionCache(directory, files)

    @Test
    fun `a fresh TreasureMap cache is a miss and put round trips`() {
        val cache = cache()

        assertNull(cache.get(key, "backend-1"))
        assertEquals(0, cache.size)
        assertEquals(0L, cache.diskSize())

        cache.put(key, result, "backend-1")

        assertEquals(result, cache.get(key, "backend-1"))
        assertEquals(1, cache.size)
        assertTrue(cache.contains(sequence))
        assertFalse(cache.contains(ControlSequence("other")))
        assertTrue(cache.diskSize() > 0L)
    }

    @Test
    fun `TreasureMap cache separates sessions differing only by temporary directory`() {
        val cache = cache()
        val firstKey =
            InspectionCacheKey(
                "engine",
                plainSession().copy(temporaryDirectory = "/tmp/first"),
                Query.Meaning(sequence),
            )
        val secondKey =
            InspectionCacheKey(
                "engine",
                plainSession().copy(temporaryDirectory = "/tmp/second"),
                Query.Meaning(sequence),
            )

        cache.put(firstKey, result, "backend-1")

        assertEquals(result, cache.get(firstKey, "backend-1"))
        assertNull(cache.get(secondKey, "backend-1"))
    }

    @Test
    fun `TreasureMap cache round trips every query result`() {
        val files = SynchronizedFileSystem(FakeFileSystem())
        writeFile(files, "/tex/defs.tex", "body")
        val cache = cache(files)
        allQueryResults().forEachIndexed { index, answer ->
            val currentKey =
                InspectionCacheKey(
                    "engine",
                    plainSession(),
                    when (index % 4) {
                        0 -> Query.Meaning(ControlSequence("q$index"))
                        1 -> Query.Value(ControlSequence("q$index"))
                        2 -> Query.Origin(ControlSequence("q$index"))
                        else -> Query.Source(ControlSequence("q$index"))
                    },
                )
            val matching =
                when (val query = currentKey.query) {
                    is Query.Meaning -> QueryResult.Meaning(query, answer.toString())
                    is Query.Value -> QueryResult.Value(query, answer.toString())
                    is Query.Origin -> QueryResult.Origin(query, DefinitionOrigin("defs.tex", "/tex/defs.tex"))
                    else -> QueryResult.Source(query as Query.Source, SourceExcerpt("text", null))
                }
            cache.put(currentKey, matching, "backend-1")
            assertEquals(matching, cache.get(currentKey, "backend-1"))
        }
        allQueryResults().forEach { answer ->
            val currentKey = InspectionCacheKey("engine", plainSession(), answer.query)
            cache.put(currentKey, answer, "backend-1")
            assertEquals(answer, cache.get(currentKey, "backend-1"))
        }
    }

    @Test
    @Suppress("LongMethod")
    fun `all dependency and metadata kinds contribute stamp candidates`() {
        val files = SynchronizedFileSystem(FakeFileSystem())
        val cache = cache(files)
        writeFile(files, "/work/input.tex", "input")
        writeFile(files, "/work/env.tex", "env")
        writeFile(files, "/work/product.tex", "product")
        writeFile(files, "/work/component.tex", "component")
        writeFile(files, "/work/pkg.sty", "package")
        writeFile(files, "/work/article.cls", "class")
        writeDir(files, "/work/module-dir")
        val sessions =
            listOf(
                InspectionSession(TeXTarget.Plain(), dependencies = listOf(InputDependency("/work/input.tex"))),
                InspectionSession(
                    TeXTarget.LaTeX(),
                    documentClass = DocumentClass("article"),
                    dependencies = listOf(PackageDependency("pkg", "fleqn")),
                ),
                InspectionSession(
                    TeXTarget.Context(),
                    dependencies =
                        listOf(
                            ModuleDependency("mymodule"),
                            EnvironmentFileDependency("/work/env.tex"),
                            ProductDependency("/work/product.tex"),
                            ComponentDependency("/work/component.tex"),
                        ),
                ),
            )
        sessions.forEach { session ->
            val currentKey = InspectionCacheKey("engine", session, Query.Meaning(sequence))
            cache.put(currentKey, result, "backend-1")
            assertEquals(result, cache.get(currentKey, "backend-1"))
        }
        val queries =
            listOf(
                Query.ComponentMetadata("pkg", ComponentKind.PACKAGE) to ComponentKind.PACKAGE,
                Query.ComponentMetadata("article", ComponentKind.CLASS) to ComponentKind.CLASS,
                Query.ComponentMetadata("product", ComponentKind.PRODUCT) to ComponentKind.PRODUCT,
                Query.ComponentMetadata("component", ComponentKind.COMPONENT) to ComponentKind.COMPONENT,
            )
        queries.forEach { (query, _) ->
            val target =
                if (query.componentKind == ComponentKind.PACKAGE || query.componentKind == ComponentKind.CLASS) {
                    TeXTarget.LaTeX()
                } else {
                    TeXTarget.Context()
                }
            val currentKey = InspectionCacheKey("engine", InspectionSession(target), query)
            val failure =
                QueryResult.Failure(
                    query,
                    InspectionDiagnostic(InspectionFailureKind.NOT_FOUND, "absent", null),
                )
            cache.put(currentKey, failure, "backend-1")
            assertEquals(failure, cache.get(currentKey, "backend-1"))
        }
        val pgfQuery = Query.PGFKey("/tikz/x")
        val pgfKey = InspectionCacheKey("engine", InspectionSession(TeXTarget.LaTeX()), pgfQuery)
        val pgfFailure =
            QueryResult.Failure(pgfQuery, InspectionDiagnostic(InspectionFailureKind.NOT_FOUND, "absent", null))
        cache.put(pgfKey, pgfFailure, "backend-1")
        assertEquals(pgfFailure, cache.get(pgfKey, "backend-1"))
        val texxed =
            InspectionCacheKey(
                "engine",
                InspectionSession(TeXTarget.Plain(), dependencies = listOf(InputDependency("/work/input.tex"))),
                Query.Meaning(sequence),
            )
        cache.put(texxed, result, "backend-1")
        assertEquals(result, cache.get(texxed, "backend-1"))
    }

    @Test
    @Suppress("LongMethod")
    fun `directories and malformed stored entries are treated as misses and pruned`() {
        val files = SynchronizedFileSystem(FakeFileSystem())
        writeDir(files, "/work/dir")
        val dirSession = InspectionSession(TeXTarget.Plain(), dependencies = listOf(InputDependency("/work/dir")))
        val dirKey = InspectionCacheKey("engine", dirSession, Query.Meaning(sequence))
        val cache = cache(files)
        cache.put(dirKey, result, "backend-1")
        assertEquals(result, cache.get(dirKey, "backend-1"))

        val malformedKey = InspectionCacheKey("engine", plainSession(), Query.Meaning(ControlSequence("bad")))
        val malformed =
            listOf(
                StoredInspectionEntry(
                    "wrong-marker",
                    TreasureMapInspectionCache.SCHEMA,
                    "bad",
                    "bad",
                    emptyList(),
                    "",
                    emptyMap(),
                ),
                StoredInspectionEntry(
                    "cartouche-cache-treasuremap/1",
                    99,
                    "bad",
                    "bad",
                    emptyList(),
                    "",
                    emptyMap(),
                ),
                StoredInspectionEntry(
                    "cartouche-cache-treasuremap/1",
                    TreasureMapInspectionCache.SCHEMA,
                    "!!!",
                    "bad",
                    listOf("bad"),
                    "",
                    emptyMap(),
                ),
                StoredInspectionEntry(
                    "cartouche-cache-treasuremap/1",
                    TreasureMapInspectionCache.SCHEMA,
                    "bad",
                    "!!!",
                    listOf("bad"),
                    "",
                    emptyMap(),
                ),
                StoredInspectionEntry(
                    "cartouche-cache-treasuremap/1",
                    TreasureMapInspectionCache.SCHEMA,
                    key.encodedBytes().base64(),
                    "!!!",
                    listOf("section"),
                    "backend-1",
                    emptyMap(),
                ),
            )
        runBlocking {
            treasureMap(Storage.directory(files, "/cache".toPath())) {
                openMode = OpenMode.ReadWrite
            }.use { db ->
                val entries =
                    db.collection<StoredInspectionEntry>(
                        "entries",
                        schemaVersion = TreasureMapInspectionCache.SCHEMA,
                    )
                malformed.forEachIndexed { index, entry ->
                    entries.put("bad-$index", entry)
                }
                entries.put("malformed-key", malformed[4].copy(payload = encodeResult(result).base64()))
            }
        }
        assertNull(cache.get(malformedKey, "backend-1"))
        assertEquals(0, cache.invalidate(ControlSequence("absent")))
        val pruned = cache.prune()
        assertTrue(pruned >= 5)
    }

    @Test
    fun `corrupt entries stored under a matching id are misses`() {
        val files = SynchronizedFileSystem(FakeFileSystem())
        val cache = cache(files)
        val keyBytes = key.encodedBytes().base64()
        val entries =
            listOf(
                corruptEntry("wrong", 1, keyBytes),
                corruptEntry("cartouche-cache-treasuremap/1", 99, keyBytes),
                corruptEntry("cartouche-cache-treasuremap/1", 1, "wrong"),
                corruptEntry("cartouche-cache-treasuremap/1", 1, keyBytes),
            )
        runBlocking {
            treasureMap(Storage.directory(files, "/cache".toPath())) {
                openMode = OpenMode.ReadWrite
            }.use { db ->
                val collection =
                    db.collection<StoredInspectionEntry>(
                        "entries",
                        schemaVersion = TreasureMapInspectionCache.SCHEMA,
                    )
                entries.forEachIndexed { index, entry ->
                    val currentKey =
                        InspectionCacheKey(
                            "engine",
                            plainSession(),
                            Query.Meaning(ControlSequence("bad$index")),
                        )
                    collection.put(
                        currentKey.fileHash(),
                        entry.copy(
                            key =
                                if (index ==
                                    2
                                ) {
                                    "wrong"
                                } else {
                                    currentKey.encodedBytes().base64()
                                },
                            backendVersion = "",
                        ),
                    )
                }
                collection.put(key.fileHash(), entries[3])
            }
        }
        assertNull(cache.get(key, ""))
        assertFalse(cache.contains(sequence))
        assertEquals(5, cache.prune())
    }

    @Test
    fun `locked writes degrade clear invalidate and contains`() {
        val files = SynchronizedFileSystem(FakeFileSystem())
        val cache = cache(files)
        cache.put(key, result, "backend-1")
        val db =
            runBlocking {
                treasureMap(Storage.directory(files, "/cache".toPath())) { openMode = OpenMode.ReadWrite }
            }
        try {
            cache.put(key, result, "backend-1")
            assertEquals(0, cache.clear())
            assertEquals(0, cache.invalidate(sequence))
            assertFalse(cache.contains(sequence))
        } finally {
            runBlocking { db.close() }
        }
    }

    @Test
    fun `backend version and schema markers invalidate reads`() {
        val cache = cache()
        cache.put(key, result, "backend-1")

        assertNull(cache.get(key, "backend-2"))
        assertNull(cache.get(key))
        assertEquals(result, cache.get(key, "backend-1"))
    }

    @Test
    fun `resolved stamp paths invalidate entries when their files change`() {
        val files = SynchronizedFileSystem(FakeFileSystem())
        writeFile(files, "/tex/resolved.sty", "one")
        val cache = cache(files)

        cache.put(key, result, "backend-1", listOf("/tex/resolved.sty"))
        assertEquals(result, cache.get(key, "backend-1"))

        writeFile(files, "/tex/resolved.sty", "two")
        assertNull(cache.get(key, "backend-1"))
        assertEquals(1, cache.prune())
    }

    @Test
    fun `cached backend passes resolved stamp paths to the persistent cache`() {
        val files = SynchronizedFileSystem(FakeFileSystem())
        writeFile(files, "/tex/resolved.sty", "one")
        val cache = cache(files)
        val backend =
            RecordingBackend().apply {
                stampPaths = { _, _ -> listOf("/tex/resolved.sty") }
            }
        val cached = CachedInspectionBackend(backend, cache)
        val query = Query.Meaning(sequence)

        assertIs<QueryResult.Meaning>(cached.execute(plainSession(), query))
        assertEquals(1, backend.executions)

        assertIs<QueryResult.Meaning>(cached.execute(plainSession(), query))
        assertEquals(1, backend.executions)

        writeFile(files, "/tex/resolved.sty", "two")
        assertIs<QueryResult.Meaning>(cached.execute(plainSession(), query))
        assertEquals(2, backend.executions)
    }

    @Test
    fun `matching input stamp serves and a changed stamp misses`() {
        val files = SynchronizedFileSystem(FakeFileSystem())
        writeFile(files, "/work/input.tex", "one")
        val session =
            InspectionSession(
                target = TeXTarget.Plain(),
                dependencies = listOf(InputDependency("/work/input.tex")),
            )
        val inputKey = InspectionCacheKey("engine", session, Query.Meaning(sequence))
        val cache = cache(files)
        cache.put(inputKey, result, "backend-1")

        assertEquals(result, cache.get(inputKey, "backend-1"))
        writeFile(files, "/work/input.tex", "changed")
        assertNull(cache.get(inputKey, "backend-1"))
        assertEquals(1, cache.prune())
        assertNull(cache.get(inputKey, "backend-1"))
    }

    @Test
    fun `a newly appearing input invalidates a stored missing stamp`() {
        val files = SynchronizedFileSystem(FakeFileSystem())
        val session =
            InspectionSession(
                target = TeXTarget.Plain(),
                dependencies = listOf(InputDependency("/work/input.tex")),
            )
        val inputKey = InspectionCacheKey("engine", session, Query.Meaning(sequence))
        val cache = cache(files)
        cache.put(inputKey, result, "backend-1")

        writeFile(files, "/work/input.tex", "new")
        assertNull(cache.get(inputKey, "backend-1"))
        assertEquals(1, cache.prune())
    }

    @Test
    fun `relative stamp candidates are anchored to the writing working directory`() {
        val fake = FakeFileSystem()
        fake.createDirectories("/first".toPath())
        fake.workingDirectory = "/first".toPath()
        val files = SynchronizedFileSystem(fake)
        writeFile(files, "/first/article.cls", "one")
        val session =
            InspectionSession(
                target = TeXTarget.LaTeX(),
                documentClass = DocumentClass("article"),
            )
        val classKey = InspectionCacheKey("engine", session, Query.Meaning(sequence))
        val cache = cache(files)
        cache.put(classKey, result, "backend-1")

        assertEquals(setOf("/first/article.cls"), storedStamps(files, classKey).keys)

        writeFile(files, "/second/article.cls", "different")
        fake.workingDirectory = "/second".toPath()
        assertEquals(result, cache.get(classKey, "backend-1"))
        writeFile(files, "/first/article.cls", "changed")
        assertNull(cache.get(classKey, "backend-1"))
    }

    @Test
    fun `windows drive stamp paths are normalized as absolute`() {
        val fake = FakeFileSystem()
        fake.createDirectories("/first".toPath())
        fake.workingDirectory = "/first".toPath()
        val files = SynchronizedFileSystem(fake)
        val query = Query.Origin(sequence)
        val originKey = InspectionCacheKey("engine", plainSession(), query)
        val origin = QueryResult.Origin(query, DefinitionOrigin("defs.sty", "C:/tex/defs.sty"))
        val cache = cache(files)
        cache.put(originKey, origin, "backend-1")

        assertEquals(setOf("C:\\tex\\defs.sty"), storedStamps(files, originKey).keys)
    }

    @Test
    fun `missing relative stamp candidates follow the anchored directory`() {
        val fake = FakeFileSystem()
        fake.createDirectories("/first".toPath())
        fake.workingDirectory = "/first".toPath()
        val files = SynchronizedFileSystem(fake)
        val session =
            InspectionSession(
                target = TeXTarget.LaTeX(),
                documentClass = DocumentClass("article"),
            )
        val classKey = InspectionCacheKey("engine", session, Query.Meaning(sequence))
        val cache = cache(files)
        cache.put(classKey, result, "backend-1")

        writeFile(files, "/second/article.cls", "elsewhere")
        fake.workingDirectory = "/second".toPath()
        assertEquals(result, cache.get(classKey, "backend-1"))
        writeFile(files, "/first/article.cls", "here")
        assertNull(cache.get(classKey, "backend-1"))
    }

    private fun storedStamps(
        files: FileSystem,
        key: InspectionCacheKey,
    ): Map<String, StoredCacheStamp> =
        runBlocking {
            treasureMap(Storage.directory(files, "/cache".toPath())) {
                openMode = OpenMode.ReadOnly
            }.use { db ->
                val entry =
                    db
                        .collection<StoredInspectionEntry>(
                            "entries",
                            schemaVersion = TreasureMapInspectionCache.SCHEMA,
                        ).get(key.fileHash())
                requireNotNull(entry).stamps
            }
        }

    @Test
    fun `result origin files participate in stamp validation`() {
        val files = SynchronizedFileSystem(FakeFileSystem())
        writeFile(files, "/tex/defs.sty", "body")
        val originKey =
            InspectionCacheKey(
                "engine",
                plainSession(),
                Query.Origin(sequence),
            )
        val originResult =
            QueryResult.Origin(
                Query.Origin(sequence),
                DefinitionOrigin("defs.sty", "/tex/defs.sty"),
            )
        val cache = cache(files)
        cache.put(originKey, originResult, "backend-1")

        assertEquals(originResult, cache.get(originKey, "backend-1"))
        writeFile(files, "/tex/defs.sty", "different body")
        assertNull(cache.get(originKey, "backend-1"))
        assertEquals(1, cache.prune())
    }

    @Test
    fun `contains invalidate invalidateAll and clear manage entries`() {
        val cache = cache()
        val valueKey =
            InspectionCacheKey("engine", plainSession(), Query.Value(sequence))
        cache.put(key, result, "backend-1")
        cache.put(valueKey, QueryResult.Value(Query.Value(sequence), "1pt"), "backend-1")
        assertEquals(2, cache.size)

        assertTrue(cache.contains(sequence))
        assertEquals(2, cache.invalidate(sequence))
        assertEquals(0, cache.size)

        cache.put(key, result, "backend-1")
        assertEquals(1, cache.clear())
        assertEquals(0, cache.size)
        assertFalse(cache.contains(sequence))
    }

    @Test
    fun `invalidateAll delegates to clear and a read-only miss does not create storage`() {
        val files = SynchronizedFileSystem(FakeFileSystem())
        val cache = cache(files)
        assertNull(cache.get(key, "backend-1"))
        assertEquals(0, cache.size)
        assertNull(files.metadataOrNull("/cache".toPath()))
        assertEquals(0, cache.clear())

        cache.put(key, result, "backend-1")
        cache.invalidateAll()
        assertEquals(0, cache.size)
    }

    @Test
    fun `a read-only lookup leaves stale entries for prune`() {
        val files = SynchronizedFileSystem(FakeFileSystem())
        writeFile(files, "/work/input.tex", "one")
        val session =
            InspectionSession(
                target = TeXTarget.Plain(),
                dependencies = listOf(InputDependency("/work/input.tex")),
            )
        val inputKey = InspectionCacheKey("engine", session, Query.Meaning(sequence))
        val cache = cache(files)
        cache.put(inputKey, result, "backend-1")
        writeFile(files, "/work/input.tex", "two")

        assertNull(cache.get(inputKey, "backend-1"))
        assertEquals(1, cache.prune())
        assertEquals(0, cache.prune())
    }

    @Test
    fun `a writer claim conflict degrades without throwing`() {
        val files = SynchronizedFileSystem(FakeFileSystem())
        val cache = cache(files)
        val db =
            runBlocking {
                treasureMap(Storage.directory(files, "/cache".toPath())) {
                    openMode = OpenMode.ReadWrite
                }
            }
        try {
            cache.put(key, result, "backend-1")
            assertNull(cache.get(key, "backend-1"))
            assertEquals(0, cache.prune())
        } finally {
            runBlocking { db.close() }
        }
        cache.put(key, result, "backend-1")
        assertEquals(result, cache.get(key, "backend-1"))
    }

    @Test
    fun `an unusable cache path self-heals on write`() {
        val files = SynchronizedFileSystem(FakeFileSystem())
        writeFile(files, "/cache", "not a database")
        val cache = cache(files)

        assertNull(cache.get(key, "backend-1"))
        cache.put(key, result, "backend-1")
        assertEquals(result, cache.get(key, "backend-1"))
        assertEquals(1, cache.size)
    }

    @Test
    fun `operations on an absent cache degrade and disk size ignores directories`() {
        val files = SynchronizedFileSystem(FakeFileSystem())
        val cache = cache(files)
        assertEquals(0, cache.invalidate(sequence))
        assertEquals(0, cache.prune())
        assertFalse(cache.contains(sequence))
        assertEquals(0, cache.size)
        assertEquals(0L, cache.diskSize())

        files.createDirectories("/cache/nested".toPath())
        writeFile(files, "/cache/nested/entry", "12345")
        assertEquals(5L, cache.diskSize())
    }

    @Test
    fun `cache requires a nonblank directory`() {
        kotlin.test.assertFailsWith<IllegalArgumentException> {
            TreasureMapInspectionCache(" ")
        }
    }
}
