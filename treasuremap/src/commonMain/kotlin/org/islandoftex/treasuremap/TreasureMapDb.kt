// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.IOException
import okio.Path
import org.islandoftex.treasuremap.internal.BlockCache
import org.islandoftex.treasuremap.internal.Entry
import org.islandoftex.treasuremap.internal.EntryIterator
import org.islandoftex.treasuremap.internal.FileMeta
import org.islandoftex.treasuremap.internal.Manifest
import org.islandoftex.treasuremap.internal.ManifestState
import org.islandoftex.treasuremap.internal.MemTable
import org.islandoftex.treasuremap.internal.MergingIterator
import org.islandoftex.treasuremap.internal.SortedEntries
import org.islandoftex.treasuremap.internal.SsTable
import org.islandoftex.treasuremap.internal.SsTableWriter
import org.islandoftex.treasuremap.internal.StateLock
import org.islandoftex.treasuremap.internal.VersionEdit
import org.islandoftex.treasuremap.internal.Wal
import org.islandoftex.treasuremap.internal.compareBytes
import org.islandoftex.treasuremap.internal.ignoringErrors
import org.islandoftex.treasuremap.internal.syncFile
import kotlin.coroutines.ContinuationInterceptor
import kotlin.coroutines.coroutineContext
import kotlin.random.Random
import kotlin.text.toHexString
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** A merge checks every this many entries whether the database is closing. */
private const val CANCEL_CHECK_INTERVAL = 4096
private const val BACKUP_BATCH = 1000

/** The highest level leveled compaction pushes data into; the last level absorbs everything and drops tombstones. */
private const val MAX_LEVEL = 7

/** The recency field's width inside a packed rank: the level sits above it. */
private const val RECENCY_BITS = 40

/** How many times bigger each leveled level may grow compared to the one above it. */
private const val LEVEL_GROWTH = 10L

/** How many times the manifest re-read may race a compaction merge before the incremental backup gives up. */
private const val BACKUP_RETRIES = 8

/** Marks "the snapshot a point read worked from went stale: take a fresh one". Compared by identity, never returned to callers. */
private val RETRY = ByteArray(0)

/**
 * A key and its value, as returned by [TreasureMapDb.scan], [ReadableStore.scan] and [TreasureMapDb.observe].
 *
 * @property key The key bytes.
 * @property value The value bytes.
 */
public class KeyValue(
    public val key: ByteArray,
    public val value: ByteArray,
)

/** Common read surface of the live database and of a [Snapshot]. */
public interface ReadableStore {
    /** Returns the value stored under [key], or null if there is none. */
    public suspend fun get(key: ByteArray): ByteArray?

    /** Ordered scan of live keys in `[start, endExclusive)`; null bounds are open. [descending] walks the range top-down. */
    public fun scan(
        start: ByteArray? = null,
        endExclusive: ByteArray? = null,
        descending: Boolean = false,
    ): Flow<KeyValue>
}

internal class ReadView(
    val mems: List<SortedEntries>,
    val tables: List<SsTable>,
) {
    fun get(key: ByteArray): Entry? = mems.firstNotNullOfOrNull { it.find(key) } ?: tables.firstNotNullOfOrNull { it.get(key) }

    /**
     * Iterator over the keys in `[start, end)`: either direction. Tables whose range lies wholly outside the
     * bounds are left out: they cannot contribute. Descending children must all descend (they are merged top-down).
     */
    fun iterator(
        start: ByteArray?,
        end: ByteArray? = null,
        descending: Boolean = false,
    ): EntryIterator {
        val children = ArrayList<EntryIterator>(mems.size + tables.size)
        for (m in mems) children.add(m.iterator(start, end, descending))
        for (t in tables) if (t.overlaps(start, end)) children.add(t.iterator(start, end, descending))
        return MergingIterator(children, descending)
    }
}

private fun scanView(
    view: ReadView,
    start: ByteArray?,
    end: ByteArray?,
    descending: Boolean = false,
): Flow<KeyValue> =
    flow {
        val iter = view.iterator(start, end, descending)
        while (iter.valid) {
            // walkers enforce their own in-range bounds; this break is the reader's defense-in-depth stop
            val outOfRange =
                if (descending) {
                    start != null && compareBytes(iter.key, start) < 0
                } else {
                    end != null && compareBytes(iter.key, end) >= 0
                }
            if (outOfRange) break
            val v = iter.value
            if (v != null) emit(KeyValue(iter.key, v))
            iter.next()
        }
    }

/** Fetches several keys, paying for one dispatcher switch when the store supports it. */
internal suspend fun ReadableStore.fetchMany(keys: List<ByteArray>): List<ByteArray?> =
    when (this) {
        is TreasureMapDb -> getMany(keys)
        is Snapshot -> getMany(keys)
        else -> keys.map { get(it) }
    }

/** A frozen, consistent view of the database. Obtain via [TreasureMapDb.withSnapshot]. */
public class Snapshot internal constructor(
    private val view: ReadView,
    private val dispatcher: CoroutineDispatcher,
) : ReadableStore {
    override suspend fun get(key: ByteArray): ByteArray? = withContext(dispatcher) { view.get(key)?.value }

    /**
     * Reads many keys from the frozen view with ONE dispatcher switch; order preserved, absent keys null.
     */
    public suspend fun getMany(keys: List<ByteArray>): List<ByteArray?> = withContext(dispatcher) { keys.map { view.get(it)?.value } }

    override fun scan(
        start: ByteArray?,
        endExclusive: ByteArray?,
        descending: Boolean,
    ): Flow<KeyValue> = scanView(view, start, endExclusive, descending).flowOn(dispatcher)
}

/**
 * TreasureMap: an embedded, pure-Kotlin LSM-tree key-value database. Open one with [treasureMap] (or [TreasureMapDb.open]) and a
 * [Storage]; everything else is on this class:
 *
 *  - a raw ordered byte key-value API: [get], [put], [delete], [write] (atomic batches), [scan], [withSnapshot] and [transaction];
 *  - typed collections with secondary indexes, queries and observable results, via `collection<T>(name)`;
 *  - maintenance and diagnostics: [flush], [compactAll], [sync] and [stats].
 *
 * ```
 * treasureMap(Storage.directory(FileSystem.SYSTEM, "/data/db")).use { db ->
 *     db.put("hello".encodeToByteArray(), "world".encodeToByteArray())
 *     println(db.get("hello".encodeToByteArray())?.decodeToString())   // world
 * }
 * ```
 *
 * Concurrency: any number of concurrent readers; writers are serialized (a batch or transaction is applied atomically).
 * One process per database. Always call [close]: it releases the files, and unflushed data stays in the write-ahead log and
 * is recovered on the next open. What a write survives depends on [TreasureMapOptions.durability].
 */
