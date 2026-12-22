// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cache

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import okio.ByteString
import okio.ByteString.Companion.decodeBase64
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import org.islandoftex.cartouche.ComponentDependency
import org.islandoftex.cartouche.ComponentKind
import org.islandoftex.cartouche.ControlSequence
import org.islandoftex.cartouche.DefinitionOrigin
import org.islandoftex.cartouche.DocumentClass
import org.islandoftex.cartouche.EnvironmentFileDependency
import org.islandoftex.cartouche.FactResult
import org.islandoftex.cartouche.InputDependency
import org.islandoftex.cartouche.ModuleDependency
import org.islandoftex.cartouche.PackageDependency
import org.islandoftex.cartouche.ProductDependency
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.QueryResult
import org.islandoftex.cartouche.SourceExcerpt
import org.islandoftex.cartouche.SourceLocation
import org.islandoftex.cartouche.spi.InspectionBackend
import org.islandoftex.treasuremap.DatabaseLockedException
import org.islandoftex.treasuremap.OpenMode
import org.islandoftex.treasuremap.Storage
import org.islandoftex.treasuremap.TreasureMapCollection
import org.islandoftex.treasuremap.TreasureMapDb
import org.islandoftex.treasuremap.collection
import org.islandoftex.treasuremap.treasureMap
import org.islandoftex.treasuremap.use

/** One observed file state attached to a cached answer. */
@Serializable
internal data class StoredCacheStamp(
    val size: Long,
    val mtime: Long,
    val present: Boolean,
)

/** One persisted inspection answer with its key, names, and stamp set. */
@Serializable
internal data class StoredInspectionEntry(
    val marker: String,
    val schemaVersion: Int,
    val key: String,
    val payload: String,
    val names: List<String>,
    val backendVersion: String,
    val stamps: Map<String, StoredCacheStamp>,
)

/**
 * A TreasureMap-backed [InspectionCache] with stamp-based invalidation.
 *
 * Entries are keyed by the deterministic inspection key and carry the backend
 * version, cache schema marker, control-sequence names, and observed file
 * stamps. A lookup opens the database read-only and treats a missing or corrupt
 * database as a miss. A write claims the single-writer lock; when another
 * process holds the claim, the write is skipped and the inspection continues
 * uncached. A failed open heals the database directory once before giving up.
 *
 * There is no time-based expiry. An answer remains valid while its backend
 * version, schema marker, key, and observed file stamps are unchanged.
 *
 * @property directory the database directory.
 */
