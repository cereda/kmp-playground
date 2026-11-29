// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap.compare

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.take
import okio.FileSystem
import okio.Path.Companion.toPath
import org.h2.mvstore.DataUtils
import org.h2.mvstore.MVMap
import org.h2.mvstore.MVStore
import org.h2.mvstore.WriteBuffer
import org.h2.mvstore.type.BasicDataType
import org.islandoftex.treasuremap.Durability
import org.islandoftex.treasuremap.Storage
import org.islandoftex.treasuremap.TreasureMapDb
import org.islandoftex.treasuremap.WriteBatch
import org.islandoftex.treasuremap.bench.key
import org.islandoftex.treasuremap.cache
import org.islandoftex.treasuremap.mb
import org.islandoftex.treasuremap.memTable
import org.islandoftex.treasuremap.treasureMap
import org.rocksdb.BlockBasedTableConfig
import org.rocksdb.BloomFilter
import org.rocksdb.CompressionType
import org.rocksdb.FlushOptions
import org.rocksdb.LRUCache
import org.rocksdb.Options
import org.rocksdb.RocksDB
import org.rocksdb.WriteOptions
import org.sqlite.SQLiteConfig
import java.io.File
import java.nio.ByteBuffer
import java.sql.Connection
import java.sql.DriverManager
import java.sql.PreparedStatement
import java.util.concurrent.ConcurrentHashMap

/** Records written per batch / transaction during the bulk load, for every engine. */
const val LOAD_BATCH = 1000

private const val BYTES_PER_MIB = 1024L * 1024L
private const val SETTLE_POLL_MILLIS = 50L
private const val SETTLE_STABLE_POLLS = 10
private const val SETTLE_MAX_POLLS = 1200 // give up after a minute

class EngineConfig(
    val dir: File,
    val cacheMb: Int,
    val memtableMb: Int,
    val powerLoss: Boolean,
    val pool: CoroutineDispatcher,
)

/**
 * What the benchmark needs from a database. Every call may block: the whole run happens on one thread pool, and TreasureMap
 * is configured to use that same pool, so it does not pay for a thread switch that the blocking engines never have.
 */
interface Engine {
    val name: String

    /** The directory that holds this engine's files. */
    val dir: File

    /** How the engine was configured, printed once at the start. */
    val notes: String

    /** False if the benchmark has no way to make a single write durable on this engine (then the `put` scenario is skipped under
     * --power). */
    val canSyncEachPut: Boolean get() = true

    suspend fun open()

    /** Stores key(0 until records), in batches of [LOAD_BATCH]. */
    suspend fun load(
        records: Int,
        valueFor: (Int) -> ByteArray,
    )

    /** Flushes to disk and waits until background work (compaction) has settled. Not timed. */
    suspend fun settle()

    suspend fun get(key: ByteArray): ByteArray?

    /** Reads every key and value in order; returns how many rows it saw. */
    suspend fun scanAll(): Long

    /** Reads up to [limit] rows from [from] on; returns how many rows it saw. */
    suspend fun scanRange(
        from: ByteArray,
        limit: Int,
    ): Int

    suspend fun put(
        key: ByteArray,
        value: ByteArray,
    )

    suspend fun close()
}

/** Where scan checksums end up, so that the JIT cannot decide that reading the bytes was pointless. */
object Sink {
    @Volatile
    var value = 0L
}

/** Reads every byte of a row. All engines do the same work per scanned row, so a scan measures getting the data out, not skipping it. */
fun touch(
    key: ByteArray,
    value: ByteArray,
): Long {
    var h = 0L
    for (b in key) h += b
    for (b in value) h += b
    return h
}

fun directoryBytes(dir: File): Long = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }

// ---- TreasureMap -------------------------------------------------------------------------------

