// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cache

import okio.Buffer
import okio.ByteString
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import org.islandoftex.cartouche.ControlSequence
import org.islandoftex.cartouche.DefinitionOrigin
import org.islandoftex.cartouche.InspectionDiagnostic
import org.islandoftex.cartouche.InspectionFailureKind
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.QueryResult
import org.islandoftex.cartouche.SourceExcerpt
import org.islandoftex.cartouche.SourceLocation
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

class FileInspectionCacheTest {
    private fun cache(
        files: FakeFileSystem = FakeFileSystem().also { it.createDirectories("/cache".toPath()) },
        clock: FakeWallClock = FakeWallClock(),
        timeToLive: kotlin.time.Duration = 24.hours,
        maxBytes: Long = 64L * 1024 * 1024,
    ): FileInspectionCache = FileInspectionCache("/cache", timeToLive, maxBytes, clock, files)

    private val sequence = ControlSequence("section")
    private val key =
        InspectionCacheKey("engine", plainSession(), Query.Meaning(sequence))
    private val result = QueryResult.Meaning(Query.Meaning(sequence), "macro:->body")

    @Test
    fun `file cache stores reads and separates keys`() {
        val files = FakeFileSystem().also { it.createDirectories("/cache".toPath()) }
        val cache = cache(files = files)
        val otherKey =
            InspectionCacheKey("engine", plainSession(), Query.Value(sequence))

        assertNull(cache.get(key))
        assertNull(cache.get(otherKey))
        cache.put(key, result)

        assertEquals(result, cache.get(key))
        assertNull(cache.get(otherKey))
        assertEquals(1, cache.size)
        assertTrue(cache.contains(sequence))
        assertTrue(!cache.contains(ControlSequence("other")))
        assertTrue(files.listOrNull("/cache".toPath()).orEmpty().none { it.name.endsWith(".tmp") })
    }

    @Test
    fun `file cache separates sessions differing only by temporary directory`() {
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

        cache.put(firstKey, result)

        assertEquals(result, cache.get(firstKey))
        assertNull(cache.get(secondKey))
    }

    @Test
    fun `file cache round trips complex answers`() {
        val cache = cache()
        allQueryResults().forEachIndexed { index, result ->
            val key =
                InspectionCacheKey(
                    "engine",
                    plainSession(),
                    when (index % 4) {
                        0 -> Query.Meaning(ControlSequence("s$index"))
                        1 -> Query.Value(ControlSequence("s$index"))
                        2 -> Query.Origin(ControlSequence("s$index"))
                        else -> Query.Source(ControlSequence("s$index"))
                    },
                )
            val matching =
                when (val query = key.query) {
                    is Query.Meaning -> {
                        QueryResult.Meaning(query, result.toString())
                    }

                    is Query.Value -> {
                        QueryResult.Value(query, result.toString())
                    }

                    is Query.Origin -> {
                        QueryResult.Origin(query, DefinitionOrigin("a", "/a"))
                    }

                    else -> {
                        QueryResult.Source(
                            query as Query.Source,
                            SourceExcerpt("text", SourceLocation("/a", 2)),
                        )
                    }
                }
            cache.put(key, matching)
            assertEquals(matching, cache.get(key))
        }
    }

    @Test
    fun `file cache expires stale entries`() {
        val files = FakeFileSystem().also { it.createDirectories("/cache".toPath()) }
        val clock = FakeWallClock()
        val cache = cache(files, clock, timeToLive = 1.hours)
        cache.put(key, result)
        clock.advance(2.hours)

        assertNull(cache.get(key))
        assertEquals(0, cache.size)
        assertTrue(!cache.contains(sequence))
    }

    @Test
    fun `file cache rejects corrupt or mismatched entries`() {
        val files = FakeFileSystem().also { it.createDirectories("/cache".toPath()) }
        val cache = cache(files = files)
        cache.put(key, result)
        val path = files.list("/cache".toPath()).single { it.name.endsWith(".cache") }

        files.write(path) { writeUtf8("corrupt") }
        assertNull(cache.get(key))

        cache.put(key, result)
        val bytes = files.read(path) { readByteString() }
        val truncated = okio.Buffer().write(bytes).readByteString((bytes.size - 2).toLong())
        files.write(path) { write(truncated) }
        assertNull(cache.get(key))

        cache.put(key, result)
        val collisionKey =
            InspectionCacheKey("other", plainSession(), Query.Meaning(sequence))
        // A file stored for one key cannot be served for a differently named key.
        val collisionPath =
            "/cache/" + collisionKey.fileHash() + ".cache"
        files.write(collisionPath.toPath()) { write(truncated) }
        assertNull(cache.get(collisionKey))
    }

    @Test
    fun `file cache invalidates by control sequence and clear all`() {
        val cache = cache()
        val otherKey =
            InspectionCacheKey("engine", plainSession(), Query.Value(ControlSequence("other")))
        cache.put(key, result)
        cache.put(otherKey, QueryResult.Value(Query.Value(ControlSequence("other")), "1pt"))

        assertEquals(0, cache.invalidate(ControlSequence("absent")))
        assertEquals(1, cache.invalidate(sequence))
        assertNull(cache.get(key))
        assertNotNull(cache.get(otherKey))
        assertTrue(!cache.contains(sequence))

        cache.put(key, result)
        cache.invalidateAll()
        assertEquals(0, cache.size)
        assertNull(cache.get(key))
    }

