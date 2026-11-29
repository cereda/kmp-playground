// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

private const val KIB = 1024
private const val MIB = KIB * KIB
private const val DEFAULT_BLOCK_BYTES = 4 * KIB
private const val DEFAULT_BLOOM_BITS_PER_KEY = 10
private const val DEFAULT_COMPACTION_MAX_MERGE = 10
private const val DEFAULT_FORCE_COMPACTION_AT = 20
private const val DEFAULT_WRITE_STALL_AT = 40

/** How much of a crash a write survives; see [TreasureMapOptions.durability]. */
public enum class Durability {
    /** Writes reach the OS before returning: survives a process crash, not a power cut. Fast. */
    ProcessCrash,

    /**
     * Every commit is fsynced before the call returns: survives power loss. Costs one fsync per commit, so write in batches or
     * transactions; concurrent writers share fsyncs (group commit), so many writers cost little more than one. A write can be
     * visible to readers a moment before it is durable, but the call that made it returns only after. Group commit applies to
     * directory storage; in single-file storage commits do not share fsyncs.
     */
    PowerLoss,
}

/** Block compression for tables; see [TreasureMapOptions.compression]. */
public enum class Compression {
    /** Store blocks as-is. */
    None,

    /** LZ4-compress data blocks when it saves more than 12.5%. Fast and a clear win for repetitive data. */
    Lz4,
}

/**
 * The table-merging policy; see [TreasureMapOptions.compactionStrategy].
 */
public enum class CompactionStrategy {
    /**
     * Merge runs of similarly-sized, age-adjacent tables (the classic size-tiered policy). Write amplification is low
     * and predictable; reads may touch many tables.
     */
    SizeTiered,

    /**
     * Keep level 1 and below key-range disjoint and push tables down as each level outgrows ten times its predecessor
     * (the classic leveled policy). Reads touch at most one table per level; writes pay more rewriting.
     */
    Leveled,
}

/** Who may open a database for writing; see [TreasureMapOptions.lockPolicy]. */
public enum class LockPolicy {
    /**
     * The open claims the database for this process (a `LOCK` file next to the data, created atomically); a second
     * open of the same database — in this or any other process — fails with [DatabaseLockedException]. This is the
     * default: two writing processes would race their manifests and corrupt the database.
     */
    Refuse,

    /** No locking. Only safe when you KNOW a second writer cannot happen; two writers lose data silently. */
    Off,
}

/** What an open does to the world; see [TreasureMapOptions.openMode]. */
public enum class OpenMode {
    /**
     * The open is a writing open: it claims the database against other writers (see [LockPolicy.Refuse]) and
     * owns the manifest, the write-ahead log and the background work. This is the default.
     */
    ReadWrite,

    /**
     * The open is a cross-process read-only follower (see USAGE.md, section 21, "Read-only opens"): it never
     * claims the `LOCK`, owns nothing, and sees a snapshot of the database as of its open — tables, manifest and
     * the write-ahead log tail, read once. Reads, scans, snapshots, `verify()` and backups work; every write
     * operation and the change feed are refused. Directory mode only.
     */
    ReadOnly,
}

/**
 * Tuning knobs for [TreasureMapDb.open] / [treasureMap]. Every option has a default that was chosen by measurement; most
 * applications only set [blockCacheBytes] (the `cache` alias) and [durability].
 *
 * ```
 * treasureMap(Storage.directory(fs, "/data/db")) {
 *     cache = 128.mb
 *     durability = Durability.PowerLoss
 * }
 * ```
 */
public class TreasureMapOptions {
    /** Compression applied to table data blocks. Default [Compression.Lz4]. */
    public var compression: Compression = Compression.Lz4

    /**
     * Size at which the active memtable is frozen and flushed to a table. Larger means fewer, bigger tables, more RAM and a longer
     * log to replay after a crash. The default is a good size: larger ones did not speed up sustained loads in the benchmarks, and
     * with random keys they were slower. Worst-case memory is about `(1 + maxImmutableMemTables) * memTableBytes`.
     */
    public var memTableBytes: Long = 8L * MIB