class TreasureMapEngine(
    private val cfg: EngineConfig,
    private val singleFile: Boolean,
) : Engine {
    override val name = if (singleFile) "TreasureMap (one file)" else "TreasureMap"
    override val dir: File get() = cfg.dir
    override val notes =
        "LZ4, ${cfg.cacheMb} MiB block cache, ${cfg.memtableMb} MiB memtable, " +
            (if (cfg.powerLoss) "fsync per commit" else "no fsync per commit") +
            (if (singleFile) ", everything in one file" else "")
    private var db: TreasureMapDb? = null

    private fun storage(): Storage =
        if (singleFile) {
            Storage.file(
                FileSystem.SYSTEM,
                cfg.dir
                    .resolve("db.tmap")
                    .absolutePath
                    .toPath(),
            )
        } else {
            Storage.directory(FileSystem.SYSTEM, cfg.dir.absolutePath.toPath())
        }

    private fun db(): TreasureMapDb = checkNotNull(db) { "not open" }

    override suspend fun open() {
        db =
            treasureMap(storage()) {
                cache = cfg.cacheMb.mb
                memTable = cfg.memtableMb.mb
                dispatcher = cfg.pool
                if (cfg.powerLoss) durability = Durability.PowerLoss
            }
    }

    override suspend fun load(
        records: Int,
        valueFor: (Int) -> ByteArray,
    ) {
        val d = db()
        var i = 0
        while (i < records) {
            val batch = WriteBatch()
            val end = minOf(i + LOAD_BATCH, records)
            while (i < end) {
                batch.put(key(i), valueFor(i))
                i++
            }
            d.write(batch)
        }
    }

    override suspend fun settle() {
        val d = db()
        d.flush()
        var last = -1
        var stable = 0
        var polls = 0
        while (stable < SETTLE_STABLE_POLLS && polls < SETTLE_MAX_POLLS) {
            val tables = d.stats().tables
            if (tables == last) stable++ else stable = 0
            last = tables
            delay(SETTLE_POLL_MILLIS)
            polls++
        }
    }

    override suspend fun get(key: ByteArray): ByteArray? = db().get(key)

    override suspend fun scanAll(): Long {
        var rows = 0L
        var h = 0L
        db().scan().collect {
            h += touch(it.key, it.value)
            rows++
        }
        Sink.value = h
        return rows
    }

    override suspend fun scanRange(
        from: ByteArray,
        limit: Int,
    ): Int {
        var rows = 0
        var h = 0L
        db().scan(from, null).take(limit).collect {
            h += touch(it.key, it.value)
            rows++
        }
        Sink.value = h
        return rows
    }

    override suspend fun put(
        key: ByteArray,
        value: ByteArray,
    ) = db().put(key, value)

    override suspend fun close() {
        db?.close()
        db = null
    }
}

// ---- RocksDB -----------------------------------------------------------------------------------