public class TreasureMapDb private constructor(
    private val fs: FileSystem,
    private val dir: Path,
    private val opts: TreasureMapOptions,
    private val onClose: (() -> Unit)?,
    private val lockFs: FileSystem, // the file system the lock lives on (the HOST for single-file mode)
    private val lockPath: Path?, // the owner claim: created at open, deleted at close (null = LockPolicy.Off)
) : ReadableStore {
    // ---- state ------------------------------------------------------------------------------
    private val stateLock = StateLock() // guards the fields marked [lock]: readers take a stripe, writers take all
    private val writeMutex = Mutex() // serializes writers, rotation, wal handle

    // Group commit (Durability.PowerLoss). Writers append under writeMutex, then wait for their record to be fsynced OUTSIDE it, so
    // others can append meanwhile. The first waiter to get syncMutex becomes the leader: one fsync covers everything appended so
    // far, and the waiters behind it find their record already durable. syncMutex is also held while the log is swapped or closed.
    private val syncMutex = Mutex()
    private val appendedSeq = MutableStateFlow(0L) // commits appended to the log so far (changed only under writeMutex)
    private val durableSeq = MutableStateFlow(0L) // every commit up to this one is on disk (PowerLoss only)
    private val walSyncs = MutableStateFlow(0L) // fsyncs issued for commits
    private val manifestMutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + opts.dispatcher)
    private val cache = if (opts.blockCacheBytes > 0) BlockCache(opts.blockCacheBytes) else null

    private lateinit var active: MemTable // [lock]
    private var imm: List<MemTable> = emptyList() // [lock] newest first, copy-on-write
    private var tables: List<SsTable> = emptyList() // [lock] newest first, copy-on-write
    private var nextId = 1L // [lock]
    private var nextRank = 1L // [lock]
    private var closed = false // [lock]
    private var failure: Throwable? = null // [lock]
    private val busy = HashSet<Long>() // [lock] ids of tables claimed by a running compaction
    private val levelBusy = HashSet<Int>() // [lock] levels a leveled compaction is currently merging into
    private var largeRunning = 0 // [lock] running compactions that merge tier-2-or-bigger tables
    private var flushSizeEstimate = 0L // [lock] smoothed size of a freshly flushed table: the base of the compaction tiers
    private var observers: List<Observer> = emptyList() // [lock] copy-on-write

    private lateinit var wal: Wal // writeMutex
    private lateinit var manifest: Manifest // manifestMutex

    private val immCount = MutableStateFlow(0)
    private val tableCount = MutableStateFlow(0)
    private val flushSignal = Channel<Unit>(Channel.CONFLATED)
    private val compactTrigger = MutableStateFlow(0L) // bumped whenever new compaction work may exist
    private val activeCompactions = MutableStateFlow(0) // compactions running right now
    private val exclusiveCompactions = MutableStateFlow(0) // > 0 while compactAll() needs the tables to itself
    private val stalls = MutableStateFlow(0L) // writes that had to wait for flush/compaction, and for how long
    private val stallNanos = MutableStateFlow(0L)
    private val tableStalls = MutableStateFlow(0L) // the part of [stalls] caused by the table count (compaction behind)
    private val compactionsDone = MutableStateFlow(0L)
    private val compactedBytes = MutableStateFlow(0L)
    private val flushedBytes = MutableStateFlow(0L)

    /** Opens databases. */
    public companion object {
        /** Opens (creating if needed) the database described by [storage]. */
        public suspend fun open(
            storage: Storage,
            configure: TreasureMapOptions.() -> Unit = {},
        ): TreasureMapDb {
            val o = TreasureMapOptions().apply(configure)
            o.validate()
            // refused BEFORE the storage opens: a portable container must not be created (or even opened
            // read-write) on behalf of a call that can never own it
            if (o.openMode == OpenMode.ReadOnly) {
                check(!storage.isSingleFile) {
                    "a read-only open (OpenMode.ReadOnly) is directory mode only: one portable file means one " +
                        "container owner by design. Use Storage.directory(...), or copy the file and open the copy."
                }
            }
            val opened =
                withContext(o.dispatcher) { storage.open() }
            try {
                if (o.openMode == OpenMode.ReadOnly) return openReadOnly(opened.fs, opened.dir, o, opened.close)
                val lockPath = if (o.lockPolicy == LockPolicy.Off) null else claimOwnerLock(o, opened.lockFs, opened.lockPath)
                try {
                    return openWith(opened.fs, opened.dir, o, opened.close, opened.lockFs, lockPath)
                } catch (t: Throwable) {
                    lockPath?.let { ignoringErrors { opened.lockFs.delete(it) } }
                    throw t
                }
            } catch (t: Throwable) {
                opened.close?.invoke()
                throw t
            }
        }

        /**
         * Opens the database read-only (a cross-process follower, `openMode = OpenMode.ReadOnly`): no `LOCK` claim
         * (a reader cannot race the manifest or the WAL — that is why the lock refuses only writers), no manifest
         * ownership, no background work. The follower sees a snapshot as of its open: every table, the manifest, and
         * the WAL tail as it stood when the read happened. See USAGE.md, section 21 ("Read-only opens").
         */
        private suspend fun openReadOnly(
            fs: FileSystem,
            dir: Path,
            o: TreasureMapOptions,
            onClose: (() -> Unit)?,
        ): TreasureMapDb {
            val db = TreasureMapDb(fs, dir, o, onClose, fs, lockPath = null)
            try {
                withContext(o.dispatcher) { db.loadReadOnly() }
            } catch (t: Throwable) {
                db.abortOpen()
                throw t
            }
            return db
        }

        /**
         * Claims ownership by atomically creating the lock file ([okio.FileSystem.sink]'s `mustCreate` is the one
         * mutual-exclusion primitive every file system gives us). The file's existence IS the lock: it is never
         * looked at again until close deletes it, which is why this costs nothing on the read or write paths. A
         * crashed owner cannot release it — the recovery step belongs to whoever KNOWS the owner died (the restart
         * script deletes the file and opens again); the library refuses to guess.
         */
        private suspend fun claimOwnerLock(
            o: TreasureMapOptions,
            fs: FileSystem,
            lockPath: Path?,
        ): Path? {
            if (lockPath == null) return null
            try {
                withContext(o.dispatcher) {
                    fs.createDirectories(lockPath.parent!!) // recovery would create it anyway; the lock comes first
                    fs.write(lockPath, mustCreate = true) {
                        write("owner=${Random.nextBytes(16).toHexString()}".encodeToByteArray())
                    }
                }
            } catch (e: IOException) {
                if (fs.exists(lockPath)) {
                    throw DatabaseLockedException(
                        "the database at ${lockPath.parent} is already open for writing (lock file $lockPath). " +
                            "If you are certain the owner is dead, delete the lock file and open again.",
                    )
                }
                throw e
            }
            return lockPath
        }

        private suspend fun openWith(
            fs: FileSystem,
            dir: Path,
            o: TreasureMapOptions,
            onClose: (() -> Unit)?,
            lockFs: FileSystem,
            lockPath: Path?,
        ): TreasureMapDb {
            val db = TreasureMapDb(fs, dir, o, onClose, lockFs, lockPath)
            try {
                withContext(o.dispatcher) { db.recover() }
            } catch (t: Throwable) {
                db.abortOpen()
                throw t
            }
            db.startBackground()
            return db
        }
    }

    // ---- paths ------------------------------------------------------------------------------
    private fun pad(id: Long) = id.toString().padStart(8, '0')

    private fun tablePath(id: Long) = dir / "${pad(id)}.sst"

    private fun walPath(id: Long) = dir / "${pad(id)}.wal"

    private val recovering = ArrayList<SsTable>() // tables opened by recover(), closed if opening fails

    /** True for a read-only follower open (OpenMode.ReadOnly); internal readers use it to skip writer machinery. */
    internal val isReadOnly: Boolean get() = opts.openMode == OpenMode.ReadOnly

    /** The manifest state a read-only open loaded: the loading snapshot (recover() keeps a live Manifest instead). */
    private var manifestState: ManifestState? = null

    /** Releases everything a half-finished open may hold. */
    private fun abortOpen() {
        scope.cancel()
        ignoringErrors { if (::wal.isInitialized) wal.close() }
        ignoringErrors { if (::manifest.isInitialized) manifest.close() }
        for (t in recovering) t.close()
        ignoringErrors { lockPath?.let { lockFs.delete(it) } }
    }

    // ---- recovery ---------------------------------------------------------------------------

    /**
     * Builds the read-only view the follower sees, without any writer machinery: the manifest is loaded through the
     * shared read seam, every table opens a shared read handle that lives for the follower's own lifetime, and the
     * WAL tail decodes into the in-memory snapshot memtable where `recover()` would have flushed it as a table (a
     * live writer can have a frame in flight, so the replay stops at the last intact frame — the same rule crash
     * recovery follows). No `LOCK` file, no manifest handle, no background work, nothing renamed or removed.
     *
     * A writer can move a table into a fresh WAL between the follower's listing and its replay (flush + rotate
     * under a concurrent read). A snapshot that silently misses data is never acceptable: the whole load restarts —
     * the fresh attempt reads the post-flush manifest, so nothing is skipped. The writer's own WAL/bookkeeping
     * deletes tolerate the same window from their side.
     */
    private fun loadReadOnly() {
        var attempt = 0
        while (true) {
            try {
                val state =
                    Manifest.load(fs, dir / Manifest.NAME)
                        ?: throw IOException(
                            "no database at $dir to open read-only: the manifest does not exist. A read-only open reads an " +
                                "existing database; it never creates one.",
                        )
                val names = fs.list(dir)
                val walIds =
                    names
                        .mapNotNull {
                            if (it.name.endsWith(".wal")) it.name.removeSuffix(".wal").toLongOrNull() else null
                        }.sorted()
                val replayed = replayLogs(walIds, state)
                manifestState = state

                val opened = recovering
                for (m in state.files.values.sortedByDescending { it.rank }) {
                    opened.add(SsTable.load(fs, tablePath(m.id), m.id, m.rank, cache, opts.readHandlesPerTable))
                }

                stateLock.write {
                    nextId = nextUnusedId(names, state)
                    nextRank = state.nextRank
                    active = replayed
                    tables = opened.sortedByDescending { it.rank }
                    tableCount.value = tables.size
                }
                return
            } catch (e: IOException) {
                attempt++
                for (t in recovering) t.close()
                recovering.clear()
                if (attempt >= 5) throw e
            }
        }
    }

    private fun recover() {
        fs.createDirectories(dir)
        val manifestPath = dir / Manifest.NAME
        val state = Manifest.load(fs, manifestPath) ?: ManifestState()
        val names = fs.list(dir)

        var next = nextUnusedId(names, state)
        var rank = state.nextRank

        removeLeftovers(names, state)

        val walIds =
            names
                .mapNotNull {
                    if (it.name.endsWith(".wal")) it.name.removeSuffix(".wal").toLongOrNull() else null
                }.sorted()
        val replayed = replayLogs(walIds, state)

        val opened = recovering
        for (m in state.files.values.sortedByDescending { it.rank }) {
            opened.add(SsTable.load(fs, tablePath(m.id), m.id, m.rank, cache, opts.readHandlesPerTable))
        }

        if (replayed.size > 0) {
            val id = next++
            val recency = rank++
            val r = if (opts.compactionStrategy == CompactionStrategy.Leveled) packedRank(0, recency) else recency
            val t =
                writeTable(id, r, replayed.size.toLong()) { w ->
                    val it = replayed.iterator(null)
                    while (it.valid) {
                        w.add(it.key, it.value)
                        it.next()
                    }
                }
            if (t != null) {
                state.files[id] = FileMeta(id, r)
                opened.add(0, t)
            }
        }

        val walId = next++
        state.nextId = next
        state.nextRank = rank
        state.logNumber = walId
        Manifest.writeSnapshot(fs, dir, state)
        manifest = Manifest(fs, manifestPath)
        wal = Wal(fs, walPath(walId))
        for (w in walIds) {
            try {
                fs.delete(walPath(w), mustExist = false)
            } catch (e: IOException) {
                // a follower may still be replaying this WAL while the writer reopens: it is fully superseded
                // (recovery replays only logs the manifest has not covered), so it lingers and is deleted again
            }
        }

        stateLock.write {
            nextId = next
            nextRank = rank
            active = MemTable(walId)
            tables = opened.sortedByDescending { it.rank }
            tableCount.value = tables.size
        }
    }

    /** The first id above every number that starts a file name in [names] and above the manifest's own counter. */
    private fun nextUnusedId(
        names: List<Path>,
        state: ManifestState,
    ): Long {
        var next = state.nextId
        for (p in names) {
            p.name
                .substringBefore('.')
                .toLongOrNull()
                ?.let { next = maxOf(next, it + 1) }
        }
        return next
    }

    /** Removes leftovers of interrupted flushes and compactions: temporary files and tables the manifest does not list. */
    private fun removeLeftovers(
        names: List<Path>,
        state: ManifestState,
    ) {
        for (p in names) {
            val n = p.name
            if (n.endsWith(".tmp")) {
                // a follower can hold a half-built temp file open: it lingers, invisible, and the next open retries
                ignoringErrors { fs.delete(p, mustExist = false) }
            } else if (n.endsWith(".sst")) {
                val id = n.removeSuffix(".sst").toLongOrNull()
                if (id == null || id !in state.files) {
                    // a cross-process follower (or a file-system personality) can still hold it: unlisted tables are
                    // invisible to reads and removed on a later open (USAGE.md, section 21: deferred deletes).
                    ignoringErrors { fs.delete(p, mustExist = false) }
                }
            }
        }
    }

    /** Replays the write-ahead logs not yet covered by a flushed table into a fresh memtable. */
    private fun replayLogs(
        walIds: List<Long>,
        state: ManifestState,
    ): MemTable {
        val replayed = MemTable(-1)
        for (w in walIds) {
            if (w >= state.logNumber) {
                Wal.replay(fs, walPath(w)) { payload ->
                    WriteBatch.forEachOp(payload) { k, v -> replayed.put(k, v) }
                }
            }
        }
        return replayed
    }

    private fun startBackground() {
        scope.launch {
            guarded {
                while (true) {
                    flushSignal.receive()
                    drainFlushes()
                }
            }
        }
        // Several workers, because one long merge of big tables must not hold up the small, frequent merges behind it.
        // They only ever work on disjoint runs of tables, so they never touch the same files.
        repeat(opts.compactionParallelism.coerceAtLeast(1)) {
            scope.launch {
                guarded {
                    var seen = -1L
                    while (true) {
                        compactTrigger.first { it != seen }
                        seen = compactTrigger.value // read before working, so a bump during the work wakes us again
                        while (compactOnce(false) == Compaction.DONE) { /* keep going */ }
                    }
                }
            }
        }
    }

    private suspend fun guarded(block: suspend () -> Unit) {
        try {
            block()
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            fail(t)
        }
    }

    private fun fail(t: Throwable) {
        stateLock.write { if (failure == null) failure = t }
        immCount.value = 0 // wake stalled writers; they will observe the failure
        tableCount.value = 0
    }

    private fun checkOpenLocked() {
        failure?.let { throw TreasureMapException("background failure: ${it.message}", it) }
        check(!closed) { "database is closed" }
    }

    private fun isClosed() = stateLock.read(0) { closed }

    // ---- reads ------------------------------------------------------------------------------

    /** Pins every table, or none. False means one was retired and destroyed meanwhile: the caller starts over. */
    private fun pinAll(ts: List<SsTable>): Boolean {
        for (i in ts.indices) {
            if (!ts[i].tryPin()) {
                for (j in 0 until i) unpinOne(ts[j])
                return false
            }
        }
        return true
    }

    private fun unpinOne(t: SsTable) {
        if (t.unpin()) t.destroy()
    }

    private fun unpinAll(ts: List<SsTable>) {
        for (i in ts.indices) unpinOne(ts[i])
    }

    /** A consistent view of the memtables and tables, with the tables pinned. Release with [release]. */
    private fun acquire(
        copyActive: Boolean,
        start: ByteArray?,
        end: ByteArray?,
    ): ReadView {
        while (true) {
            val view =
                stateLock.read(start?.contentHashCode() ?: 0) {
                    checkOpenLocked()
                    val mems = ArrayList<SortedEntries>(imm.size + 1)
                    if (copyActive) mems.add(active.copyRange(start, end))
                    mems.addAll(imm)
                    ReadView(mems, tables)
                }
            if (pinAll(view.tables)) return view
        }
    }

    private fun release(view: ReadView) = unpinAll(view.tables)

    private suspend fun currentTx(): Transaction? = coroutineContext[Transaction.Key]?.takeIf { it.db === this }

    /**
     * Every capability a write-shape open owns, refused here: a read-only follower (OpenMode.ReadOnly) cannot write,
     * fsync background work it does not own, or subscribe to a commit feed. The snapshot view (reads, scans,
     * snapshots, `verify()`, backups FROM the follower) is exactly what it exists for.
     */
    private fun requireWritable(op: String) {
        if (opts.openMode == OpenMode.ReadOnly) {
            throw IllegalStateException(
                "$op() is not available on a database opened with OpenMode.ReadOnly: a read-only follower owns " +
                    "nothing and sees a snapshot; writes need a writing open. Re-open without OpenMode.ReadOnly for writes.",
            )
        }
    }

    override suspend fun get(key: ByteArray): ByteArray? {
        val tx = currentTx()
        if (tx != null) {
            val k = ByteKey(key)
            if (tx.staged.containsKey(k)) return tx.staged[k]
        }
        return getCommitted(key)
    }

    /** What a point read learns inside its one short critical section. */
    private class Seen(
        val hit: Entry?,
        val imm: List<MemTable>,
        val tables: List<SsTable>,
    )

    private fun getCommittedBlocking(key: ByteArray): ByteArray? {
        val stripe = key.contentHashCode()
        var result: ByteArray? = RETRY
        while (result === RETRY) {
            // One short section on ONE stripe: the active memtable and the (immutable) lists of the rest, consistently.
            val seen =
                stateLock.read(stripe) {
                    checkOpenLocked()
                    val hit = active.find(key)
                    if (hit != null) Seen(hit, emptyList(), emptyList()) else Seen(null, imm, tables)
                }
            result = valueFrom(seen, key)
        }
        return result
    }

    /** The value [seen] holds for [key] (null: absent or deleted), or [RETRY] if a table was destroyed since the snapshot. */
    private fun valueFrom(
        seen: Seen,
        key: ByteArray,
    ): ByteArray? {
        val newer = seen.hit ?: seen.imm.firstNotNullOfOrNull { it.find(key) }
        val candidates = if (newer == null) candidatesFor(seen.tables, key) else null
        return when {
            newer != null -> newer.value
            candidates == null -> null
            else -> lookupPinned(candidates, key)
        }
    }

    /**
     * The tables that may hold [key], or null if none does. Range and bloom checks read immutable in-memory data, so they need
     * no pin: pin (two atomic operations per table, on counters every reader shares) only the tables that may hold the key.
     * A missing key usually pins none.
     */
    private fun candidatesFor(
        all: List<SsTable>,
        key: ByteArray,
    ): List<SsTable>? {
        var candidates: ArrayList<SsTable>? = null
        for (i in all.indices) {
            if (all[i].mayContain(key)) {
                val c = candidates ?: ArrayList<SsTable>(2).also { candidates = it }
                c.add(all[i])
            }
        }
        return candidates
    }

    /** Looks [key] up in [ts], newest first, while they are pinned; [RETRY] if one was destroyed in the meantime. */
    private fun lookupPinned(
        ts: List<SsTable>,
        key: ByteArray,
    ): ByteArray? {
        if (!pinAll(ts)) return RETRY
        try {
            var found: Entry? = null
            var i = 0
            while (found == null && i < ts.size) {
                found = ts[i].lookup(key)
                i++
            }
            return found?.value
        } finally {
            unpinAll(ts)
        }
    }

    private suspend fun getCommitted(key: ByteArray): ByteArray? {
        // Already running on the database's dispatcher: withContext would only rebuild the same context (about a tenth of a cached read).
        val ctx = currentCoroutineContext()
        if (ctx[ContinuationInterceptor] === opts.dispatcher) {
            ctx.ensureActive() // what withContext checks on entry
            return getCommittedBlocking(key)
        }
        return withContext(opts.dispatcher) { getCommittedBlocking(key) }
    }

    /**
     * Reads many keys with ONE switch to the database dispatcher (a plain loop of [get] pays one per key, which
     * dominates the cost of small reads). Order is preserved; keys that do not exist come back as null. Inside
     * [transaction] this also sees the transaction's own uncommitted writes.
     */
    public suspend fun getMany(keys: List<ByteArray>): List<ByteArray?> {
        if (keys.isEmpty()) return emptyList()
        val tx = currentTx()
        return withContext(opts.dispatcher) {
            keys.map { key ->
                if (tx != null) {
                    val k = ByteKey(key)
                    if (tx.staged.containsKey(k)) return@map tx.staged[k]
                }
                getCommittedBlocking(key)
            }
        }
    }

    private fun scanCommitted(
        start: ByteArray?,
        endExclusive: ByteArray?,
        descending: Boolean = false,
    ): Flow<KeyValue> =
        flow {
            val view = acquire(true, start, endExclusive)
            try {
                emitAll(scanView(view, start, endExclusive, descending))
            } finally {
                release(view)
            }
        }.flowOn(opts.dispatcher)

    /**
     * Inside [transaction] this also sees the transaction's own uncommitted writes. A descending scan reads the
     * committed rows up, merges the staged ones (both materialize at once, as any transactional scan does), and
     * walks the merged list down.
     */
    override fun scan(
        start: ByteArray?,
        endExclusive: ByteArray?,
        descending: Boolean,
    ): Flow<KeyValue> =
        flow {
            val tx = currentCoroutineContext()[Transaction.Key]?.takeIf { it.db === this@TreasureMapDb }
            if (tx == null || tx.staged.isEmpty()) {
                emitAll(scanCommitted(start, endExclusive, descending))
            } else {
                val merged = mergeOverlay(scanCommitted(start, endExclusive).toList(), tx, start, endExclusive)
                emitAll((if (descending) merged.asReversed() else merged).asFlow())
            }
        }

    /** Runs [block] against a consistent point-in-time view. Writes after this call are invisible to it. */
    public suspend fun <R> withSnapshot(block: suspend (Snapshot) -> R): R {
        val view = withContext(opts.dispatcher) { acquire(true, null, null) }
        try {
            return block(Snapshot(view, opts.dispatcher))
        } finally {
            release(view)
        }
    }

    // ---- observing ---------------------------------------------------------------------------
    internal fun registerObserver(
        ranges: List<KeyRange>,
        feed: Channel<Change>? = null,
    ): Observer {
        requireWritable("observe or changes") // the change feed needs the commit path a follower does not own
        val o = Observer(ranges, feed)
        stateLock.write {
            checkOpenLocked()
            observers = observers + o
        }
        return o
    }

    internal fun unregisterObserver(o: Observer) {
        stateLock.write { observers = observers - o }
        o.signal.close()
        o.feed?.close()
    }

    internal fun observerCount(): Int = stateLock.read(0) { observers.size }

    private fun notifyObservers(
        batch: WriteBatch,
        seq: Long,
    ) {
        val current = stateLock.read(0) { observers }
        for (o in current) {
            if (!o.matches(batch)) continue
            val feed = o.feed
            if (feed == null) {
                o.signal.trySend(Unit)
            } else {
                deliverToFeed(o, feed, batch, seq)
            }
        }
    }

    /** Delivers one commit's in-range ops to a feed subscriber, failing the feed when its buffer overflows. */
    private fun deliverToFeed(
        o: Observer,
        feed: Channel<Change>,
        batch: WriteBatch,
        seq: Long,
    ) {
        for (op in batch.ops) {
            if (!o.matches(op.key)) continue
            val result = feed.trySend(Change(op.key, op.value, seq))
            if (result.isFailure) {
                // the subscriber fell behind: fail the feed loudly rather than lose a change
                feed.close(FeedFellBehindException("a changes subscriber fell behind its buffer"))
            }
        }
    }

    /**
     * Emits once immediately, then again after every commit that touches the key range `[start, endExclusive)`.
     * Several quick commits may be reported as one emission. The flow ends when the database is closed.
     */
    public fun watch(
        start: ByteArray? = null,
        endExclusive: ByteArray? = null,
    ): Flow<Unit> = observeRanges(listOf(KeyRange(start, endExclusive))) { }

    /** Like [scan], but emits the full result again whenever something in the range changes. */
    public fun observe(
        start: ByteArray? = null,
        endExclusive: ByteArray? = null,
    ): Flow<List<KeyValue>> = observeRanges(listOf(KeyRange(start, endExclusive))) { scan(start, endExclusive).toList() }

    /** Emits the current value of [key] (null if absent), then again whenever it changes. */
    public fun observeKey(key: ByteArray): Flow<ByteArray?> =
        observeRanges(listOf(KeyRange(key, key + byteArrayOf(0)))) { get(key) }.distinctUntilChanged { a, b -> a.contentEquals(b) }

    /**
     * The committed changes to the key range `[start, endExclusive)` — puts and deletes ([Change.value] is
     * null for a delete), in commit order, one emission per change. This is a feed, not a state stream:
     * nothing is emitted for the current state, only for commits applied after collection starts. A full sync
     * registers the collector first, reads the range once, and then applies the changes it receives.
     *
     * Each subscriber holds a bounded buffer of [capacity] changes. A consumer that falls further behind makes
     * the feed FAIL with [FeedFellBehindException] rather than lose a change: re-read the range and start a new
     * feed. The flow ends when the database is closed.
     */
    public fun changes(
        start: ByteArray? = null,
        endExclusive: ByteArray? = null,
        capacity: Int = 1024,
    ): Flow<Change> =
        flow {
            require(capacity > 0) { "the changes buffer must hold at least one change" }
            val o = registerObserver(listOf(KeyRange(start, endExclusive)), Channel<Change>(capacity))
            try {
                for (change in o.feed!!) emit(change)
            } finally {
                unregisterObserver(o)
            }
        }

    internal fun <R> observeRanges(
        ranges: List<KeyRange>,
        read: suspend () -> R,
    ): Flow<R> =
        flow {
            val o = registerObserver(ranges) // register BEFORE the first read, so no change can slip in between
            try {
                when (val first = observeRead(read)) {
                    is ObserveRead.Ended -> return@flow
                    is ObserveRead.Value -> emit(first.value)
                }
                for (ignored in o.signal) {
                    when (val next = observeRead(read)) {
                        is ObserveRead.Ended -> return@flow
                        is ObserveRead.Value -> emit(next.value)
                    }
                }
            } finally {
                unregisterObserver(o)
            }
        }

    /**
     * Runs one of [observeRanges]'s reads. When the database closed while the read was in flight (a commit's
     * signal racing [close]), the flow ends instead of failing: the subscriber asked to be told about changes,
     * and a closing database is exactly its end. A null value is a real observation (the key is absent), so
     * "closed" is carried out of band, not as a null.
     */
    private sealed interface ObserveRead<out R> {
        data class Value<R>(
            val value: R,
        ) : ObserveRead<R>

        object Ended : ObserveRead<Nothing>
    }

    private suspend fun <R> observeRead(read: suspend () -> R): ObserveRead<R> =
        try {
            ObserveRead.Value(read())
        } catch (e: CancellationException) {
            throw e
        } catch (e: IllegalStateException) {
            if (isClosed()) ObserveRead.Ended else throw e
        }

    // ---- writes -----------------------------------------------------------------------------

    /** Stores [value] under [key], replacing any previous value. Inside [transaction] the write is staged and applied at commit. */
    public suspend fun put(
        key: ByteArray,
        value: ByteArray,
    ) {
        write(WriteBatch().put(key, value))
    }

    /** Removes [key] (a no-op if it does not exist). Inside [transaction] the delete is staged and applied at commit. */
    public suspend fun delete(key: ByteArray) {
        write(WriteBatch().delete(key))
    }

    /**
     * Applies [batch] atomically: after a crash all of it is there, or none of it. Inside [transaction] the batch is only staged
     * and applied when the transaction commits. The call returns once the batch is in the write-ahead log: in the operating
     * system's hands with [Durability.ProcessCrash], on disk with [Durability.PowerLoss] (where concurrent writers share
     * fsyncs, see [Durability.PowerLoss]). Readers can see the batch slightly before the call returns.
     */
    public suspend fun write(batch: WriteBatch) {
        requireWritable("write")
        if (batch.size == 0) return
        checkReservedKeys(batch)
        writeInternal(batch)
    }

    /**
     * The database's own writes (the catalog), which live in the reserved key range and skip [checkReservedKeys].
     */
    internal suspend fun writeInternal(batch: WriteBatch) {
        val tx = currentTx()
        if (tx != null) {
            tx.stage(batch)
            return
        }
        withContext(opts.dispatcher) {
            val seq = writeMutex.withLock { applyLocked(batch) }
            if (seq >= 0) awaitDurable(seq) // after releasing the writer lock, so that other writers can append while we wait
        }
    }

    /**
     * Raw keys that begin with the byte 0xFF are TreasureMap's catalog keyspace (Catalog.kt); a write there
     * would corrupt the collections on the next open. Checked here — the one path every external write goes
     * through, transactions included.
     */
    private fun checkReservedKeys(batch: WriteBatch) {
        for (op in batch.ops) {
            if (op.key.isNotEmpty() && op.key[0] == 0xFF.toByte()) {
                throw TreasureMapException(
                    "a raw key starting with the byte 0xFF is reserved for TreasureMap's catalog " +
                        "(keys must not begin with 0xFF)",
                )
            }
        }
    }

    /**
     * Appends the batch to the log and applies it to the memtable. Returns its commit number when it must still be made
     * durable by [awaitDurable] (Durability.PowerLoss), otherwise -1. Caller holds [writeMutex].
     */
    private suspend fun applyLocked(batch: WriteBatch): Long {
        awaitCapacity()
        wal.appendFramed(batch.encodeFramed())
        val seq = appendedSeq.value + 1
        appendedSeq.value = seq
        stateLock.write { for (op in batch.ops) active.put(op.key, op.value) }
        notifyObservers(batch, seq) // after the data is visible, so an observer that wakes up reads the new state
        if (active.bytes >= opts.memTableBytes) rotate()
        return if (opts.durability == Durability.PowerLoss) seq else -1L
    }

    /**
     * Suspends until commit [seq] is on disk. Whoever gets [syncMutex] first does one fsync for every commit appended so far;
     * the writers queued behind it then find their commit already durable and return without touching the disk. Writes become
     * visible to readers as soon as they are applied, slightly before they are durable; the call returns only after.
     */
    private suspend fun awaitDurable(seq: Long) {
        if (durableSeq.value >= seq) return
        syncMutex.withLock {
            if (durableSeq.value >= seq) return // an earlier leader's fsync already covered this commit
            val target = appendedSeq.value // everything appended up to now is written (appending completes before the count moves)
            wal.sync()
            walSyncs.update { it + 1 }
            durableSeq.update { maxOf(it, target) }
        }
    }

    /**
     * Runs [block] as an atomic, serialized read-write transaction. Reads see the transaction's own
     * writes; nothing is applied if [block] throws. Writers are serialized for the duration of the block,
     * so keep it short, and do not call [flush], [compactAll] or [close] inside it. Nested calls join the
     * outer transaction. All db/collection operations in the block (and its child coroutines) join it. With
     * [Durability.PowerLoss] the call returns only after the commit is on disk (the writer lock is released first, so other
     * writers can proceed while it waits).
     */
    public suspend fun <R> transaction(block: suspend Transaction.() -> R): R {
        requireWritable("transaction")
        val outer = currentTx()
        if (outer != null) return outer.block()
        return withContext(opts.dispatcher) {
            var seq = -1L
            val value =
                writeMutex.withLock {
                    stateLock.read(0) { checkOpenLocked() }
                    val tx = Transaction(this@TreasureMapDb)
                    val result = withContext(tx) { tx.block() }
                    if (tx.staged.isNotEmpty()) seq = applyLocked(tx.toBatch())
                    for (callback in tx.onCommit) callback()
                    result
                }
            if (seq >= 0) awaitDurable(seq)
            value
        }
    }

    /** Applies backpressure: suspends while flushing or compaction is behind. */
    private suspend fun awaitCapacity() {
        var stalledSince: TimeMark? = null
        while (true) {
            stateLock.read(0) { checkOpenLocked() }
            if (immCount.value < opts.maxImmutableMemTables && tableCount.value < opts.writeStallAt) {
                stalledSince?.let { mark -> stallNanos.update { it + mark.elapsedNow().inWholeNanoseconds } }
                return
            }
            if (stalledSince == null) {
                stalledSince = TimeSource.Monotonic.markNow()
                stalls.update { it + 1 }
                if (tableCount.value >= opts.writeStallAt) tableStalls.update { it + 1 }
            }
            immCount.first { it < opts.maxImmutableMemTables }
            tableCount.first { it < opts.writeStallAt }
        }
    }

    /** Freezes the active memtable and starts a new WAL. Caller holds [writeMutex]. */
    private suspend fun rotate() {
        val newWalId = stateLock.write { nextId++ }
        val newWal = Wal(fs, walPath(newWalId))
        syncMutex.withLock {
            // no group-commit leader may be fsyncing the log we are about to close
            val old = wal
            if (opts.durability == Durability.PowerLoss) {
                old.sync()
                durableSeq.update { maxOf(it, appendedSeq.value) } // everything appended so far lives in this log
            }
            wal = newWal
            old.close()
        }
        stateLock.write {
            imm = listOf(active) + imm
            active = MemTable(newWalId)
            immCount.value = imm.size
        }
        flushSignal.trySend(Unit)
    }

    /** fsyncs the write-ahead log; use with [Durability.ProcessCrash] to make explicit commit points durable. */
    public suspend fun sync() {
        requireWritable("sync")
        withContext(opts.dispatcher) {
            writeMutex.withLock {
                syncMutex.withLock {
                    wal.sync()
                    durableSeq.update { maxOf(it, appendedSeq.value) }
                }
            }
        }
    }

    /** Freezes the active memtable and waits until everything is flushed to SSTables. */
    public suspend fun flush() {
        requireWritable("flush")
        withContext(opts.dispatcher) {
            writeMutex.withLock {
                stateLock.read(0) { checkOpenLocked() }
                if (active.size > 0) rotate()
            }
        }
        immCount.first { it == 0 }
        stateLock.read(0) { checkOpenLocked() }
    }

    /**
     * Flushes, then merges every table into one (drops all tombstones and shadowed versions). It waits for compactions that are
     * already running, then runs alone, and can take a while on a large database (about 1.4 million entries per second in the
     * benchmarks). Writes may continue meanwhile but can stall if flushing falls behind. Rarely needed: background compaction
     * keeps the table count down; useful before a backup or to measure the minimum file size.
     */
    public suspend fun compactAll() {
        requireWritable("compactAll")
        flush()
        withContext(opts.dispatcher) {
            exclusiveCompactions.update { it + 1 } // background workers start nothing new while we wait
            try {
                while (true) {
                    activeCompactions.first { it == 0 } // let the merges that are already running finish
                    if (compactOnce(true) == Compaction.NOTHING) break // until a single table is left
                }
            } finally {
                exclusiveCompactions.update { it - 1 }
                compactTrigger.update { it + 1 }
            }
        }
    }

    // ---- backup and integrity ------------------------------------------------------------

    /**
     * Writes a consistent backup of the whole database — every key and value, index entries and the catalog
     * included — as ONE portable file (a single-file container, see [Storage.file]). The backup is itself a
     * database: open it with [TreasureMapDb.open] or [treasureMap]. The copy drops tombstones and dead space,
     * so backing up also shrinks; the file is written for the [targetFs] you hand it (an in-memory file system
     * for a browser, the real disk elsewhere).
     *
     * Fails with [IOException] when the target file already exists. Runs on the database's dispatcher; writers
     * keep working during the backup (the snapshot never blocks them).
     */
    public suspend fun backupTo(
        targetFs: FileSystem,
        targetFile: Path,
    ) {
        if (targetFs.exists(targetFile)) throw IOException("backup target already exists: $targetFile")
        withContext(opts.dispatcher) {
            stateLock.read(0) { checkOpenLocked() }
            val backup = treasureMap(Storage.file(targetFs, targetFile))
            try {
                withSnapshot { snap ->
                    var batch = WriteBatch()
                    snap.scan(null, null).collect { kv ->
                        batch.put(kv.key, kv.value)
                        if (batch.size >= BACKUP_BATCH) {
                            backup.writeInternal(batch) // the catalog's 0xFF keys ride along: they ARE part of the backup
                            batch = WriteBatch()
                        }
                    }
                    backup.writeInternal(batch)
                    backup.flush() // the backup closes as a self-contained file, nothing left in its log
                }
            } catch (t: Throwable) {
                // a HALF-WRITTEN backup is worse than none: the next attempt would trip over
                // "target already exists" and point the user at a ghost
                backup.close()
                targetFs.delete(targetFile, mustExist = false)
                throw t
            }
            backup.close()
        }
    }

    /**
     * Incremental, file-level backup into a DIRECTORY-mode database directory: the first call on an absent or
     * empty [targetDir] copies every table; later calls flush, copy only the immutable table files the
     * manifest names that the target does not have yet, remove the target's tables that compaction has since
     * merged away, and atomically replace the target's manifest. The target IS an openable database directory
     * (`treasureMap(Storage.directory(targetFs, targetDir))`), holding the state as of this call's flush;
     * writes that land after it belong to the next incremental. Writers keep working during the copy;
     * background compaction pauses its manifest bookkeeping while it runs. Always point this at the same
     * target for the same database — it is not a way to merge two databases.
     */
    public suspend fun backupIncrementalTo(
        targetFs: FileSystem,
        targetDir: Path,
    ) {
        requireWritable("backupIncrementalTo")
        withContext(opts.dispatcher) {
            stateLock.read(0) { checkOpenLocked() }
            flush() // the cut: everything durable is in table files; the fresh wal is deliberately not copied
            manifestMutex.withLock {
                targetFs.createDirectories(targetDir)
                val state = copyTablesUntilStable(targetFs, targetDir)
                Manifest.writeSnapshot(targetFs, targetDir, state)
                collectGarbage(targetFs, targetDir, state)
            }
        }
    }

    /** Copies the manifest's tables that the target lacks, re-reading the manifest when compaction merges one mid-copy. */
    private suspend fun copyTablesUntilStable(
        targetFs: FileSystem,
        targetDir: Path,
    ): ManifestState {
        var attempts = 0
        while (true) {
            val state = manifest.snapshot()
            val missing = state.files.keys.filter { id -> !targetFs.exists(targetDir / "${pad(id)}.sst") }
            if (missing.all { id -> copyTable(targetFs, id, targetDir) }) return state
            attempts++
            check(attempts < BACKUP_RETRIES) { "the tables kept moving under the incremental backup" }
        }
    }

    /**
     * Copies one immutable table file to the target through a temporary file, so a crash or an interrupted
     * run leaves no half-written table where a later backup would trust the name. Returns false when the
     * source vanished mid-copy (compaction merged it away): the caller re-reads the manifest and tries again.
     */
    private fun copyTable(
        targetFs: FileSystem,
        id: Long,
        targetDir: Path,
    ): Boolean =
        try {
            val tmp = targetDir / "${pad(id)}.sst.tmp"
            val source = fs.source(tablePath(id))
            try {
                targetFs.write(tmp) { writeAll(source) }
            } finally {
                source.close()
            }
            syncFile(targetFs, tmp)
            targetFs.delete(targetDir / "${pad(id)}.sst", mustExist = false)
            targetFs.atomicMove(tmp, targetDir / "${pad(id)}.sst")
            true
        } catch (e: IOException) {
            false
        }

    /** Removes the target's tables that the manifest no longer names, and leftover temporary copies. */
    private fun collectGarbage(
        targetFs: FileSystem,
        targetDir: Path,
        state: ManifestState,
    ) {
        for (f in targetFs.list(targetDir)) {
            val id = f.name.removeSuffix(".sst").toLongOrNull()
            val staleTable = f.name.endsWith(".sst") && id !in state.files.keys
            if (staleTable || f.name.endsWith(".sst.tmp")) targetFs.delete(f, mustExist = false)
        }
    }

    /**
     * Reads the whole database back and reports what is broken: every table has every block re-read and
     * checksum-verified (and every entry decoded, with the footer's entry count cross-checked), and every
     * file the manifest records must exist. A clean database comes back with [TreasureMapIntegrity.ok];
     * a damaged one with the problems listed — it never throws for damaged data, only when the database
     * cannot be read at all. Useful after a backup, or before trusting a disk.
     */
    public suspend fun verify(): TreasureMapIntegrity =
        withContext(opts.dispatcher) {
            val problems = mutableListOf<String>()
            val view = acquire(false, null, null)
            try {
                var entries = 0L
                for (t in view.tables) entries += t.deepVerify(problems)

                val recorded = manifestState?.takeIf { opts.openMode == OpenMode.ReadOnly } ?: manifest.snapshot()
                for (id in recorded.files.keys) {
                    if (!fs.exists(tablePath(id))) problems += "the manifest records table $id, which is not on disk"
                }
                TreasureMapIntegrity(
                    ok = problems.isEmpty(),
                    tables = view.tables.size,
                    entries = entries,
                    problems = problems,
                )
            } finally {
                release(view)
            }
        }

    /**
     * Returns a cheap snapshot of the database's state: table counts, memory use, on-disk size, block-cache hits, how long writers
     * had to wait (stalls), compaction and flush volume (write amplification), and commits versus fsyncs. See [TreasureMapStats].
     */
    public fun stats(): TreasureMapStats =
        stateLock.read(0) {
            TreasureMapStats(
                tables = tables.size,
                immutableMemTables = imm.size,
                memTableBytes = active.bytes + imm.sumOf { it.bytes },
                tableBytes = tables.sumOf { it.fileSize },
                blockCacheHits = cache?.hits() ?: 0L,
                blockCacheMisses = cache?.misses() ?: 0L,
                writeStalls = stalls.value,
                writeStallMillis = stallNanos.value / 1_000_000,
                tableStalls = tableStalls.value,
                compactions = compactionsDone.value,
                bytesCompacted = compactedBytes.value,
                bytesFlushed = flushedBytes.value,
                commits = appendedSeq.value,
                walSyncs = walSyncs.value,
            )
        }

    // ---- flush ------------------------------------------------------------------------------
    private class FlushBuild(
        val memTable: MemTable,
        val id: Long,
        val rank: Long,
    ) {
        var table: SsTable? = null // set when built; cleared once ownership passes to the table list
    }

    /**
     * Flushes every frozen memtable, oldest first. Up to [TreasureMapOptions.flushParallelism] tables are written at the same
     * time (a single flusher was the limit on sustained writes: all of its time goes into encoding, compressing and
     * checksumming blocks), but they are published strictly oldest first, so the table order, the manifest's WAL
     * bookkeeping and crash recovery work exactly as with one flusher at a time.
     */
    private suspend fun drainFlushes() {
        while (true) {
            val batch = stateLock.read(0) { imm.takeLast(opts.flushParallelism.coerceAtLeast(1)).reversed() } // imm is newest first
            if (batch.isEmpty()) return
            // Ids and ranks are handed out oldest first, so the tables' order matches the memtables' order.
            // Under the leveled strategy the rank carries the table's level packed in: flushed tables are level 0.
            val builds =
                stateLock.write {
                    batch.map {
                        val r = nextRank++
                        FlushBuild(
                            it,
                            nextId++,
                            if (opts.compactionStrategy == CompactionStrategy.Leveled) packedRank(0, r) else r,
                        )
                    }
                }
            try {
                coroutineScope {
                    val jobs =
                        builds.map { b ->
                            async {
                                b.table =
                                    writeTable(b.id, b.rank, b.memTable.size.toLong()) { w ->
                                        val it = b.memTable.iterator(null)
                                        while (it.valid) {
                                            w.add(it.key, it.value)
                                            it.next()
                                        }
                                    }
                            }
                        }
                    for (i in builds.indices) {
                        jobs[i].await()
                        publishFlush(builds[i])
                        // Wake the compactors after EVERY flush, not when the queue finally empties: under sustained writes the
                        // queue is refilled as fast as it drains and may never be empty, which starved compaction until writers stalled.
                        compactTrigger.update { it + 1 }
                    }
                }
            } catch (t: Throwable) {
                // The scope has finished all its children by now. Close what was built but never published.
                withContext(NonCancellable) { for (b in builds) b.table?.close() }
                throw t
            }
        }
    }

    private suspend fun publishFlush(b: FlushBuild) {
        val m = b.memTable
        val table = b.table
        manifestMutex.withLock {
            // The oldest WAL we still need is the one of the next-oldest frozen table (or the active one).
            val (newLog, ids) =
                stateLock.read(0) {
                    val newer = imm.getOrNull(imm.indexOf(m) - 1)
                    Pair(newer?.walId ?: active.walId, Pair(nextId, nextRank))
                }
            manifest.append(
                VersionEdit(
                    added = listOfNotNull(table?.let { FileMeta(it.id, it.rank) }),
                    removed = emptyList(),
                    nextId = ids.first,
                    nextRank = ids.second,
                    logNumber = newLog,
                ),
            )
            stateLock.write {
                if (table != null) {
                    tables = listOf(table) + tables
                    tableCount.value = tables.size
                    flushedBytes.update { it + table.fileSize }
                    flushSizeEstimate = if (flushSizeEstimate == 0L) table.fileSize else (flushSizeEstimate * 3 + table.fileSize) / 4
                }
                imm = imm.filter { it !== m }
                immCount.value = imm.size
            }
        }
        b.table = null // the table now belongs to [tables]
        try {
            fs.delete(walPath(m.walId), mustExist = false)
        } catch (e: IOException) {
            // a follower's open may still be replaying this WAL: the data is already in the table, so a lingering
            // log file is only a leftover — the next writer open deletes it again (this loop is where leftovers go)
        }
    }

    // ---- compaction -------------------------------------------------------------------------
    private class Plan(
        val inputs: List<SsTable>,
        val dropTombstones: Boolean,
        val large: Boolean = false,
        /**
         * Leveled compaction: the output's packed rank (its level is packed in), handed out at pick time under the
         * state lock. Negative for the size-tiered plans, whose output reuses its newest input's rank instead.
         */
        val outRank: Long = -1L,
        /** Leveled compaction: the level the output lands in; claimed for the merge's duration. Negative for tiered. */
        val outLevel: Int = -1,
    )

    /**
     * Merges of tables at this tier or above are "large": minutes of work on a big database. At most one runs at a time, so
     * that with two or more compactors there is always one left for the small, frequent merges of fresh tables. Without this
     * rule both compactors could be busy with big merges while flushes pile up tables until writers stall on the table count
     * (seen in a 10M-record run: the compaction count stood still for a whole second while the table count went from 19 to 39).
     */
    private val largeTier = 2

    /**
     * Leveled compaction packs each table's level and a monotonic recency counter into the manifest's rank
     * (`(MAX_LEVEL - level) * unit + recency`), so the read path keeps sorting by rank alone: the highest band is
     * level 0 (the freshly flushed tables), each lower level sorts below it. The level therefore survives restarts
     * with no manifest-format change, and a database written by the tiered strategy (ranks below [leveledUnit])
     * reads as the oldest band and organizes itself into levels as leveled compaction runs.
     */
    private val leveledUnit = 1L shl RECENCY_BITS

    private fun packedRank(
        level: Int,
        recency: Long,
    ): Long = (MAX_LEVEL - level).toLong() * leveledUnit + recency

    private fun levelOf(t: SsTable): Int = (MAX_LEVEL - t.rank / leveledUnit).toInt()

    /** Runs the compaction planner to quiescence: every merge the current state makes eligible, then none. */
    internal suspend fun drainCompactions() {
        while (compactOnce(false) == Compaction.DONE) {
            // until nothing is left to do
        }
    }

    /**
     * Settles compaction completely: drains, waits out any background worker still in flight, and repeats until
     * the live table set stops changing (diagnostics and tests).
     */
    internal suspend fun settleCompactions() {
        var seen = -1
        while (true) {
            drainCompactions()
            activeCompactions.first { it == 0 }
            val tablesNow = stateLock.read(0) { tables.hashCode() }
            if (tablesNow == seen) return
            seen = tablesNow
        }
    }

    /** Diagnostic access for tests: each live table as (level, smallest key, largest key). */
    internal fun tableSpans(): List<Triple<Int, ByteArray, ByteArray>> =
        stateLock.read(0) {
            tables.map { Triple(levelOf(it), it.minKey, it.maxKey) }
        }

    /** A level's size target: ten flushed tables' worth, then ten times that per level down. */
    private fun levelTarget(level: Int): Long {
        val base = if (flushSizeEstimate > 0) flushSizeEstimate else maxOf(1L, opts.memTableBytes / 3)
        var target = base * LEVEL_GROWTH
        repeat(level - 1) { target *= LEVEL_GROWTH }
        return target
    }

    private enum class Compaction { DONE, NOTHING, BUSY }

    /**
     * Size tier of a table: tier 0 is anything below about three freshly flushed tables, and every further factor of
     * three is one more tier, so four tables of one tier merge into one table of the next. The scale is the size a
     * flush really produces (tables are compressed, so that is well below [TreasureMapOptions.memTableBytes]); measuring
     * against the raw memtable size put every table below ~32 MiB into tier 0 and kept rewriting big tables together
     * with tiny new ones. Caller holds the state lock.
     */
    private fun tier(size: Long): Int {
        val base = if (flushSizeEstimate > 0) flushSizeEstimate else maxOf(1L, opts.memTableBytes / 3)
        var s = maxOf(1L, size / base)
        var n = 0
        while (s >= 3) {
            s /= 3
            n++
        }
        return n
    }

    /**
     * Size-tiered: merge a run of adjacent (hence age-contiguous) tables of similar size that no other running
     * compaction has claimed. Caller holds the state lock exclusively.
     */
    private fun pickTieredLocked(all: Boolean): Plan? {
        val t = tables
        return when {
            t.size < 2 -> null
            all -> Plan(t, true)
            else -> pickByTier(t) ?: pickWhenTooMany(t)
        }
    }

    /** The first run of at least [TreasureMapOptions.compactionMinMerge] adjacent unclaimed tables of one size tier. */
    private fun pickByTier(t: List<SsTable>): Plan? {
        val min = opts.compactionMinMerge
        var plan: Plan? = null
        var i = 0
        while (plan == null && i < t.size) {
            if (t[i].id in busy) {
                i++
            } else {
                val ti = tier(t[i].fileSize)
                var j = i + 1
                while (j < t.size && t[j].id !in busy && tier(t[j].fileSize) == ti) j++
                val large = ti >= largeTier
                if (j - i >= min && !(large && largeRunning > 0)) {
                    val end = minOf(j, i + opts.compactionMaxMerge)
                    plan = Plan(t.subList(i, end).toList(), end == t.size, large)
                }
                i = j
            }
        }
        return plan
    }

    /** With too many tables and no full tier: the cheapest run of [TreasureMapOptions.compactionMinMerge] unclaimed tables. */
    private fun pickWhenTooMany(t: List<SsTable>): Plan? {
        val min = opts.compactionMinMerge
        if (t.size <= opts.forceCompactionAt || t.size < min) return null
        var bestStart = -1
        var bestSize = Long.MAX_VALUE
        for (s in 0..t.size - min) {
            val sum = runSize(t, s, min)
            if (sum >= 0 && sum < bestSize) {
                bestSize = sum
                bestStart = s
            }
        }
        return if (bestStart >= 0) Plan(t.subList(bestStart, bestStart + min).toList(), bestStart + min == t.size) else null
    }

    /** Total file size of the [count] tables from [start], or -1 if a running compaction has claimed one of them. */
    private fun runSize(
        t: List<SsTable>,
        start: Int,
        count: Int,
    ): Long {
        var sum = 0L
        for (k in start until start + count) {
            if (t[k].id in busy) return -1L
            sum += t[k].fileSize
        }
        return sum
    }

    /**
     * Runs one compaction. Any number may run at once as long as their inputs are disjoint: each claims its tables in
     * [busy], and its output replaces them at the position of the newest input, which stays contiguous because no
     * other compaction can touch a claimed table. Tombstones are dropped only when the inputs include the oldest
     * table, so a compaction that is running over older data never loses a tombstone from one over newer data.
     * `BUSY` (only for `all`) means other compactions were still running and the caller should wait and retry.
     */
    private suspend fun compactOnce(all: Boolean): Compaction {
        val (plan, sawBusy) =
            stateLock.write {
                val blocked = blockedByBusy(all)
                Pair(if (blocked) null else pickLocked(all), blocked)
            }
        if (plan == null) return if (sawBusy) Compaction.BUSY else Compaction.NOTHING

        try {
            mergeAndPublish(plan)
        } finally {
            stateLock.write {
                for (t in plan.inputs) busy.remove(t.id)
                if (plan.outLevel >= 0) levelBusy.remove(plan.outLevel)
                if (plan.large) largeRunning--
            }
            activeCompactions.update { it - 1 }
            compactTrigger.update { it + 1 } // a finished merge can make a new run eligible
        }
        return Compaction.DONE
    }

    /** True if an `all` compaction has to wait for the compactions still running. Caller holds the state lock. */
    private fun blockedByBusy(all: Boolean): Boolean = all && busy.isNotEmpty() && !closed && failure == null

    /** Picks and claims the inputs of the next compaction, or null if there is nothing to do now. Caller holds the state lock. */
    private fun pickLocked(all: Boolean): Plan? =
        when {
            closed || failure != null -> {
                null
            }

            !all && exclusiveCompactions.value > 0 -> {
                null
            }

            else -> {
                val pick = if (opts.compactionStrategy == CompactionStrategy.Leveled) pickLeveledLocked(all) else pickTieredLocked(all)
                pick?.also { claimed ->
                    for (t in claimed.inputs) busy.add(t.id)
                    if (claimed.large) largeRunning++
                    activeCompactions.update { it + 1 }
                }
            }
        }

    /**
     * The leveled pick: level 0 (the freshly flushed tables, which overlap freely) is pushed down AS A WHOLE once
     * it holds [TreasureMapOptions.compactionMinMerge] tables — pushing only the newest of them would leave older
     * level-0 entries ABOVE the pushed tombstones, and a deleted key would read its pre-delete value again; then
     * the lowest level past its size target pushes its oldest table into the next level's overlaps; with too many
     * tables level 0 goes down regardless. Caller holds the state lock exclusively.
     */
    private fun pickLeveledLocked(all: Boolean): Plan? {
        val t = tables
        val plan =
            when {
                // one table is already the answer, even for `all`: merging it into itself would never end
                t.size < 2 -> {
                    null
                }

                all -> {
                    Plan(t, true)
                }

                else -> {
                    val l0 = t.filter { levelOf(it) == 0 && it.id !in busy }
                    val l0Full = l0.isNotEmpty() && (l0.size >= opts.compactionMinMerge || t.size > opts.forceCompactionAt)
                    (if (l0Full) pushDown(l0, 1) else null) ?: levelScorePush(t)
                }
            }
        return plan
    }

    /** The lowest level past its size target pushes its oldest table into the next level's overlaps. */
    private fun levelScorePush(t: List<SsTable>): Plan? {
        for (lv in 1 until MAX_LEVEL) {
            val inLevel = t.filter { levelOf(it) == lv && it.id !in busy }
            if (inLevel.isNotEmpty() && inLevel.sumOf { it.fileSize } > levelTarget(lv)) {
                return pushDown(listOf(inLevel.last()), lv + 1)
            }
        }
        return null
    }

    /**
     * A leveled merge: [picks] (the source level's tables) plus every unclaimed table of [toLevel] overlapping
     * their key span merge into ONE table at [toLevel]. Tombstones survive every merge that is not the last
     * level's (older data may still hide a live version below), and merges into level 2 or below count as large.
     * The target level is CLAIMED for the merge's duration: two pushes into the same level would produce
     * same-level overlapping outputs whose rank order is not the data's age order - a lost update.
     * Caller holds the state lock exclusively.
     */
    private fun pushDown(
        picks: List<SsTable>,
        toLevel: Int,
    ): Plan? {
        val blocked = picks.isEmpty() || toLevel in levelBusy
        val largeBlocked = toLevel >= largeTier && largeRunning > 0
        if (blocked || largeBlocked) return null
        var lo = picks.first().minKey
        var hi = picks.first().maxKey
        for (p in picks) {
            if (compareBytes(p.minKey, lo) < 0) lo = p.minKey
            if (compareBytes(p.maxKey, hi) > 0) hi = p.maxKey
        }
        val candidates = tables.filter { levelOf(it) == toLevel && it.id !in busy }
        val overlaps =
            candidates.filter { compareBytes(it.minKey, hi) <= 0 && compareBytes(it.maxKey, lo) >= 0 }
        val inputs = (picks + overlaps).sortedByDescending { it.rank }
        levelBusy.add(toLevel)
        return Plan(inputs, toLevel == MAX_LEVEL, toLevel >= largeTier, packedRank(toLevel, nextRank++), toLevel)
    }

    /** Merges the inputs of [plan] into one table and swaps it in for them. */
    private suspend fun mergeAndPublish(plan: Plan) {
        val id = stateLock.write { nextId++ }
        val rank = if (plan.outRank >= 0) plan.outRank else plan.inputs.first().rank
        val out = writeMerged(plan, id, rank)
        try {
            publish(plan, out)
        } catch (t: Throwable) {
            out?.close()
            throw t
        }
        compactionsDone.update { it + 1 }
        compactedBytes.update { it + (out?.fileSize ?: 0L) }
    }

    /** Writes `<id>.sst` from the merged inputs of [plan]; null if nothing survived the merge. */
    private fun writeMerged(
        plan: Plan,
        id: Long,
        rank: Long,
    ): SsTable? {
        var n = 0
        return writeTable(id, rank, plan.inputs.sumOf { it.entryCount }) { w ->
            val merged = MergingIterator(plan.inputs.map { it.iterator(null) })
            while (merged.valid) {
                if (++n % CANCEL_CHECK_INTERVAL == 0 && isClosed()) throw CancellationException("closing")
                val v = merged.value
                if (v != null || !plan.dropTombstones) w.add(merged.key, v)
                merged.next()
            }
        }
    }

    /** Records the merge in the manifest and replaces the inputs by [out] in the table list. */
    private suspend fun publish(
        plan: Plan,
        out: SsTable?,
    ) {
        manifestMutex.withLock {
            val (nid, nrank) = stateLock.read(0) { Pair(nextId, nextRank) }
            manifest.append(
                VersionEdit(
                    added = listOfNotNull(out?.let { FileMeta(it.id, it.rank) }),
                    removed = plan.inputs.map { it.id },
                    nextId = nid,
                    nextRank = nrank,
                    logNumber = -1,
                ),
            )
            stateLock.write {
                tables =
                    if (plan.outRank < 0) {
                        val cur = tables
                        val start = cur.indexOf(plan.inputs.first())
                        check(start >= 0) { "compaction input vanished" }
                        check(cur.subList(start, start + plan.inputs.size) == plan.inputs) { "compaction inputs are no longer contiguous" }
                        cur.subList(0, start) + listOfNotNull(out) + cur.subList(start + plan.inputs.size, cur.size)
                    } else {
                        // leveled: the inputs are scattered across the level; rebuild the list in rank order
                        val ids = plan.inputs.map { it.id }.toSet()
                        val rest = tables.filter { it.id !in ids }
                        val at = rest.indexOfFirst { it.rank < plan.outRank }
                        if (at < 0) rest + listOfNotNull(out) else rest.subList(0, at) + listOfNotNull(out) + rest.subList(at, rest.size)
                    }
                tableCount.value = tables.size
            }
            // The inputs are no longer reachable through [tables]; destroy each once its last reader is done.
            for (t in plan.inputs) if (t.retire()) t.destroy()
        }
    }

    // ---- table building ---------------------------------------------------------------------

    /** Writes `<id>.sst` durably via tmp + rename. Returns null (and no file) if nothing was written. */
    private fun writeTable(
        id: Long,
        rank: Long,
        expectedKeys: Long,
        fill: (SsTableWriter) -> Unit,
    ): SsTable? {
        val tmp = dir / "${pad(id)}.sst.tmp"
        val dst = tablePath(id)
        val w = SsTableWriter(fs, tmp, opts.blockBytes, opts.bloomBitsPerKey, opts.compression == Compression.Lz4, expectedKeys)
        val count =
            try {
                fill(w)
                w.finish()
            } catch (t: Throwable) {
                w.abort()
                throw t
            }
        if (count == 0L) {
            fs.delete(tmp, mustExist = false)
            return null
        }
        syncFile(fs, tmp)
        fs.atomicMove(tmp, dst)
        return SsTable.load(fs, dst, id, rank, cache, opts.readHandlesPerTable)
    }

    // ---- lifecycle --------------------------------------------------------------------------

    /**
     * Stops background work and closes files. Unflushed data stays in the WAL and is recovered on
     * next open. Do not use the db (or snapshots/flows from it) after or during close.
     */
    public suspend fun close() {
        writeMutex.withLock {
            val already =
                stateLock.write {
                    val c = closed
                    closed = true
                    c
                }
            if (already) return
            immCount.value = 0
            tableCount.value = 0
            for (o in stateLock.read(0) { observers }) {
                o.signal.close() // observer flows complete
                o.feed?.close()
            }
            scope.coroutineContext[Job]?.cancelAndJoin()
            withContext(opts.dispatcher) {
                if (opts.openMode == OpenMode.ReadOnly) {
                    // no WAL, no manifest handle, no background work: the follower releases only its read handles
                    stateLock.read(0) { tables }.forEach { it.close() }
                    onClose?.invoke()
                    return@withContext
                }
                syncMutex.withLock {
                    if (opts.durability == Durability.PowerLoss) {
                        wal.sync()
                        // writers still waiting for their fsync find their commit durable
                        durableSeq.update { maxOf(it, appendedSeq.value) }
                    }
                    wal.close()
                }
                manifest.close()
                stateLock.read(0) { tables }.forEach { it.close() }
                onClose?.invoke()
                ignoringErrors { lockPath?.let { lockFs.delete(it) } } // release the owner claim last: a close that
                // dies before this leaves the refusal safe
            }
        }
    }
}