public class TreasureMapInspectionCache internal constructor(
    public val directory: String,
    private val files: FileSystem,
) : InspectionCache {
    /**
     * Creates a TreasureMap cache using the platform file system.
     *
     * @param directory the database directory.
     */
    public constructor(directory: String) : this(directory, platformFileSystem)

    init {
        require(directory.isNotBlank()) {
            "The cache directory cannot be blank."
        }
    }

    private val root: Path = directory.toPath()

    /**
     * Invocation working directory used to anchor relative stamp candidates.
     * Captured once so a cache entry records stable absolute stamp keys and
     * validation does not depend on the reading process's working directory.
     */
    private val stampBase: Path =
        try {
            files.canonicalize(".".toPath())
        } catch (_: Exception) {
            ".".toPath()
        }

    override fun get(key: InspectionCacheKey): QueryResult? = get(key, "")

    /**
     * Returns a fresh cached answer for [key] and [backendVersion].
     *
     * @param key the deterministic cache address.
     * @param backendVersion the executing backend's version marker.
     */
    public fun get(
        key: InspectionCacheKey,
        backendVersion: String,
    ): QueryResult? =
        try {
            runBlocking {
                open(OpenMode.ReadOnly).use { db ->
                    val entry = db.entries.get(key.fileHash()) ?: return@use null
                    if (!entry.matches(key, backendVersion) || !entry.isFresh(files)) {
                        return@use null
                    }
                    val payload = entry.payload.decodeBase64() ?: return@use null
                    decodeResult(key.query, payload)
                }
            }
        } catch (_: Exception) {
            null
        }

    override fun put(
        key: InspectionCacheKey,
        result: QueryResult,
    ) {
        put(key, result, "")
    }

    /**
     * Stores [result] for [key] with [backendVersion] as a validity marker.
     *
     * @param key the deterministic cache address.
     * @param result the answer to keep.
     * @param backendVersion the executing backend's version marker.
     */
    public fun put(
        key: InspectionCacheKey,
        result: QueryResult,
        backendVersion: String,
    ) {
        put(key, result, backendVersion, emptyList())
    }

    internal fun put(
        key: InspectionCacheKey,
        result: QueryResult,
        backendVersion: String,
        resolvedStampPaths: Collection<String>,
    ) {
        val entry = entryFor(key, result, backendVersion, resolvedStampPaths)
        val written =
            try {
                runBlocking {
                    open(OpenMode.ReadWrite).use { db ->
                        db.entries.put(key.fileHash(), entry)
                    }
                }
                true
            } catch (_: DatabaseLockedException) {
                false
            } catch (_: Exception) {
                healAndWrite(key, entry)
            }
        if (!written) {
            return
        }
    }

    private fun healAndWrite(
        key: InspectionCacheKey,
        entry: StoredInspectionEntry,
    ): Boolean =
        try {
            files.deleteRecursively(root, mustExist = false)
            runBlocking {
                open(OpenMode.ReadWrite).use { db ->
                    db.entries.put(key.fileHash(), entry)
                }
            }
            true
        } catch (_: Exception) {
            false
        }

    override fun contains(controlSequence: ControlSequence): Boolean =
        try {
            runBlocking {
                open(OpenMode.ReadOnly).use { db ->
                    db.entries.scan().toList().any { (_, entry) ->
                        entry.matchesReadable() &&
                            entry.isFresh(files) &&
                            controlSequence.name in entry.names
                    }
                }
            }
        } catch (_: Exception) {
            false
        }

    override fun invalidate(controlSequence: ControlSequence): Int =
        if (!hasStoredData()) {
            0
        } else {
            try {
                runBlocking {
                    openHealing().use { db ->
                        val ids =
                            db.entries
                                .scan()
                                .toList()
                                .filter { (_, entry) -> controlSequence.name in entry.names }
                                .map { (id, _) -> id }
                        if (ids.isEmpty()) {
                            0
                        } else {
                            db.entries.deleteAll(ids)
                            ids.size
                        }
                    }
                }
            } catch (_: Exception) {
                0
            }
        }

    override fun invalidateAll() {
        clear()
    }

    /**
     * Deletes every persisted entry.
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
                        val count = db.entries.count()
                        db.entries.all().delete()
                        count
                    }
                }
            } catch (_: Exception) {
                0
            }
        }

    /**
     * Deletes entries whose entry marker, schema, key or payload encoding, or
     * file stamps are no longer usable. Backend-version marker mismatches are
     * handled on reads (and by write replacement) rather than by this method.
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
                            db.entries
                                .scan()
                                .toList()
                                .filter { (_, entry) -> !entry.matchesReadable() || !entry.isFresh(files) }
                                .map { (id, _) -> id }
                        if (doomed.isEmpty()) {
                            0
                        } else {
                            db.entries.deleteAll(doomed)
                            doomed.size
                        }
                    }
                }
            } catch (_: Exception) {
                0
            }
        }

    override val size: Int
        get() =
            try {
                runBlocking {
                    open(OpenMode.ReadOnly).use { db ->
                        db.entries.scan().toList().count { (_, entry) ->
                            entry.matchesReadable() && entry.isFresh(files)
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

    private fun entryFor(
        key: InspectionCacheKey,
        result: QueryResult,
        backendVersion: String,
        resolvedStampPaths: Collection<String>,
    ): StoredInspectionEntry {
        val payload = encodeResult(result).base64()
        val keyBytes = key.encodedBytes().base64()
        val stamps = stampPaths(key, result, resolvedStampPaths).associateWith(::stampOf)
        return StoredInspectionEntry(
            marker = ENTRY_MARKER,
            schemaVersion = TreasureMapInspectionCache.SCHEMA,
            key = keyBytes,
            payload = payload,
            names = key.names().sorted(),
            backendVersion = backendVersion,
            stamps = stamps,
        )
    }

    private fun stampPaths(
        key: InspectionCacheKey,
        result: QueryResult,
        resolvedStampPaths: Collection<String>,
    ): Set<String> {
        val paths = linkedSetOf<String>()
        paths += sessionStampCandidates(key)
        paths += resolvedStampPaths
        paths += resultStampPaths(result)
        return paths.filter { path -> path.isNotBlank() }.map(::stampPath).toSet()
    }

    private fun stampPath(path: String): String {
        val candidatePath =
            if (WINDOWS_ABSOLUTE.matches(path)) {
                path.replace('/', '\\')
            } else {
                path
            }
        val candidate = candidatePath.toPath()
        val resolved =
            if (candidate.isAbsolute) {
                candidate.normalized()
            } else {
                stampBase.resolve(candidate).normalized()
            }
        return resolved.toString()
    }

    private fun sessionStampCandidates(key: InspectionCacheKey): Set<String> {
        val paths = linkedSetOf<String>()
        val session = key.session
        session.documentClass?.let { documentClass -> paths += "${documentClass.name}.cls" }
        session.dependencies.forEach { dependency ->
            paths += dependencyStampCandidates(dependency)
        }
        paths += queryStampCandidates(key.query)
        return paths
    }

    private fun dependencyStampCandidates(dependency: org.islandoftex.cartouche.TeXDependency<*>): List<String> =
        when (dependency) {
            is PackageDependency -> {
                listOf("${dependency.name}.sty")
            }

            is InputDependency -> {
                texCandidates(dependency.name)
            }

            is ModuleDependency -> {
                listOf(
                    "t-${dependency.name}.mkxl",
                    "t-${dependency.name}.mkiv",
                    "t-${dependency.name}.tex",
                    "${dependency.name}.mkxl",
                    "${dependency.name}.mkiv",
                    "${dependency.name}.tex",
                )
            }

            is EnvironmentFileDependency -> {
                texCandidates(dependency.name)
            }

            is ProductDependency -> {
                texCandidates(dependency.name)
            }

            is ComponentDependency -> {
                texCandidates(dependency.name)
            }
        }

    private fun queryStampCandidates(query: Query<*>): List<String> =
        when (query) {
            is Query.ComponentMetadata -> {
                when (query.componentKind) {
                    ComponentKind.PACKAGE -> listOf("${query.name}.sty")

                    ComponentKind.CLASS -> listOf("${query.name}.cls")

                    ComponentKind.PRODUCT,
                    ComponentKind.COMPONENT,
                    -> texCandidates(query.name)
                }
            }

            is Query.PGFKey -> {
                listOf("pgfkeys.sty")
            }

            else -> {
                emptyList()
            }
        }

    private fun texCandidates(name: String): List<String> =
        if (name.endsWith(".tex")) {
            listOf(name)
        } else {
            listOf(name, "$name.tex")
        }

    private fun resultStampPaths(result: QueryResult): Set<String> {
        val paths = linkedSetOf<String>()
        when (result) {
            is QueryResult.Origin -> {
                paths += result.origin.path
            }

            is QueryResult.Source -> {
                result.excerpt.location
                    ?.file
                    ?.let(paths::add)
            }

            is QueryResult.Inspect -> {
                paths += result.origin.originFiles()
                result.source.sourceFiles().forEach(paths::add)
            }

            is QueryResult.EnvironmentEndpoints -> {
                listOf(result.begin, result.end).forEach { endpoint ->
                    paths += endpoint.origin.originFiles()
                    endpoint.source.sourceFiles().forEach(paths::add)
                }
            }

            is QueryResult.PGFKey -> {
                paths += result.origin.originFiles()
                result.source.sourceFiles().forEach(paths::add)
            }

            is QueryResult.DefinitionCatalog -> {
                result.files.forEach { file ->
                    paths += file.origin.path
                    file.definitions.forEach { definition ->
                        definition.source
                            ?.location
                            ?.file
                            ?.let(paths::add)
                    }
                }
            }

            is QueryResult.ComponentMetadata -> {
                result.file?.path?.let(paths::add)
            }

            is QueryResult.Failure,
            is QueryResult.Meaning,
            is QueryResult.Value,
            -> {}
        }
        return paths
    }

    private fun FactResult<DefinitionOrigin>.originFiles(): List<String> =
        when (this) {
            is FactResult.Success -> listOf(value.path)

            is FactResult.Unsupported,
            is FactResult.NotApplicable,
            is FactResult.Failure,
            -> emptyList()
        }

    private fun FactResult<SourceExcerpt>.sourceFiles(): List<String> =
        when (this) {
            is FactResult.Success -> locationFiles(value.location)

            is FactResult.Unsupported,
            is FactResult.NotApplicable,
            is FactResult.Failure,
            -> emptyList()
        }

    private fun locationFiles(location: SourceLocation?): List<String> = location?.file?.let(::listOf) ?: emptyList()

    private fun stampOf(path: String): StoredCacheStamp =
        try {
            val metadata = files.metadataOrNull(path.toPath())
            if (metadata != null && metadata.isRegularFile) {
                StoredCacheStamp(
                    size = metadata.size ?: 0L,
                    mtime = metadata.lastModifiedAtMillis ?: 0L,
                    present = true,
                )
            } else {
                MISSING_STAMP
            }
        } catch (_: Exception) {
            MISSING_STAMP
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

    /** Markers and constants for the TreasureMap cache format. */
    public companion object {
        /** The TreasureMap cache schema marker. */
        public const val SCHEMA: Int = 4
    }
}

