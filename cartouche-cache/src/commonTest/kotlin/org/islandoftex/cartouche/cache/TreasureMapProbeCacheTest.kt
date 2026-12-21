// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cache

import kotlinx.coroutines.runBlocking
import okio.ByteString.Companion.toByteString
import okio.FileSystem
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import org.islandoftex.cartouche.ControlSequence
import org.islandoftex.cartouche.InputDependency
import org.islandoftex.cartouche.InspectionSession
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.QueryResult
import org.islandoftex.cartouche.TeXTarget
import org.islandoftex.treasuremap.OpenMode
import org.islandoftex.treasuremap.Storage
import org.islandoftex.treasuremap.collection
import org.islandoftex.treasuremap.treasureMap
import org.islandoftex.treasuremap.use
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TreasureMapProbeCacheTest {
    private val environment = mapOf("PATH" to "/bin")

    private fun writeDir(
        files: FileSystem,
        path: String,
    ) {
        files.createDirectories(path.toPath())
    }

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
    ): TreasureMapProbeCache = TreasureMapProbeCache(directory, files)

    private fun stampOf(
        files: FileSystem,
        path: String,
    ): StoredCacheStamp {
        val metadata = files.metadataOrNull(path.toPath()) ?: error("missing $path")
        return StoredCacheStamp(
            size = metadata.size ?: 0L,
            mtime = metadata.lastModifiedAtMillis ?: 0L,
            present = true,
        )
    }

    private fun testProbeKeyId(key: String): String = key.encodeToByteArray().toByteString().fnv1aHex()

    @Test
    fun `a fresh TreasureMap probe cache is a miss and stores positive values`() {
        val files = SynchronizedFileSystem(FakeFileSystem())
        writeFile(files, "/bin/tool", "tool")
        val cache = cache(files)

        assertNull(cache.load("key", environment))
        assertEquals(0, cache.size)
        assertEquals(0L, cache.diskSize())
        assertNull(files.metadataOrNull("/cache".toPath()))

        cache.store("key", "value", listOf("/bin/tool"), environment)

        assertEquals("value", cache.load("key", environment))
        assertEquals(1, cache.size)
        assertTrue(cache.diskSize() > 0L)
    }

    @Test
    fun `store ignores blank paths and deduplicates file stamps`() {
        val files = SynchronizedFileSystem(FakeFileSystem())
        writeFile(files, "/bin/tool", "tool")
        val cache = cache(files)

        cache.store("duplicate", "value", listOf("/bin/tool", "/bin/tool", " "), environment)
        assertEquals("value", cache.load("duplicate", environment))
        assertEquals(1, cache.size)
    }

    @Test
    fun `store ignores blanks and missing or nonregular files`() {
        val files = SynchronizedFileSystem(FakeFileSystem())
        writeFile(files, "/bin/tool", "tool")
        writeDir(files, "/bin/dir")
        val cache = cache(files)

        cache.store(" ", "value", listOf("/bin/tool"), environment)
        cache.store("key", " ", listOf("/bin/tool"), environment)
        cache.store("key", "value", emptyList(), environment)
        cache.store("key", "value", listOf(" "), environment)
        cache.store("key", "value", listOf("/missing"), environment)
        cache.store("key", "value", listOf("/bin/dir"), environment)
        cache.store("key", "value", listOf("/bin/tool", "/missing"), environment)

        assertNull(cache.load("key", environment))
        assertEquals(0, cache.size)
        assertEquals(0L, cache.diskSize())
        assertNull(files.metadataOrNull("/cache".toPath()))
    }

    @Test
    fun `stored values require matching environment and file stamps`() {
        val files = SynchronizedFileSystem(FakeFileSystem())
        writeFile(files, "/bin/tool", "one")
        val cache = cache(files)
        cache.store("key", "value", listOf("/bin/tool"), environment)

        assertEquals("value", cache.load("key", environment))
        assertNull(cache.load("key", mapOf("PATH" to "/other")))
        assertEquals(1, cache.size)
        assertNull(cache.load("key", emptyMap()))
        assertEquals("value", cache.load("key", environment))

        cache.store("other", "value", listOf("/bin/tool"), environment)
        writeFile(files, "/bin/tool", "changed-longer")
        assertNull(cache.load("key", environment))
        assertNull(cache.load("other", environment))
        assertEquals(0, cache.size)
        assertEquals(2, cache.prune())
        assertEquals(0, cache.prune())
    }

    @Test
    fun `malformed or misaddressed entries are misses and pruned`() {
        val files = SynchronizedFileSystem(FakeFileSystem())
        writeFile(files, "/bin/tool", "tool")
        val cache = cache(files)
        val stamp = stampOf(files, "/bin/tool")
        val base =
            StoredProbeEntry(
                marker = "cartouche-engine-probe/1",
                schemaVersion = TreasureMapProbeCache.SCHEMA,
                key = "missing",
                value = "value",
                stamps = mapOf("/bin/tool" to stamp),
                environment = environment,
            )
        val entries =
            listOf(
                testProbeKeyId("missing") to base.copy(marker = "wrong"),
                testProbeKeyId("bad-schema") to base.copy(key = "bad-schema", schemaVersion = 99),
                testProbeKeyId("bad-key") to base.copy(key = " "),
                testProbeKeyId("bad-value") to base.copy(key = "bad-value", value = " "),
                testProbeKeyId("bad-stamps") to base.copy(key = "bad-stamps", stamps = emptyMap()),
                testProbeKeyId("alias") to base.copy(key = "real"),
            )
        runBlocking {
            treasureMap(Storage.directory(files, "/cache".toPath())) {
                openMode = OpenMode.ReadWrite
            }.use { db ->
                val probes =
                    db.collection<StoredProbeEntry>(
                        "probes",
                        schemaVersion = TreasureMapProbeCache.SCHEMA,
                    )
                entries.forEach { (id, entry) -> probes.put(id, entry) }
            }
        }

        assertNull(cache.load("missing", environment))
        assertNull(cache.load("alias", environment))
        assertEquals(0, cache.size)
        assertEquals(entries.size, cache.prune())
    }

    @Test
    fun `locked probe reads and writes degrade without throwing`() {
        val files = SynchronizedFileSystem(FakeFileSystem())
        writeFile(files, "/bin/tool", "tool")
        val cache = cache(files)
        cache.store("first", "one", listOf("/bin/tool"), environment)
        val db =
            runBlocking {
                treasureMap(Storage.directory(files, "/cache".toPath())) {
                    openMode = OpenMode.ReadWrite
                }
            }
        try {
            cache.store("second", "two", listOf("/bin/tool"), environment)
            assertEquals(0, cache.clear())
            assertEquals(0, cache.prune())
            assertNull(cache.load("second", environment))
        } finally {
            runBlocking { db.close() }
        }

        assertEquals("one", cache.load("first", environment))
        assertNull(cache.load("second", environment))
        assertEquals(1, cache.size)
    }

    @Test
    fun `an unusable cache path self heals on write and clear or prune`() {
        val files = SynchronizedFileSystem(FakeFileSystem())
        writeFile(files, "/cache", "not a database")
        writeFile(files, "/bin/tool", "tool")
        val cache = cache(files)

        assertNull(cache.load("key", environment))
        assertEquals(0, cache.size)
        assertEquals(0L, cache.diskSize())
        cache.store("key", "value", listOf("/bin/tool"), environment)
        assertEquals("value", cache.load("key", environment))
        assertEquals(1, cache.size)

        val clearingFiles = SynchronizedFileSystem(FakeFileSystem())
        writeFile(clearingFiles, "/cache", "not a database")
        assertEquals(0, cache(clearingFiles).clear())

        val pruningFiles = SynchronizedFileSystem(FakeFileSystem())
        writeFile(pruningFiles, "/cache", "not a database")
        assertEquals(0, cache(pruningFiles).prune())
    }

    @Test
    fun `clear prune and size manage fresh and stale entries`() {
        val files = SynchronizedFileSystem(FakeFileSystem())
        writeFile(files, "/bin/a", "a")
        writeFile(files, "/bin/b", "b")
        val cache = cache(files)

        assertEquals(0, cache.clear())
        assertEquals(0, cache.prune())
        assertEquals(0, cache.size)
        assertEquals(0L, cache.diskSize())
        assertNull(files.metadataOrNull("/cache".toPath()))

        cache.store("a", "first", listOf("/bin/a"), environment)
        cache.store("b", "second", listOf("/bin/b"), environment)
        assertEquals(2, cache.size)
        assertTrue(cache.diskSize() > 0L)
        assertEquals(2, cache.clear())
        assertEquals(0, cache.clear())
        assertEquals(0, cache.size)
        assertNull(cache.load("a", environment))

        cache.store("a", "first", listOf("/bin/a"), environment)
        cache.store("b", "second", listOf("/bin/b"), environment)
        writeFile(files, "/bin/a", "changed")
        assertEquals(1, cache.size)
        assertEquals(1, cache.prune())
        assertEquals(0, cache.prune())
        assertEquals("second", cache.load("b", environment))
    }

    @Test
    fun `deleted files invalidate stored probes`() {
        val files = SynchronizedFileSystem(FakeFileSystem())
        writeFile(files, "/bin/tool", "one")
        val cache = cache(files)
        cache.store("key", "value", listOf("/bin/tool"), environment)
        files.delete("/bin/tool".toPath())

        assertNull(cache.load("key", environment))
        assertEquals(0, cache.size)
        assertEquals(1, cache.prune())
    }

    @Test
    fun `probe and inspection collections coexist in one directory`() {
        val files = SynchronizedFileSystem(FakeFileSystem())
        writeFile(files, "/bin/tool", "tool")
        writeFile(files, "/work/input.tex", "input")
        val probeCache = cache(files)
        val inspectionCache = TreasureMapInspectionCache("/cache", files)
        val sequence = ControlSequence("section")
        val session =
            InspectionSession(
                target = TeXTarget.Plain(),
                dependencies = listOf(InputDependency("/work/input.tex")),
            )
        val key = InspectionCacheKey("engine", session, Query.Meaning(sequence))
        val result = QueryResult.Meaning(Query.Meaning(sequence), "macro:->value")

        inspectionCache.put(key, result, "backend-1")
        probeCache.store("probe-key", "probe-value", listOf("/bin/tool"), environment)

        assertEquals(result, inspectionCache.get(key, "backend-1"))
        assertEquals("probe-value", probeCache.load("probe-key", environment))
        assertEquals(1, inspectionCache.size)
        assertEquals(1, probeCache.size)

        assertEquals(1, probeCache.clear())
        assertEquals(result, inspectionCache.get(key, "backend-1"))
        assertNull(probeCache.load("probe-key", environment))

        probeCache.store("probe-key", "probe-value", listOf("/bin/tool"), environment)
        assertEquals(1, inspectionCache.clear())
        assertEquals("probe-value", probeCache.load("probe-key", environment))
        assertEquals(1, probeCache.size)
    }

    @Test
    fun `prepare creates the cache directory without writing entries`() {
        val files = SynchronizedFileSystem(FakeFileSystem())
        writeFile(files, "/bin/tool", "tool")
        val cache = cache(files)

        assertTrue(cache.prepare())
        assertNotNull(files.metadataOrNull("/cache".toPath()))
        assertNull(cache.load("key", environment))
        assertEquals(0, cache.size)
    }

    @Test
    fun `prepare opens an existing populated cache without changing entries`() {
        val files = SynchronizedFileSystem(FakeFileSystem())
        writeFile(files, "/bin/tool", "tool")
        val cache = cache(files)
        cache.store("key", "value", listOf("/bin/tool"), environment)

        assertTrue(cache.prepare())
        assertEquals("value", cache.load("key", environment))
        assertEquals(1, cache.size)
    }

    @Test
    fun `prepare reports an unusable cache path`() {
        val files = SynchronizedFileSystem(FakeFileSystem())
        writeFile(files, "/cache", "not a database")

        assertFalse(cache(files).prepare())
        assertEquals(0, cache(files).size)
    }

    @Test
    fun `prepare reports a locked cache without removing its data`() {
        val files = SynchronizedFileSystem(FakeFileSystem())
        writeFile(files, "/bin/tool", "tool")
        val cache = cache(files)
        cache.store("key", "value", listOf("/bin/tool"), environment)
        val db =
            runBlocking {
                treasureMap(Storage.directory(files, "/cache".toPath())) {
                    openMode = OpenMode.ReadWrite
                }
            }
        try {
            assertFalse(cache.prepare())
        } finally {
            runBlocking { db.close() }
        }

        assertEquals("value", cache.load("key", environment))
        assertTrue(cache.prepare())
    }

    @Test
    fun `prepare reports a corrupt database without altering its files`() {
        val files = SynchronizedFileSystem(FakeFileSystem())
        writeFile(files, "/bin/tool", "tool")
        val cache = cache(files)
        cache.store("key", "value", listOf("/bin/tool"), environment)
        runBlocking {
            treasureMap(Storage.directory(files, "/cache".toPath())) {
                openMode = OpenMode.ReadWrite
            }.use { db -> db.flush() }
        }
        val table = files.listRecursively("/cache".toPath()).single { path -> path.name.endsWith(".sst") }
        val manifest = "/cache/MANIFEST".toPath()
        val manifestBefore = files.read(manifest) { readByteArray() }.toList()
        val corrupted =
            files.read(table) { readByteArray() }.also { bytes ->
                bytes[bytes.lastIndex] = (bytes.last().toInt() xor 0x55).toByte()
            }
        files.write(table) { write(corrupted) }

        assertFalse(cache.prepare())
        assertEquals(corrupted.toList(), files.read(table) { readByteArray() }.toList())
        assertEquals(manifestBefore, files.read(manifest) { readByteArray() }.toList())
    }

    @Test
    fun `probe cache requires a nonblank directory`() {
        assertFailsWith<IllegalArgumentException> {
            TreasureMapProbeCache(" ")
        }
    }
}
