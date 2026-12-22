// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cache

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import okio.ByteString.Companion.toByteString
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import org.islandoftex.cartouche.engine.EngineProbeCache
import org.islandoftex.treasuremap.DatabaseLockedException
import org.islandoftex.treasuremap.OpenMode
import org.islandoftex.treasuremap.Storage
import org.islandoftex.treasuremap.TreasureMapCollection
import org.islandoftex.treasuremap.TreasureMapDb
import org.islandoftex.treasuremap.collection
import org.islandoftex.treasuremap.treasureMap
import org.islandoftex.treasuremap.use

/** One persisted positive host-probe fact and its validation data. */
@Serializable
internal data class StoredProbeEntry(
    val marker: String,
    val schemaVersion: Int,
    val key: String,
    val value: String,
    val stamps: Map<String, StoredCacheStamp>,
    val environment: Map<String, String>,
)

/**
 * A TreasureMap-backed store for positive host probe facts.
 *
 * Entries are addressed by the engine's deterministic probe key, carry the
 * observed file stamps and relevant environment values, and are returned only
 * while all stored files and the supplied environment still match. Negative
 * probe outcomes are never stored. Reads open the database read-only and treat
 * missing, stale, corrupt, or mismatched entries as misses; writes claim the
 * single-writer lock and heal a corrupt directory once. Any failure degrades to
 * a miss or skipped write.
 *
 * There is no time-based expiry.
 *
 * @property directory the database directory.
 */
public class TreasureMapProbeCache internal constructor(
    public val directory: String,
    private val files: FileSystem,
) : EngineProbeCache {
    /**
     * Creates a probe cache using the platform file system.
     *
     * @param directory the database directory.
     */
    public constructor(directory: String) : this(directory, platformFileSystem)

    init {
        require(directory.isNotBlank()) {
            "The probe cache directory cannot be blank."
        }
    }

    private val root: Path = directory.toPath()

    /**
     * Returns a fresh positive fact for [key], or null on a miss.
     *
     * @param key the engine's deterministic probe key.
     * @param environment the relevant environment values observed now.
     */
    override fun load(
        key: String,
        environment: Map<String, String>,
    ): String? =
        try {
            runBlocking {
                open(OpenMode.ReadOnly).use { db ->
                    val entry = db.probes.get(probeKeyId(key)) ?: return@use null
                    if (!entry.matchesReadable() || entry.key != key) {
                        return@use null
                    }
                    if (entry.environment != environment || !entry.isFresh(files)) {
                        return@use null
                    }
                    entry.value
                }
            }
        } catch (_: Exception) {
            null
        }

    /**
     * Stores one positive [value] for [key].
     *
     * A blank key or value, an empty file set, or a missing/non-regular file
     * prevents the write. A locked database skips the write; other write
     * failures heal the cache directory once before giving up.
     *
     * @param key the engine's deterministic probe key.
     * @param value the positive probe value.
     * @param files host files whose stamps must remain unchanged.
     * @param environment the relevant environment values observed now.
     */
    override fun store(
        key: String,
        value: String,
        files: List<String>,
        environment: Map<String, String>,
    ) {
        if (key.isBlank() || value.isBlank()) {
            return
        }
        val observedPaths = files.filter { path -> path.isNotBlank() }.distinct()
        val stamps = observedPaths.associateWith { path -> stampOf(this.files, path) }
        if (stamps.isEmpty() || stamps.values.any { stamp -> !stamp.present }) {
            return
        }
        val entry =
            StoredProbeEntry(
                marker = PROBE_ENTRY_MARKER,
                schemaVersion = TreasureMapProbeCache.SCHEMA,
                key = key,
                value = value,
                stamps = stamps,
                environment = environment.toMap(),
            )
        try {
            runBlocking {
                open(OpenMode.ReadWrite).use { db ->
                    db.probes.put(probeKeyId(key), entry)
                }
            }
        } catch (_: DatabaseLockedException) {
            // Another writer holds the single-writer claim; skip this write.
        } catch (_: Exception) {
            healAndWrite(key, entry)
        }
    }

    private fun healAndWrite(
        key: String,
        entry: StoredProbeEntry,
    ): Boolean =
        try {
            files.deleteRecursively(root, mustExist = false)
            runBlocking {
                open(OpenMode.ReadWrite).use { db ->
                    db.probes.put(probeKeyId(key), entry)
                }
            }
            true
        } catch (_: Exception) {
            false
        }

    /**
     * Opens the cache database read-write once to create or verify it.
     *
     * No probe entry is written. Existing data is never deleted or healed:
     * a locked, corrupt, or otherwise unusable database reports failure and
     * stays untouched for the normal read/write paths to handle.
     *
     * @return `true` when the database opens read-write, `false` on failure.
     */
    public fun prepare(): Boolean =
        try {
            runBlocking {
                open(OpenMode.ReadWrite).use { true }
            }
        } catch (_: Exception) {
            false
        }

    /**
     * Deletes every persisted probe entry.
     *
     * @return the number of entries removed.
     */
    public fun clear(): Int =
        if (!hasStoredData()) {
            0
        } else {
            try {
                runBlocking {
                    openHealing().use { db ->
                        val count = db.probes.count()
                        db.probes.all().delete()
                        count
                    }
                }
            } catch (_: Exception) {
                0
            }
        }

    /**
     * Deletes entries whose schema, key, value, or file stamps are no longer
     * usable.
     *
     * @return the number of entries removed.
     */
    public fun prune(): Int =
        if (!hasStoredData()) {
            0
        } else {
            try {
                runBlocking {
                    openHealing().use { db ->
                        val doomed =
                            db.probes
                                .scan()
                                .toList()
                                .filter { (id, entry) ->
                                    !entry.matchesReadable() ||
                                        !entry.matchesAddress(id) ||
                                        !entry.isFresh(files)
                                }.map { (id, _) -> id }
                        if (doomed.isEmpty()) {
                            0
                        } else {
                            db.probes.deleteAll(doomed)
                            doomed.size
                        }
                    }
                }
            } catch (_: Exception) {
                0
            }
        }

    /** The number of currently fresh, readable probe entries. */
    public val size: Int
        get() =
            try {
                runBlocking {
                    open(OpenMode.ReadOnly).use { db ->
                        db.probes.scan().toList().count { (id, entry) ->
                            entry.matchesReadable() &&
                                entry.matchesAddress(id) &&
                                entry.isFresh(files)
                        }
                    }
                }
            } catch (_: Exception) {
                0
            }

    /** The size of the cache directory on disk, in bytes. */
    public fun diskSize(): Long =
        try {
            files.listRecursively(root).sumOf { path ->
                files.metadataOrNull(path)?.takeIf { metadata -> metadata.isRegularFile }?.size ?: 0L
            }
        } catch (_: Exception) {
            0L
        }

    private fun hasStoredData(): Boolean =
        try {
            files.metadataOrNull(root)?.isDirectory == true
        } catch (_: Exception) {
            false
        }

    private fun open(mode: OpenMode): TreasureMapDb =
        runBlocking {
            treasureMap(Storage.directory(files, root)) {
                openMode = mode
            }
        }

    private fun openHealing(): TreasureMapDb =
        try {
            open(OpenMode.ReadWrite)
        } catch (locked: DatabaseLockedException) {
            throw locked
        } catch (_: Exception) {
            files.deleteRecursively(root, mustExist = false)
            open(OpenMode.ReadWrite)
        }

    /** Markers and constants for the probe cache format. */
    public companion object {
        /** The TreasureMap probe-cache schema marker. */
        public const val SCHEMA: Int = 2
    }
}