private val TreasureMapDb.entries: TreasureMapCollection<StoredInspectionEntry>
    get() = collection("entries", schemaVersion = TreasureMapInspectionCache.SCHEMA)

private fun StoredInspectionEntry.matches(
    key: InspectionCacheKey,
    backendVersion: String,
): Boolean =
    marker == ENTRY_MARKER &&
        schemaVersion == TreasureMapInspectionCache.SCHEMA &&
        this.key == key.encodedBytes().base64() &&
        this.backendVersion == backendVersion

private fun StoredInspectionEntry.matchesReadable(): Boolean =
    marker == ENTRY_MARKER &&
        schemaVersion == TreasureMapInspectionCache.SCHEMA &&
        key.decodeBase64() != null &&
        payload.decodeBase64() != null

private fun StoredInspectionEntry.isFresh(files: FileSystem): Boolean =
    stamps.all { (path, stored) ->
        stored == stampOf(files, path)
    }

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
            MISSING_STAMP
        }
    } catch (_: Exception) {
        MISSING_STAMP
    }

private val MISSING_STAMP = StoredCacheStamp(size = -1L, mtime = -1L, present = false)
private val WINDOWS_ABSOLUTE = Regex("^[A-Za-z]:[\\\\/].*")
private const val ENTRY_MARKER: String = "cartouche-cache-treasuremap/1"