class RocksDbEngine(
    private val cfg: EngineConfig,
) : Engine {
    override val name = "RocksDB"
    override val dir: File get() = cfg.dir
    override val notes =
        "rocksdbjni, LZ4, bloom 10 bits/key, 4 KiB blocks, " +
            "${cfg.cacheMb} MiB LRU cache, ${cfg.memtableMb} MiB write buffer, " +
            "WAL " + (if (cfg.powerLoss) "synced per write" else "not synced")
    private val closeables = ArrayList<AutoCloseable>()
    private var db: RocksDB? = null
    private var writeOptions: WriteOptions? = null

    private fun db(): RocksDB = checkNotNull(db) { "not open" }

    override suspend fun open() {
        RocksDB.loadLibrary()
        val blockCache = LRUCache(cfg.cacheMb * BYTES_PER_MIB).also { closeables.add(it) }
        val filter = BloomFilter(10.0).also { closeables.add(it) }
        val table =
            BlockBasedTableConfig()
                .setBlockCache(blockCache)
                .setBlockSize(4096)
                .setFilterPolicy(filter)
        val options =
            Options()
                .setCreateIfMissing(true)
                .setCompressionType(CompressionType.LZ4_COMPRESSION)
                .setWriteBufferSize(cfg.memtableMb * BYTES_PER_MIB)
                .setTableFormatConfig(table)
                .also { closeables.add(it) }
        writeOptions = WriteOptions().setSync(cfg.powerLoss).also { closeables.add(it) }
        db = RocksDB.open(options, cfg.dir.absolutePath)
    }

    override suspend fun load(
        records: Int,
        valueFor: (Int) -> ByteArray,
    ) {
        val d = db()
        var i = 0
        while (i < records) {
            org.rocksdb.WriteBatch().use { batch ->
                val end = minOf(i + LOAD_BATCH, records)
                while (i < end) {
                    batch.put(key(i), valueFor(i))
                    i++
                }
                d.write(writeOptions, batch)
            }
        }
    }

    override suspend fun settle() {
        val d = db()
        FlushOptions().setWaitForFlush(true).use { d.flush(it) }
        var stable = 0
        var polls = 0
        while (stable < SETTLE_STABLE_POLLS && polls < SETTLE_MAX_POLLS) {
            val busy = d.getProperty("rocksdb.compaction-pending") != "0" || d.getProperty("rocksdb.num-running-compactions") != "0"
            if (busy) stable = 0 else stable++
            delay(SETTLE_POLL_MILLIS)
            polls++
        }
    }

    override suspend fun get(key: ByteArray): ByteArray? = db().get(key)

    override suspend fun scanAll(): Long =
        db().newIterator().use { iter ->
            var rows = 0L
            var h = 0L
            iter.seekToFirst()
            while (iter.isValid) {
                h += touch(iter.key(), iter.value())
                rows++
                iter.next()
            }
            Sink.value = h
            rows
        }

    override suspend fun scanRange(
        from: ByteArray,
        limit: Int,
    ): Int =
        db().newIterator().use { iter ->
            var rows = 0
            var h = 0L
            iter.seek(from)
            while (iter.isValid && rows < limit) {
                h += touch(iter.key(), iter.value())
                rows++
                iter.next()
            }
            Sink.value = h
            rows
        }

    override suspend fun put(
        key: ByteArray,
        value: ByteArray,
    ) = db().put(writeOptions, key, value)

    override suspend fun close() {
        db?.close()
        db = null
        for (c in closeables.asReversed()) c.close()
        closeables.clear()
    }
}

// ---- SQLite ------------------------------------------------------------------------------------