private val TreasureMapDb.probes: TreasureMapCollection<StoredProbeEntry>
    get() = collection("probes", schemaVersion = TreasureMapProbeCache.SCHEMA)

private fun probeKeyId(key: String): String = key.encodeToByteArray().toByteString().fnv1aHex()

private fun StoredProbeEntry.matchesReadable(): Boolean =
    marker == PROBE_ENTRY_MARKER &&
        schemaVersion == TreasureMapProbeCache.SCHEMA &&
        key.isNotBlank() &&
        value.isNotBlank() &&
        stamps.isNotEmpty()

private fun StoredProbeEntry.matchesAddress(id: String): Boolean = key.isNotBlank() && probeKeyId(key) == id

private fun StoredProbeEntry.isFresh(fs: FileSystem): Boolean = stamps.all { (path, s) -> s == stampOf(fs, path) }

private fun stampOf(
    files: FileSystem,
    path: String,
): StoredCacheStamp =
    try {
        val metadata = files.metadataOrNull(path.toPath())
        if (metadata != null && metadata.isRegularFile) {
            StoredCacheStamp(
                size = metadata.size ?: 0L,
                mtime = metadata.lastModifiedAtMillis ?: 0L,
                present = true,
            )
        } else {
            PROBE_MISSING_STAMP
        }
    } catch (_: Exception) {
        PROBE_MISSING_STAMP
    }

private val PROBE_MISSING_STAMP = StoredCacheStamp(size = -1L, mtime = -1L, present = false)
private const val PROBE_ENTRY_MARKER: String = "cartouche-engine-probe/1"