    /**
     * Target uncompressed size of a table data block. Larger blocks compress better and load faster but cost more per point read,
     * which fetches, checks and decompresses a whole block (16 KiB blocks made random reads about 2.7 times slower in the benchmarks).
     */
    public var blockBytes: Int = DEFAULT_BLOCK_BYTES

    /**
     * How many handles to the same file each table rotates its block reads over (default 4; 1 uses a single handle).
     * On the JVM, Okio synchronizes every call on a handle, so with one handle only one cache miss at a time can read from
     * a table; with several, misses of concurrent readers overlap (8 concurrent random reads in directory mode: about 490k/s
     * with one handle, about 740k/s with four). Each extra handle is an open file per table (in single-file mode, a cheap
     * view of the container instead), so lower this on platforms with a tight open-file limit, such as iOS. Values below 1 count as 1.
     */
    public var readHandlesPerTable: Int = 4

    /** Capacity of the shared cache of decoded blocks, in bytes. 0 disables the cache. */
    public var blockCacheBytes: Long = 32L * MIB

    /** Bloom filter size per key; 10 gives about 1% false positives and makes lookups of absent keys nearly free. */
    public var bloomBitsPerKey: Int = DEFAULT_BLOOM_BITS_PER_KEY

    /** What a write survives; see [Durability]. Default [Durability.ProcessCrash]. */
    public var durability: Durability = Durability.ProcessCrash

    /**
     * Dispatcher for all (blocking) file I/O and background work. Calls made from a coroutine already running on
     * this dispatcher do not pay for a thread switch, so call the database from the dispatcher you configure here.
     */
    public var dispatcher: CoroutineDispatcher = Dispatchers.Default

    /** Writers suspend while this many frozen memtables are waiting to be flushed (flush backpressure). */
    public var maxImmutableMemTables: Int = 4

    /**
     * How many frozen memtables may be written to tables at the same time. Turning a memtable into a table (encoding,
     * LZ4, checksums, bloom filter) is the CPU-bound step that limits sustained write speed; the tables are still
     * published oldest first. 1 writes them strictly one after another.
     */
    public var flushParallelism: Int = 2

    /** Size-tiered compaction merges once this many same-tier tables are adjacent... */
    public var compactionMinMerge: Int = 4

    /** ...and never merges more than this many at once. */
    public var compactionMaxMerge: Int = DEFAULT_COMPACTION_MAX_MERGE

    /**
     * Whether an open claims the database against other writers (see [LockPolicy.Refuse]) or not ([LockPolicy.Off]).
     * The claim costs one file creation at open and one deletion at close — nothing on the read or write paths.
     */
    public var lockPolicy: LockPolicy = LockPolicy.Refuse

    /**
     * Whether the open is a writing open ([OpenMode.ReadWrite], the default) or a cross-process read-only
     * follower ([OpenMode.ReadOnly]). The lock policy only applies to writing opens: a follower never claims
     * the `LOCK` and never refuses a writer, and the writer never refuses the follower.
     */
    public var openMode: OpenMode = OpenMode.ReadWrite

    /**
     * How many compactions may run at the same time (on disjoint sets of tables). One long merge of big tables then
     * does not hold up the small, frequent merges that keep the table count, and so read cost and write stalls, down.
     * 1 restores strictly sequential compaction.
     */
    public var compactionParallelism: Int = 2

    /** If the table count exceeds this, compaction runs even when no tier is full. */
    public var forceCompactionAt: Int = DEFAULT_FORCE_COMPACTION_AT

    /**
     * Which table-merging policy to run (per database; the default is the size-tiered one measured into the other
     * defaults). Leveled keeps level 1 and below key-range disjoint, so reads touch at most one table per level and
     * get rarer as data sinks; the cost is more rewriting on the write path. The levels ride the manifest's existing
     * rank field (packed), so a database can switch strategies between sessions and old databases open unchanged.
     */
    public var compactionStrategy: CompactionStrategy = CompactionStrategy.SizeTiered

    /** Writers suspend while the table count is at or above this (compaction is far behind). */
    public var writeStallAt: Int = DEFAULT_WRITE_STALL_AT