    @Test
    fun `file cache evicts entries over budget`() {
        val files = FakeFileSystem().also { it.createDirectories("/cache".toPath()) }
        val clock = FakeWallClock()
        val firstKey = InspectionCacheKey("engine", plainSession(), Query.Meaning(ControlSequence("a")))
        val secondKey = InspectionCacheKey("engine", plainSession(), Query.Meaning(ControlSequence("b")))
        val thirdKey = InspectionCacheKey("engine", plainSession(), Query.Meaning(ControlSequence("c")))
        val cache = cache(files, clock, maxBytes = 700)

        cache.put(firstKey, QueryResult.Meaning(Query.Meaning(ControlSequence("a")), "x".repeat(500)))
        clock.advance(1.minutes)
        cache.put(secondKey, QueryResult.Meaning(Query.Meaning(ControlSequence("b")), "y".repeat(500)))
        clock.advance(1.minutes)
        cache.put(thirdKey, QueryResult.Meaning(Query.Meaning(ControlSequence("c")), "z".repeat(500)))

        val total =
            files.list("/cache".toPath()).sumOf { path -> files.metadata(path).size ?: 0L }
        assertTrue(total <= 700, "total=$total")
        assertNotNull(cache.get(thirdKey))
    }

    @Test
    fun `file cache rejects entries larger than the budget and degrades write failures`() {
        val files = FakeFileSystem().also { it.createDirectories("/cache".toPath()) }
        val cache = cache(files, maxBytes = 10)
        cache.put(key, result)
        assertNull(cache.get(key))

        val blocked = FakeFileSystem()
        blocked.write("/cache".toPath()) { writeUtf8("not a directory") }
        val failing = cache(files = blocked)
        failing.put(key, result)
        assertNull(failing.get(key))
        assertEquals(0, failing.size)
        assertTrue(!failing.contains(sequence))
        assertEquals(0, failing.invalidate(sequence))
        failing.invalidateAll()
    }

    @Test
    fun `file cache rejects mismatched corrupt oversized and temporary files`() {
        val files = FakeFileSystem().also { it.createDirectories("/cache".toPath()) }
        val cache = cache(files = files)
        cache.put(key, result)
        val stored = files.list("/cache".toPath()).single { path -> path.name.endsWith(".cache") }
        val bytes = files.read(stored) { readByteString() }
        val otherKey = InspectionCacheKey("engine", plainSession(), Query.Value(sequence))
        val mismatchedPath = "/cache/${otherKey.fileHash()}.cache".toPath()
        files.write(mismatchedPath) { write(bytes) }
        assertNull(cache.get(otherKey))
        files.delete(mismatchedPath)

        val corruptPath = "/cache/${otherKey.fileHash()}.cache".toPath()
        files.write(corruptPath) { writeUtf8("corrupt") }
        assertTrue(!cache.contains(ControlSequence("corrupt")))
        assertEquals(0, cache.invalidate(ControlSequence("corrupt")))
        assertEquals(1, cache.size)
        val temporary = "/cache/leftover.tmp".toPath()
        files.write(temporary) { writeUtf8("temporary") }
        cache.invalidateAll()
        assertTrue(!files.exists(temporary))

        val limitedFiles = FakeFileSystem().also { it.createDirectories("/cache".toPath()) }
        val limited = cache(files = limitedFiles, maxBytes = 10)
        limitedFiles.write("/cache/${key.fileHash()}.cache".toPath()) {
            writeUtf8("oversized payload")
        }
        assertNull(limited.get(key))
    }

    @Test
    fun `file cache decode rejects malformed headers with valid checksums`() {
        val files = FakeFileSystem().also { it.createDirectories("/cache".toPath()) }
        val cache = cache(files = files)
        val path = "/cache/${key.fileHash()}.cache".toPath()

        fun validBody(build: Buffer.() -> Unit): ByteString =
            Buffer()
                .apply {
                    writeUtf8("CARTV1")
                    writeLong(123L)
                    build()
                }.readByteString()

        fun assertMalformed(body: ByteString) {
            files.write(path) {
                write(body)
                writeLong(body.fnv1a().toLong())
            }
            assertNull(cache.get(key))
        }

        assertMalformed(
            Buffer()
                .apply {
                    writeUtf8("BADMAG!")
                    writeLong(123L)
                    writeInt(0)
                    writeInt(0)
                    writeInt(0)
                }.readByteString(),
        )
        assertMalformed(validBody { writeInt(-1) })
        assertMalformed(validBody { writeInt(1_000_000) })
        assertMalformed(
            validBody {
                writeInt(0)
                writeInt(-1)
            },
        )
        assertMalformed(
            validBody {
                writeInt(0)
                writeInt(1_000_000)
            },
        )
        assertMalformed(
            validBody {
                writeInt(0)
                writeInt(0)
                writeInt(-1)
            },
        )
        assertMalformed(
            validBody {
                writeInt(0)
                writeInt(0)
                writeInt(1_000_000)
            },
        )
        assertMalformed(
            validBody {
                writeInt(0)
                writeInt(0)
                writeInt(0)
                writeByte(1)
            },
        )
    }

    @Test
    fun `file cache validates configuration`() {
        val files = FakeFileSystem()
        assertFailsWith<IllegalArgumentException> {
            cache(files = files, timeToLive = kotlin.time.Duration.ZERO)
        }
        assertFailsWith<IllegalArgumentException> {
            cache(files = files, maxBytes = 0L)
        }
        assertFailsWith<IllegalArgumentException> {
            FileInspectionCache("", timeToLive = 1.hours, maxBytes = 100, clock = FakeWallClock(), files = files)
        }
    }
}
