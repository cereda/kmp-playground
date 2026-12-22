// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cache

import kotlinx.coroutines.runBlocking
import okio.Buffer
import okio.ByteString.Companion.toByteString
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import org.islandoftex.cartouche.ControlSequence
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.QueryResult
import org.islandoftex.treasuremap.OpenMode
import org.islandoftex.treasuremap.Storage
import org.islandoftex.treasuremap.collection
import org.islandoftex.treasuremap.treasureMap
import org.islandoftex.treasuremap.use
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CacheSchemaInvalidationTest {
    private val environment = mapOf("PATH" to "/bin")

    @Test
    fun `entries from the previous inspection schema are misses and pruned`() {
        val files = SynchronizedFileSystem(FakeFileSystem())
        val cache = TreasureMapInspectionCache("/cache", files)
        val sequence = ControlSequence("section")
        val key = InspectionCacheKey("engine", plainSession(), Query.Meaning(sequence))
        val result = QueryResult.Meaning(Query.Meaning(sequence), "macro:->body")
        val oldEntry =
            StoredInspectionEntry(
                marker = "cartouche-cache-treasuremap/1",
                schemaVersion = TreasureMapInspectionCache.SCHEMA - 1,
                key = key.encodedBytes().base64(),
                payload = encodeResult(result).base64(),
                names = listOf("section"),
                backendVersion = "backend-1",
                stamps = emptyMap(),
            )
        runBlocking {
            treasureMap(Storage.directory(files, "/cache".toPath())) {
                openMode = OpenMode.ReadWrite
            }.use { db ->
                db
                    .collection<StoredInspectionEntry>(
                        "entries",
                        schemaVersion = TreasureMapInspectionCache.SCHEMA,
                    ).put(key.fileHash(), oldEntry)
            }
        }

        assertNull(cache.get(key, "backend-1"))
        assertEquals(1, cache.prune())
    }

    @Test
    fun `entries from the previous probe schema are misses and pruned`() {
        val files = SynchronizedFileSystem(FakeFileSystem())
        files.createDirectories("/bin".toPath())
        files.write("/bin/tool".toPath()) { writeUtf8("tool") }
        val cache = TreasureMapProbeCache("/cache", files)
        val metadata = files.metadataOrNull("/bin/tool".toPath()) ?: error("missing tool")
        val stamp =
            StoredCacheStamp(
                size = metadata.size ?: 0L,
                mtime = metadata.lastModifiedAtMillis ?: 0L,
                present = true,
            )
        val oldEntry =
            StoredProbeEntry(
                marker = "cartouche-engine-probe/1",
                schemaVersion = TreasureMapProbeCache.SCHEMA - 1,
                key = "key",
                value = "value",
                stamps = mapOf("/bin/tool" to stamp),
                environment = environment,
            )
        val id = "key".encodeToByteArray().toByteString().fnv1aHex()
        runBlocking {
            treasureMap(Storage.directory(files, "/cache".toPath())) {
                openMode = OpenMode.ReadWrite
            }.use { db ->
                db
                    .collection<StoredProbeEntry>(
                        "probes",
                        schemaVersion = TreasureMapProbeCache.SCHEMA,
                    ).put(id, oldEntry)
            }
        }

        assertNull(cache.load("key", environment))
        assertEquals(1, cache.prune())
    }

    @Test
    fun `cache keys carry the current key schema marker`() {
        val key =
            InspectionCacheKey(
                "engine",
                plainSession(),
                Query.Meaning(ControlSequence("section")),
            )

        val buffer = Buffer().write(key.encodedBytes())
        val schemaLength = buffer.readInt().toLong()
        assertEquals("cartouche-cache-key/6", buffer.readUtf8(schemaLength))
        assertEquals("cartouche-cache-key/6", KEY_SCHEMA)
    }
}