    /**
     * Fails with [IllegalArgumentException] when the options cannot work. The builders run it after the
     * configuration block (the values are plain vars, so constructor-time checks would only see defaults).
     * The threshold order matters most: compaction must be forced BEFORE writers stall, or the stall could
     * wait for a compaction that no rule would ever start (a deadlock).
     */
    public fun validate() {
        require(memTableBytes >= MIN_MEMTABLE_BYTES) { "memTableBytes must be at least 1 KiB (is $memTableBytes)" }
        require(blockBytes >= MIN_BLOCK_BYTES) { "blockBytes must be at least 64 (is $blockBytes)" }
        require(bloomBitsPerKey in 1..MAX_BLOOM_BITS_PER_KEY) { "bloomBitsPerKey must be in 1..32 (is $bloomBitsPerKey)" }
        require(maxImmutableMemTables >= 1) { "maxImmutableMemTables must be at least 1 (is $maxImmutableMemTables)" }
        require(flushParallelism >= 1) { "flushParallelism must be at least 1 (is $flushParallelism)" }
        require(compactionMinMerge >= 2) { "compactionMinMerge must be at least 2 (is $compactionMinMerge)" }
        require(compactionMaxMerge >= compactionMinMerge) {
            "compactionMaxMerge ($compactionMaxMerge) must not be below compactionMinMerge ($compactionMinMerge)"
        }
        require(compactionParallelism >= 1) { "compactionParallelism must be at least 1 (is $compactionParallelism)" }
        require(forceCompactionAt >= compactionMinMerge) {
            "forceCompactionAt ($forceCompactionAt) must not be below compactionMinMerge ($compactionMinMerge): " +
                "compaction must be able to start before the table count reaches the writers' stall line"
        }
        require(writeStallAt > forceCompactionAt) {
            "writeStallAt ($writeStallAt) must be above forceCompactionAt ($forceCompactionAt): " +
                "compaction must be forced BEFORE writers stall, or they stall forever"
        }
    }

    private companion object {
        const val MIN_MEMTABLE_BYTES = 1024L
        const val MIN_BLOCK_BYTES = 64
        const val MAX_BLOOM_BITS_PER_KEY = 32
    }
}

/**
 * A cheap snapshot of the database's size and cache behavior, from [TreasureMapDb.stats].
 *
 * @property tables Number of tables on disk. A read consults them newest to oldest, skipping any whose key range or bloom filter
 *   rules the key out, so fewer tables means less work per read.
 * @property immutableMemTables Frozen memtables waiting to be flushed.
 * @property memTableBytes Estimated memory held by the active and frozen memtables.
 * @property tableBytes Total size of all tables on disk.
 * @property blockCacheHits Block lookups served from memory.
 * @property blockCacheMisses Block lookups that had to read, checksum and decompress a block.
 * @property writeStalls How many writes had to wait because flushing or compaction was behind (since the database was opened).
 * @property writeStallMillis Total time those writes spent waiting. Large values mean writes arrive faster than background work can absorb.
 * @property tableStalls The part of [writeStalls] that began because the table count had reached `writeStallAt` (compaction is behind).
 *   The rest waited for frozen memtables to be flushed (the flusher is behind, or the CPU is saturated).
 * @property compactions Compactions completed since the database was opened.
 * @property bytesCompacted Total size of the tables those compactions wrote.
 * @property commits Writes, batches and transactions committed since the database was opened.
 * @property walSyncs fsyncs of the write-ahead log issued for commits (`Durability.PowerLoss` only). Fewer than [commits] means
 *   concurrent writers shared fsyncs (group commit); `commits / walSyncs` is the average group size.
 * @property bytesFlushed Total size of the tables that flushes wrote. `(bytesFlushed + bytesCompacted) / bytesFlushed` is the write
 *   amplification of the table files (the write-ahead log is extra).
 */
public data class TreasureMapStats(
    public val tables: Int,
    public val immutableMemTables: Int,
    public val memTableBytes: Long,
    public val tableBytes: Long,
    public val blockCacheHits: Long = 0,
    public val blockCacheMisses: Long = 0,
    public val writeStalls: Long = 0,
    public val writeStallMillis: Long = 0,
    public val tableStalls: Long = 0,
    public val compactions: Long = 0,
    public val bytesCompacted: Long = 0,
    public val bytesFlushed: Long = 0,
    public val commits: Long = 0,
    public val walSyncs: Long = 0,
)