class SqliteEngine(
    private val cfg: EngineConfig,
) : Engine {
    override val name = "SQLite"
    override val dir: File get() = cfg.dir
    override val notes =
        "sqlite-jdbc, table WITHOUT ROWID on a BLOB key, WAL, synchronous=${if (cfg.powerLoss) "FULL" else "NORMAL"}, " +
            "${cfg.cacheMb} MiB page cache, no compression, one connection per reader thread"
    private val url = "jdbc:sqlite:${cfg.dir.resolve("db.sqlite").absolutePath}"
    private var writer: Connection? = null
    private var putStatement: PreparedStatement? = null

    /** A reader thread's own connection and statements: a JDBC connection is not meant to be shared between threads. */
    private class Reader(
        val connection: Connection,
        val point: PreparedStatement,
        val range: PreparedStatement,
    )

    private val readers = ConcurrentHashMap<Thread, Reader>()

    private fun connect(): Connection {
        val config =
            SQLiteConfig().apply {
                setJournalMode(SQLiteConfig.JournalMode.WAL)
                setSynchronous(if (cfg.powerLoss) SQLiteConfig.SynchronousMode.FULL else SQLiteConfig.SynchronousMode.NORMAL)
                setCacheSize(-cfg.cacheMb * 1024) // negative: KiB
            }
        val c = DriverManager.getConnection(url, config.toProperties())
        // Read the settings back: a setting that silently did not apply once made a "synchronous=FULL" run measure nothing.
        val wantSync = if (cfg.powerLoss) 2 else 1 // PRAGMA synchronous: 1 = NORMAL, 2 = FULL
        check(pragmaInt(c, "synchronous") == wantSync) { "SQLite did not apply synchronous=$wantSync" }
        check(pragmaText(c, "journal_mode").equals("wal", ignoreCase = true)) { "SQLite is not in WAL mode" }
        return c
    }

    private fun pragmaInt(
        c: Connection,
        name: String,
    ): Int =
        c.createStatement().use { s ->
            s.executeQuery("PRAGMA $name").use { rs ->
                rs.next()
                rs.getInt(1)
            }
        }

    private fun pragmaText(
        c: Connection,
        name: String,
    ): String =
        c.createStatement().use { s ->
            s.executeQuery("PRAGMA $name").use { rs ->
                rs.next()
                rs.getString(1)
            }
        }

    private fun writer(): Connection = checkNotNull(writer) { "not open" }

    private fun reader(): Reader =
        readers.computeIfAbsent(Thread.currentThread()) {
            val c = connect()
            Reader(
                c,
                c.prepareStatement("SELECT v FROM kv WHERE k = ?"),
                c.prepareStatement("SELECT k, v FROM kv WHERE k >= ? ORDER BY k LIMIT ?"),
            )
        }

    override suspend fun open() {
        val c = connect()
        c.createStatement().use { it.execute("CREATE TABLE IF NOT EXISTS kv (k BLOB PRIMARY KEY, v BLOB NOT NULL) WITHOUT ROWID") }
        writer = c
        putStatement = c.prepareStatement("INSERT OR REPLACE INTO kv (k, v) VALUES (?, ?)")
    }

    override suspend fun load(
        records: Int,
        valueFor: (Int) -> ByteArray,
    ) {
        val c = writer()
        val ps = checkNotNull(putStatement)
        c.autoCommit = false
        var i = 0
        while (i < records) {
            val end = minOf(i + LOAD_BATCH, records)
            while (i < end) {
                ps.setBytes(1, key(i))
                ps.setBytes(2, valueFor(i))
                ps.addBatch()
                i++
            }
            ps.executeBatch()
            c.commit()
        }
        c.autoCommit = true
    }

    override suspend fun settle() {
        writer().createStatement().use { it.execute("PRAGMA wal_checkpoint(TRUNCATE)") }
    }

    override suspend fun get(key: ByteArray): ByteArray? {
        val ps = reader().point
        ps.setBytes(1, key)
        return ps.executeQuery().use { rs -> if (rs.next()) rs.getBytes(1) else null }
    }

    override suspend fun scanAll(): Long =
        reader().connection.createStatement().use { s ->
            s.executeQuery("SELECT k, v FROM kv ORDER BY k").use { rs ->
                var rows = 0L
                var h = 0L
                while (rs.next()) {
                    h += touch(rs.getBytes(1), rs.getBytes(2))
                    rows++
                }
                Sink.value = h
                rows
            }
        }

    override suspend fun scanRange(
        from: ByteArray,
        limit: Int,
    ): Int {
        val ps = reader().range
        ps.setBytes(1, from)
        ps.setInt(2, limit)
        return ps.executeQuery().use { rs ->
            var rows = 0
            var h = 0L
            while (rs.next()) {
                h += touch(rs.getBytes(1), rs.getBytes(2))
                rows++
            }
            Sink.value = h
            rows
        }
    }

    override suspend fun put(
        key: ByteArray,
        value: ByteArray,
    ) {
        val ps = checkNotNull(putStatement)
        ps.setBytes(1, key)
        ps.setBytes(2, value)
        ps.executeUpdate()
    }

    override suspend fun close() {
        for (r in readers.values) r.connection.close()
        readers.clear()
        putStatement?.close()
        writer?.close()
        putStatement = null
        writer = null
    }
}

