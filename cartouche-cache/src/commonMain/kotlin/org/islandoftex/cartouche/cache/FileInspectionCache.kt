// SPDX-License-Identifier: BSD-3-Clause
@file:OptIn(kotlin.concurrent.atomics.ExperimentalAtomicApi::class)

package org.islandoftex.cartouche.cache

import okio.Buffer
import okio.ByteString
import okio.FileSystem
import okio.IOException
import okio.Path
import okio.Path.Companion.toPath
import okio.buffer
import okio.use
import org.islandoftex.cartouche.ControlSequence
import org.islandoftex.cartouche.QueryResult
import kotlin.concurrent.atomics.AtomicLong
import kotlin.random.Random
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours

/** The default time a file-cached inspection answer is served. */
public val DEFAULT_FILE_TIME_TO_LIVE: Duration = 24.hours

/**
 * A file-backed [InspectionCache] with checksummed entries, bounded storage,
 * atomic replacement, and explicit invalidation.
 *
 * One file holds one cached answer. The file name is the deterministic key
 * hash; the entry itself also carries the complete encoded key so a hash
 * collision is a miss rather than a wrong answer. Every entry is verified by
 * checksum before use. Read and write failures degrade to misses or skipped
 * writes.
 *
 * @property directory the directory where cache files live.
 * @property timeToLive how long a cached answer is served.
 * @property maxBytes how many bytes the cache files may take on disk.
 */
public class FileInspectionCache internal constructor(
    public val directory: String,
    public val timeToLive: Duration,
    public val maxBytes: Long,
    private val clock: Clock,
    private val files: FileSystem,
) : InspectionCache {
    /**
     * Creates a file cache using the platform file system and wall clock.
     *
     * @param directory the directory where cache files live.
     * @param timeToLive how long a cached answer is served.
     * @param maxBytes how many bytes the cache files may take on disk.
     */
    public constructor(
        directory: String,
        timeToLive: Duration = DEFAULT_FILE_TIME_TO_LIVE,
        maxBytes: Long = DEFAULT_MAX_BYTES,
    ) : this(directory, timeToLive, maxBytes, Clock.System, platformFileSystem)

    init {
        require(directory.isNotBlank()) {
            "The cache directory cannot be blank."
        }
        require(timeToLive > Duration.ZERO) {
            "The time to live is $timeToLive: it must be longer than nothing."
        }
        require(maxBytes > 0L) {
            "The budget is $maxBytes bytes: it must hold something."
        }
    }

    private val root: Path = directory.toPath()

    override fun get(key: InspectionCacheKey): QueryResult? {
        val path = pathFor(key)
        val header = readHeader(path, maxBytes) ?: return null
        val matchesKey = header.keyBytes == key.encodedBytes()
        val stale = isStale(header.writtenAt, now())
        return when {
            !matchesKey -> {
                null
            }

            stale -> {
                delete(path)
                null
            }

            else -> {
                decodeResult(key.query, header.payload)
            }
        }
    }

    override fun put(
        key: InspectionCacheKey,
        result: QueryResult,
    ) {
        val payload = encodeResult(result)
        val writtenAt = now()
        val bytes = encodeCacheFile(key, payload, writtenAt)
        if (bytes.size.toLong() > maxBytes) {
            return
        }
        val path = pathFor(key)
        val temporary = temporaryPath(path)
        val written =
            try {
                files.createDirectories(root)
                files.sink(temporary).buffer().use { sink -> sink.write(bytes) }
                files.atomicMove(temporary, path)
                true
            } catch (_: Exception) {
                delete(temporary)
                false
            }
        if (!written) {
            return
        }
        try {
            evict(writtenAt)
        } catch (_: Exception) {
            // A failed sweep never invalidates the freshly stored answer.
        }
    }

    override fun contains(controlSequence: ControlSequence): Boolean {
        val now = now()
        for (path in cachePaths()) {
            val header = readHeader(path, maxBytes) ?: continue
            if (
                controlSequence.name in header.names &&
                !isStale(header.writtenAt, now)
            ) {
                return true
            }
        }
        return false
    }

    override fun invalidate(controlSequence: ControlSequence): Int {
        var dropped = 0
        for (path in cachePaths()) {
            val header = readHeader(path, maxBytes) ?: continue
            if (controlSequence.name in header.names && delete(path)) {
                dropped++
            }
        }
        return dropped
    }

    override fun invalidateAll() {
        for (path in cachePaths()) {
            delete(path)
        }
        for (path in temporaryPaths()) {
            delete(path)
        }
    }

    override val size: Int
        get() {
            val now = now()
            return cachePaths().count { path ->
                val header = readHeader(path, maxBytes)
                header != null && !isStale(header.writtenAt, now)
            }
        }

    private fun pathFor(key: InspectionCacheKey): Path = root / "${key.fileHash()}$CACHE_SUFFIX"

    private fun temporaryPath(path: Path): Path {
        val name =
            "${path.name}.${Random.Default.nextLong().toString(HEX_RADIX)}" +
                "-${temporaryCounter.addAndFetch(1L)}$TEMPORARY_SUFFIX"
        return root / name
    }

    private fun now(): Long = clock.now().toEpochMilliseconds()

    private fun isStale(
        writtenAt: Long,
        now: Long,
    ): Boolean = now - writtenAt >= timeToLive.inWholeMilliseconds

    private fun readHeader(
        path: Path,
        limit: Long,
    ): CacheFileHeader? =
        try {
            val metadata = files.metadataOrNull(path)
            val size = metadata?.size
            if (size != null && size > limit) {
                null
            } else {
                files.source(path).buffer().use { source ->
                    decodeCacheFile(source.readByteString(), limit)
                }
            }
        } catch (_: IOException) {
            null
        } catch (_: Exception) {
            null
        }

    private fun evict(now: Long) {
        val paths = cachePaths()
        val records = paths.map { path -> path to (metadata(path)?.size ?: 0L) }
        var total = records.sumOf { (_, size) -> size }
        if (total <= maxBytes) {
            return
        }
        val live = mutableListOf<Triple<Path, Long, CacheFileHeader>>()
        for ((path, size) in records) {
            val header = readHeader(path, maxBytes)
            if (header == null) {
                if (delete(path)) {
                    total -= size
                }
                continue
            }
            if (isStale(header.writtenAt, now)) {
                if (delete(path)) {
                    total -= size
                }
            } else {
                live += Triple(path, size, header)
            }
        }
        val target = maxBytes.lowWaterMark()
        for ((path, size, _) in live.sortedBy { (_, _, header) -> header.writtenAt }) {
            if (total <= target) {
                break
            }
            if (delete(path)) {
                total -= size
            }
        }
    }

    private fun metadata(path: Path): okio.FileMetadata? =
        try {
            files.metadataOrNull(path)
        } catch (_: IOException) {
            null
        } catch (_: Exception) {
            null
        }

    private fun delete(path: Path): Boolean =
        try {
            files.delete(path, mustExist = false)
            true
        } catch (_: IOException) {
            false
        } catch (_: Exception) {
            false
        }

    private fun cachePaths(): List<Path> = pathsWithSuffix(CACHE_SUFFIX)

    private fun temporaryPaths(): List<Path> = pathsWithSuffix(TEMPORARY_SUFFIX)

    private fun pathsWithSuffix(suffix: String): List<Path> {
        val listing =
            try {
                files.listOrNull(root)
            } catch (_: IOException) {
                null
            } catch (_: Exception) {
                null
            } ?: return emptyList()
        return listing.filter { path -> path.name.endsWith(suffix) }
    }

    private companion object {
        const val CACHE_SUFFIX = ".cache"
        const val TEMPORARY_SUFFIX = ".tmp"
        const val HEX_RADIX = 16
    }
}