// ---- H2 MVStore --------------------------------------------------------------------------------

/** Byte arrays as keys and values. H2's own ByteArrayDataType cannot compare, which an ordered map needs; this orders unsigned bytes. */
private object ByteArrayType : BasicDataType<ByteArray>() {
    override fun getMemory(obj: ByteArray): Int = obj.size + 24

    override fun write(
        buff: WriteBuffer,
        obj: ByteArray,
    ) {
        buff.putVarInt(obj.size)
        buff.put(obj)
    }

    override fun read(buff: ByteBuffer): ByteArray {
        val bytes = ByteArray(DataUtils.readVarInt(buff))
        buff.get(bytes)
        return bytes
    }

    @Suppress("UNCHECKED_CAST")
    override fun createStorage(size: Int): Array<ByteArray> = arrayOfNulls<ByteArray>(size) as Array<ByteArray>

    override fun compare(
        a: ByteArray,
        b: ByteArray,
    ): Int = java.util.Arrays.compareUnsigned(a, b)
}

class MvStoreEngine(
    private val cfg: EngineConfig,
) : Engine {
    override val name = "H2 MVStore"
    override val dir: File get() = cfg.dir
    override val notes =
        "com.h2database MVStore, LZF compression, ${cfg.cacheMb} MiB cache, " +
            "background commits (no fsync per write), values copied on read like the other engines"

    /** The benchmark uses no fsync call on MVStore, so under --power its single writes would not be comparable. */
    override val canSyncEachPut: Boolean get() = !cfg.powerLoss
    private var store: MVStore? = null
    private var map: MVMap<ByteArray, ByteArray>? = null

    private fun map(): MVMap<ByteArray, ByteArray> = checkNotNull(map) { "not open" }

    override suspend fun open() {
        val s =
            MVStore
                .Builder()
                .fileName(cfg.dir.resolve("db.mv").absolutePath)
                .cacheSize(cfg.cacheMb)
                .autoCommitBufferSize(cfg.memtableMb * 1024)
                .compress()
                .open()
        store = s
        map =
            s.openMap(
                "kv",
                MVMap
                    .Builder<ByteArray, ByteArray>()
                    .keyType(ByteArrayType)
                    .valueType(ByteArrayType),
            )
    }

    override suspend fun load(
        records: Int,
        valueFor: (Int) -> ByteArray,
    ) {
        val m = map()
        val s = checkNotNull(store)
        var i = 0
        while (i < records) {
            val end = minOf(i + LOAD_BATCH, records)
            while (i < end) {
                m.put(key(i), valueFor(i))
                i++
            }
            s.commit()
        }
    }

    override suspend fun settle() {
        checkNotNull(store).commit()
    }

    // MVStore hands out the arrays it keeps in its cache. The other engines return fresh arrays that the caller owns, so copy here
    // too; otherwise MVStore would skip work that every other engine has to do.
    override suspend fun get(key: ByteArray): ByteArray? = map().get(key)?.copyOf()

    override suspend fun scanAll(): Long {
        val c = map().cursor(null)
        var rows = 0L
        var h = 0L
        while (c.hasNext()) {
            h += touch(c.next().copyOf(), c.value.copyOf())
            rows++
        }
        Sink.value = h
        return rows
    }

    override suspend fun scanRange(
        from: ByteArray,
        limit: Int,
    ): Int {
        val c = map().cursor(from)
        var rows = 0
        var h = 0L
        while (rows < limit && c.hasNext()) {
            h += touch(c.next().copyOf(), c.value.copyOf())
            rows++
        }
        Sink.value = h
        return rows
    }

    override suspend fun put(
        key: ByteArray,
        value: ByteArray,
    ) {
        map().put(key, value)
    }

    override suspend fun close() {
        store?.close()
        store = null
        map = null
    }
}