private val temporaryCounter = AtomicLong(0L)

private data class CacheFileHeader(
    val writtenAt: Long,
    val names: List<String>,
    val keyBytes: ByteString,
    val payload: ByteString,
)

private fun encodeCacheFile(
    key: InspectionCacheKey,
    payload: ByteString,
    writtenAt: Long,
): ByteString {
    val keyBytes = key.encodedBytes()
    val names = key.names().sorted()
    val body = Buffer()
    body.writeUtf8("CARTV1")
    body.writeLong(writtenAt)
    body.writeInt(names.size)
    names.forEach { name -> body.writeText(name) }
    body.writeInt(keyBytes.size)
    body.write(keyBytes)
    body.writeInt(payload.size)
    body.write(payload)
    val bodyBytes = body.readByteString()
    val checksum = bodyBytes.fnv1a().toLong()
    return Buffer()
        .write(bodyBytes)
        .writeLong(checksum)
        .readByteString()
}

private fun decodeCacheFile(
    bytes: ByteString,
    limit: Long,
): CacheFileHeader? =
    try {
        if (bytes.size < CHECKSUM_BYTES) {
            return null
        }
        val bodySize = bytes.size - CHECKSUM_BYTES
        if (bodySize > limit) {
            return null
        }
        val reader = Buffer().write(bytes)
        val body = reader.readByteString(bodySize.toLong())
        val checksum = reader.readLong()
        if (body.fnv1a().toLong() != checksum) {
            return null
        }
        val content = Buffer().write(body)
        if (content.readUtf8(FILE_MAGIC_BYTES) != "CARTV1") {
            return null
        }
        val writtenAt = content.readLong()
        val namesCount = content.readInt()
        if (namesCount < 0 || namesCount > MAX_HEADER_NAMES) {
            return null
        }
        val names = List(namesCount) { content.readText() }
        val keySize = content.readInt()
        if (keySize < 0 || keySize > bodySize) {
            return null
        }
        val keyBytes = content.readByteString(keySize.toLong())
        val payloadSize = content.readInt()
        if (payloadSize < 0 || payloadSize > bodySize) {
            return null
        }
        val payload = content.readByteString(payloadSize.toLong())
        if (!content.exhausted()) {
            return null
        }
        CacheFileHeader(writtenAt, names, keyBytes, payload)
    } catch (_: Exception) {
        null
    }

private const val FILE_MAGIC_BYTES = 6L
private const val CHECKSUM_BYTES = 8
private const val MAX_HEADER_NAMES = 10_000
