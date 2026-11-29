// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap.bench

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import org.islandoftex.treasuremap.CompactionStrategy
import org.islandoftex.treasuremap.Compression
import org.islandoftex.treasuremap.Durability
import org.islandoftex.treasuremap.Storage
import org.islandoftex.treasuremap.TreasureMapDb
import org.islandoftex.treasuremap.WriteBatch
import org.islandoftex.treasuremap.and
import org.islandoftex.treasuremap.between
import org.islandoftex.treasuremap.cache
import org.islandoftex.treasuremap.collection
import org.islandoftex.treasuremap.daflkt.filterByDafl
import org.islandoftex.treasuremap.daflkt.findByDafl
import org.islandoftex.treasuremap.eq
import org.islandoftex.treasuremap.gte
import org.islandoftex.treasuremap.lt
import org.islandoftex.treasuremap.mb
import org.islandoftex.treasuremap.memTable
import org.islandoftex.treasuremap.or
import org.islandoftex.treasuremap.treasureMap
import kotlin.math.roundToLong
import kotlin.random.Random
import kotlin.time.DurationUnit
import kotlin.time.TimeSource

/**
 * The configuration one benchmark run settles on: the sizes (`records`, `valueSize`, `docs`, `reads`, `readers`),
 * the storage and durability options under test (`dir`, `singleFile`, `powerLoss`, `blockKb`, `memtableMb`,
 * `cacheMb`, `compactionThreads`, `maxFrozen`, `readHandles`), the key order, and the scenario filter (`only`).
 * Built from the command-line flags by [parseArgs]; every knob has the same default the README documents.
 */
class BenchConfig(
    val records: Int,
    val valueSize: Int,
    val reads: Int,
    val docs: Int,
    val readers: Int,
    val randomValues: Boolean,
    val keep: Boolean,
    val dir: String?,
    val only: Set<String>,
    val memtableMb: Int,
    val cacheMb: Int,
    val compactionThreads: Int,
    val randomKeys: Boolean,
    val powerLoss: Boolean,
    val blockKb: Int,
    val maxFrozen: Int,
    val singleFile: Boolean,
    val repeat: Int,
    val readHandles: Int,
)

private val KNOWN_OPTIONS =
    setOf(
        "records",
        "value-size",
        "reads",
        "docs",
        "readers",
        "random",
        "keep",
        "dir",
        "only",
        "memtable-mb",
        "cache-mb",
        "compaction-threads",
        "key-order",
        "durability",
        "block-kb",
        "max-frozen",
        "storage",
        "repeat",
        "read-handles",
        "help",
    )
private val KNOWN_SCENARIOS =
    setOf(
        "switch",
        "load",
        "read",
        "scan",
        "update",
        "compact",
        "reopen",
        "write",
        "typed",
        "planner",
        "compression",
        "scale",
        "tablewrite",
        "durability",
        "daflkt",
        "typedparts",
        "generate",
        "paged",
        "countdiff",
        "strategy",
    )

/**
 * Turns the raw command line into a [BenchConfig], rejecting anything the harness does not know: an unknown
 * option or scenario name is an error, not a silent no-op (a silently ignored `--storage=file` once made a
 * single-file run measure directories instead).
 */
fun parseArgs(args: Array<String>): BenchConfig {
    val kv = HashMap<String, String>()
    for (a in args) {
        require(a.startsWith("--")) { "unexpected argument '$a' (try --help)" }
        val body = a.removePrefix("--")
        val name = body.substringBefore('=')
        // An option the harness does not know used to be ignored silently, which once made a "--storage=file" run a directory run.
        require(name in KNOWN_OPTIONS) { "unknown option '--$name' (try --help)" }
        kv[name] = if ('=' in body) body.substringAfter('=') else "true"
    }

    fun oneOf(
        name: String,
        vararg allowed: String,
    ) = kv[name]?.also { require(it in allowed) { "--$name must be one of ${allowed.joinToString()}, not '$it'" } }
    oneOf("key-order", "ascending", "random")
    oneOf("durability", "default", "power")
    oneOf("storage", "directory", "file")
    kv["only"]?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }?.forEach {
        require(it in KNOWN_SCENARIOS) { "unknown scenario '$it' in --only (known: ${KNOWN_SCENARIOS.joinToString()})" }
    }

    fun int(
        name: String,
        default: Int,
    ) = kv[name]?.toInt() ?: default
    return BenchConfig(
        records = int("records", 1_000_000),
        valueSize = int("value-size", 100),
        reads = int("reads", 200_000),
        docs = int("docs", 100_000),
        readers = int("readers", 8),
        randomValues = kv["random"] == "true",
        keep = kv["keep"] == "true",
        dir = kv["dir"],
        memtableMb = int("memtable-mb", 0),
        cacheMb = int("cache-mb", 64),
        compactionThreads = int("compaction-threads", 0),
        randomKeys = kv["key-order"] == "random",
        powerLoss = kv["durability"] == "power",
        blockKb = int("block-kb", 0),
        maxFrozen = int("max-frozen", 0),
        singleFile = kv["storage"] == "file",
        repeat = int("repeat", 1).coerceAtLeast(1),
        readHandles = int("read-handles", 0),
        only =
            kv["only"]
                ?.split(',')
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                ?.toSet() ?: emptySet(),
    )
}

@Serializable
data class Doc(
    val name: String,
    val age: Int,
    val city: String,
    val tags: List<String>,
)

// ---------------------------------------------------------------------------------------------
// formatting helpers (no String.format in common code)
// ---------------------------------------------------------------------------------------------

fun Double.fmt(decimals: Int = 1): String {
    var p = 1L
    repeat(decimals) { p *= 10 }
    val scaled = (this * p).roundToLong()
    val whole = scaled / p
    return if (decimals == 0) "$whole" else "$whole.${(scaled % p).toString().padStart(decimals, '0')}"
}

fun Long.grouped(): String {
    val s = toString()
    val sb = StringBuilder()
    s.forEachIndexed { i, ch ->
        if (i > 0 && (s.length - i) % 3 == 0) sb.append(',')
        sb.append(ch)
    }
    return sb.toString()
}

fun Int.grouped(): String = toLong().grouped()

fun Long.mib(): String = (this / 1048576.0).fmt(1) + " MiB"

private inline fun <T> measure(block: () -> T): Pair<T, Double> {
    val mark = TimeSource.Monotonic.markNow()
    val result = block()
    return result to mark.elapsedNow().toDouble(DurationUnit.SECONDS)
}

/** Runs [block] [runs] times and reports the MEDIAN time (single runs on a laptop vary by about +-30%). */
private inline fun <T> measureMedian(
    runs: Int,
    block: () -> T,
): Pair<T, Double> {
    val times = DoubleArray(runs.coerceAtLeast(1))
    var result: Any? = null
    for (i in times.indices) {
        val (r, s) = measure { block() }
        result = r
        times[i] = s
    }
    times.sort()
    @Suppress("UNCHECKED_CAST")
    return (result as T) to times[times.size / 2]
}

/** A key that sorts between two stored keys but does not exist: inside a table's key range, so only the bloom filter can reject it. */
private fun absentKeyInRange(i: Int): ByteArray = key(i) + '.'.code.toByte()

private fun percentile(
    sorted: LongArray,
    p: Double,
): Long = if (sorted.isEmpty()) 0 else sorted[((sorted.size - 1) * p).toInt()]

private fun micros(nanos: Long): String = (nanos / 1000.0).fmt(1) + " µs"

/**
 * A pseudo-random permutation of 0 until n, so that --key-order=random inserts every key exactly once, scattered over the
 * whole key range (and reads of key(0 until n) still all hit). Bijective bit-mixing on the next power of two, repeated
 * until the value falls inside the range ("cycle walking").
 */
fun scatter(
    i: Int,
    n: Int,
): Int {
    var bits = 1
    while ((1L shl bits) < n) bits++
    val mask = (1L shl bits) - 1
    val s1 = bits / 2 + 1
    val s2 = bits / 3 + 1
    var x = i.toLong()
    do {
        x = (x * 0x9E3779B1L + 0x7F4A7C15L) and mask
        x = x xor (x ushr s1)
        x = (x * 0x85EBCA6BL) and mask
        x = x xor (x ushr s2)
        x = (x * 0xC2B2AE35L) and mask
        x = x xor (x ushr s1)
    } while (x >= n)
    return x.toInt()
}

private fun recordKey(i: Int) = "r:${i.toString().padStart(8, '0')}".encodeToByteArray()

private fun ageKey(i: Int) = "i:age:${(i % 100).toString().padStart(3, '0')}:${i.toString().padStart(8, '0')}".encodeToByteArray()

private fun cityKey(i: Int) = "i:city:${(i % 50).toString().padStart(2, '0')}:${i.toString().padStart(8, '0')}".encodeToByteArray()

/** A byte-array key for a hash map, like the one the library's transactions use to stage writes. */
private class StageKey(
    val b: ByteArray,
) {
    override fun equals(other: Any?) = other is StageKey && b.contentEquals(other.b)

    override fun hashCode() = b.contentHashCode()
}

fun key(i: Int): ByteArray = "user:${i.toString().padStart(10, '0')}".encodeToByteArray()

fun value(
    i: Int,
    size: Int,
    random: Boolean,
    rnd: Random,
): ByteArray {
    if (random) return rnd.nextBytes(size)
    val text = "id=$i;name=user$i;city=city${i % 97};status=${if (i % 3 == 0) "active" else "idle"};score=${i % 1000};tags=a,b,c;"
    val sb = StringBuilder(size + text.length)
    while (sb.length < size) sb.append(text)
    return sb.substring(0, size).encodeToByteArray()
}

fun diskBytes(
    fs: FileSystem,
    dir: Path,
): Long = fs.list(dir).sumOf { fs.metadataOrNull(it)?.size ?: 0L }

// ---------------------------------------------------------------------------------------------

private class Row(
    val name: String,
    val ops: Long,
    val seconds: Double,
    val note: String,
)

/** The harness itself: every scenario as a method, each measuring one shape of work (load, reads, scans, the typed layer, the
 * planner, sustained behavior) against a fresh database under [cfg]'s options. Results go to stdout as aligned lines plus a CSV
 * tail; `scripts/bench.sh` and `scripts/investigate.sh` wrap this; the run discipline (quiet machine, real
 * disk, keep the logs) is recorded with the benchmark results. */
private class Bench(
    val cfg: BenchConfig,
    val fs: FileSystem,
    val root: Path,
) {
    val rows = ArrayList<Row>()

    fun wants(scenario: String) = cfg.only.isEmpty() || scenario in cfg.only

    fun record(
        name: String,
        ops: Long,
        seconds: Double,
        note: String = "",
    ) {
        rows.add(Row(name, ops, seconds, note))
        val rate = if (seconds > 0) (ops / seconds).toLong().grouped() else "-"
        println(
            "  ${name.padEnd(34)} ${ops.grouped().padStart(12)} ops  ${seconds.fmt(2).padStart(8)} s  ${rate.padStart(12)} ops/s" +
                (if (note.isEmpty()) "" else "  $note"),
        )
    }

    fun note(text: String) = println("  $text")

    /** Where database [name] lives: a directory of files, or with --storage=file ONE portable file. */
    fun storageFor(name: String): Storage =
        if (cfg.singleFile) Storage.file(fs, root / "$name.tmap") else Storage.directory(fs, root / name)

    suspend fun open(
        name: String,
        compression: Compression = Compression.Lz4,
    ): TreasureMapDb =
        treasureMap(storageFor(name)) {
            cache = cfg.cacheMb.mb
            this.compression = compression
            if (cfg.memtableMb > 0) memTable = cfg.memtableMb.mb // 0 keeps the library default
            if (cfg.compactionThreads > 0) compactionParallelism = cfg.compactionThreads
            if (cfg.blockKb > 0) blockBytes = cfg.blockKb * 1024
            if (cfg.maxFrozen > 0) maxImmutableMemTables = cfg.maxFrozen
            if (cfg.readHandles > 0) readHandlesPerTable = cfg.readHandles
            if (cfg.powerLoss) durability = Durability.PowerLoss
        }

    private val rnd = Random(42)

    fun valueFor(i: Int) = value(i, cfg.valueSize, cfg.randomValues, rnd)

    /** Key number [i] of an [n]-key load: ascending by default, scattered over the whole range with --key-order=random. */
    fun keyAt(
        i: Int,
        n: Int,
    ): ByteArray = key(if (cfg.randomKeys) scatter(i, n) else i)

    // ---- scenarios --------------------------------------------------------------------------
    suspend fun mainDataSet() {
        val n = cfg.records
        val name = "main"
        var db = open(name)

        if (wants("load")) {
            println("\n[load] $n records, ${cfg.valueSize}-byte values, batches of 1000")
            val (_, s) =
                measure {
                    var i = 0
                    while (i < n) {
                        val batch = WriteBatch()
                        val end = minOf(i + 1000, n)
                        while (i < end) {
                            batch.put(keyAt(i, n), valueFor(i))
                            i++
                        }
                        db.write(batch)
                    }
                }
            record("load.bulk(batch=1000)", n.toLong(), s, "${(n.toLong() * (cfg.valueSize + 15) / s / 1048576).fmt(1)} MiB/s of user data")
            val (_, f) = measure { db.flush() }
            record("flush", 1, f, "tables=${db.stats().tables}")
        } else {
            // other scenarios need data: load it quietly
            val (_, s) =
                measure {
                    var i = 0
                    while (i < n) {
                        val batch = WriteBatch()
                        val end = minOf(i + 1000, n)
                        while (i < end) {
                            batch.put(keyAt(i, n), valueFor(i))
                            i++
                        }
                        db.write(batch)
                    }
                    db.flush()
                }
            note("(loaded $n records in ${s.fmt(1)} s)")
        }

        // Compaction runs in the background and a fast load can outpace it. How far behind is it, how much does that
        // cost reads, and how long does it take to catch up?
        run {
            val tablesAfterLoad = db.stats().tables
            if (wants("read")) {
                val sample = minOf(20_000, cfg.reads)
                val rr = Random(11)
                val (_, sLag) = measure { repeat(sample) { db.get(key(rr.nextInt(n))) } }
                record("read.hit(sample, during compaction lag)", sample.toLong(), sLag, "tables $tablesAfterLoad -> ${db.stats().tables}")
            }
            val before = db.stats().tables
            val (_, waited) =
                measure {
                    var last = -1
                    var stable = 0
                    var polls = 0
                    while (stable < 10 && polls < 1200) { // unchanged for 0.5 s = settled; give up after 60 s
                        val t = db.stats().tables
                        if (t == last) {
                            stable++
                        } else {
                            stable = 0
                            last = t
                        }
                        delay(50)
                        polls++
                    }
                }
            val merged = maxOf(1, before - db.stats().tables)
            record(
                "compaction.catch-up",
                merged.toLong(),
                maxOf(0.001, waited - 0.5),
                "tables merged away: $before -> ${db.stats().tables}",
            )
        }

        // Only meaningful when nothing is running in the background: collect twice, then read what is still live.
        usedMemoryBytes()
        val liveHeap = usedMemoryBytes()
        if (liveHeap >= 0) {
            note(
                "heap in use once compaction has settled: ${liveHeap.mib()} " +
                    "(includes the block cache, up to its ${cfg.cacheMb} MiB limit)",
            )
        }

        if (wants("read")) {
            println("\n[read] ${cfg.reads} operations each (tables: ${db.stats().tables})")
            var r = Random(1)
            repeat(minOf(20_000, cfg.reads)) { db.get(key(r.nextInt(n))) } // warm up
            r = Random(2)
            val samples = LongArray(cfg.reads / 16 + 1)
            var si = 0
            val (_, s1) =
                measure {
                    for (op in 0 until cfg.reads) {
                        val k = key(r.nextInt(n))
                        if (op % 16 == 0) {
                            val t0 = TimeSource.Monotonic.markNow()
                            db.get(k)
                            samples[si++] = t0.elapsedNow().inWholeNanoseconds
                        } else {
                            db.get(k)
                        }
                    }
                }
            val sorted = samples.copyOf(si).also { it.sort() }
            record(
                "read.hit(random)",
                cfg.reads.toLong(),
                s1,
                "p50=${micros(percentile(sorted, 0.5))} p99=${micros(percentile(sorted, 0.99))}",
            )

            val st = db.stats()
            note(
                "block cache so far: ${st.blockCacheHits.grouped()} hits, ${st.blockCacheMisses.grouped()} misses " +
                    "(a miss reads, checksums and decompresses a block)",
            )

            val hotN = minOf(10_000, n)
            repeat(hotN) { db.get(key(it)) } // warm: this small key range fits in the cache
            r = Random(7)
            val (_, sHot) = measureMedian(cfg.repeat) { repeat(cfg.reads) { db.get(key(r.nextInt(hotN))) } }
            record("read.hit(hot ${hotN.grouped()} keys, cached)", cfg.reads.toLong(), sHot, "no disk, no decompression")

            r = Random(3)
            val (_, s2) = measureMedian(cfg.repeat) { repeat(cfg.reads) { db.get(key(n + 1 + r.nextInt(n))) } }
            record("read.miss(random)", cfg.reads.toLong(), s2, "beyond every key: each table rejects it by key range alone (best case)")

            r = Random(5)
            val (_, s2b) = measureMedian(cfg.repeat) { repeat(cfg.reads) { db.get(absentKeyInRange(r.nextInt(n))) } }
            record(
                "read.miss(in range)",
                cfg.reads.toLong(),
                s2b,
                "between stored keys: only the bloom filters reject it (the realistic miss)",
            )

            val per = cfg.reads / cfg.readers
            val (_, s3) =
                measureMedian(cfg.repeat) {
                    withContext(Dispatchers.Default) {
                        (0 until cfg.readers)
                            .map { w ->
                                async {
                                    val rr = Random(100 + w)
                                    repeat(per) { db.get(key(rr.nextInt(n))) }
                                }
                            }.awaitAll()
                    }
                }
            record("read.hit(${cfg.readers} concurrent)", (per * cfg.readers).toLong(), s3, "parallel readers")

            // Hot keys need no disk and no decoding, so this isolates lock and allocation contention between readers.
            for (threads in listOf(1, 2, 4, cfg.readers).distinct()) {
                val perReader = cfg.reads * 4 / threads // 4x the usual count: at 0.04 s a run is timer and JIT noise
                val (_, sh) =
                    measureMedian(cfg.repeat) {
                        withContext(Dispatchers.Default) {
                            (0 until threads)
                                .map { w ->
                                    async {
                                        val rr = Random(200 + w)
                                        repeat(perReader) { db.get(key(rr.nextInt(hotN))) }
                                    }
                                }.awaitAll()
                        }
                    }
                record("read.scaling(hot keys, $threads readers)", (perReader * threads).toLong(), sh, "")
            }

            // Missing keys take the same locks as hits but allocate almost nothing. If these scale and the hot-key
            // reads above do not, the limit is allocation (GC); if both collapse, it is locking.
            for (threads in listOf(1, 2, 4, cfg.readers).distinct()) {
                val perReader = cfg.reads * 4 / threads // 4x the usual count: at 0.04 s a run is timer and JIT noise
                val (_, sm) =
                    measureMedian(cfg.repeat) {
                        withContext(Dispatchers.Default) {
                            (0 until threads)
                                .map { w ->
                                    async {
                                        val rr = Random(300 + w)
                                        repeat(perReader) { db.get(key(n + 1 + rr.nextInt(n))) }
                                    }
                                }.awaitAll()
                        }
                    }
                record("read.scaling(missing keys, $threads readers)", (perReader * threads).toLong(), sm, "")
            }

            // The realistic miss: the key is inside the tables' ranges, so every table runs its bloom filter.
            for (threads in listOf(1, 2, 4, cfg.readers).distinct()) {
                val perReader = cfg.reads * 4 / threads
                val (_, sb) =
                    measureMedian(cfg.repeat) {
                        withContext(Dispatchers.Default) {
                            (0 until threads)
                                .map { w ->
                                    async {
                                        val rr = Random(400 + w)
                                        repeat(perReader) { db.get(absentKeyInRange(rr.nextInt(n))) }
                                    }
                                }.awaitAll()
                        }
                    }
                record("read.scaling(in-range misses, $threads readers)", (perReader * threads).toLong(), sb, "")
            }
        }

        if (wants("scan")) {
            println("\n[scan]")
            var count = 0L
            var bytes = 0L
            val (_, s1) =
                measure {
                    db.scan().collect {
                        count++
                        bytes += it.key.size + it.value.size
                    }
                }
            record("scan.full", count, s1, "${(bytes / s1 / 1048576).fmt(1)} MiB/s")

            val r = Random(4)
            var total = 0L
            val (_, s2) =
                measure {
                    repeat(2000) {
                        val start = r.nextInt(n - 200)
                        var c = 0
                        db.scan(key(start), key(start + 100)).collect { c++ }
                        total += c
                    }
                }
            record("scan.range(100 rows) x2000", total, s2, "")
        }

        if (wants("update")) {
            println("\n[update]")
            val r = Random(5)
            val (_, s) = measure { repeat(cfg.reads) { db.put(key(r.nextInt(n)), valueFor(r.nextInt(n))) } }
            record("update.single(random)", cfg.reads.toLong(), s, "each is one WAL append")
            val (_, f) = measure { db.flush() }
            record("flush", 1, f, "tables=${db.stats().tables}")
        }

        if (wants("compact")) {
            println("\n[compact]")
            val before = diskBytes(fs, root / name)
            val tablesBefore = db.stats().tables
            val (_, s) = measure { db.compactAll() }
            val after = diskBytes(fs, root / name)
            record("compactAll", 1, s, "tables $tablesBefore -> ${db.stats().tables}, disk ${before.mib()} -> ${after.mib()}")
            val raw = n.toLong() * (cfg.valueSize + 15)
            note("user data ${raw.mib()}, on disk ${after.mib()} (${(after * 100.0 / raw).fmt(0)}% of user data)")
        }

        if (wants("reopen")) {
            println("\n[reopen] recovery time")
            db.close()
            val (reopened, s) = measure { open(name) }
            db = reopened
            check(db.get(key(0)) != null) { "data missing after reopen" }
            record("reopen", 1, s, "manifest load + WAL replay")
        }
        db.close()
    }

    /** How much of a call's latency is switching threads rather than the database itself. */
    suspend fun threadSwitch() {
        println("\n[switch] cost of switching to the database dispatcher (10,000 cached records)")
        val db = open("switch")
        val n = 10_000
        val batch = WriteBatch()
        for (i in 0 until n) batch.put(key(i), valueFor(i))
        db.write(batch)
        db.flush()
        repeat(n) { db.get(key(it)) } // warm the cache
        val ops = 20_000
        val r = Random(9)

        val (_, away) = measure { repeat(ops) { db.get(key(r.nextInt(n))) } } // caller is NOT on the db dispatcher
        record("read.hit(caller on another thread)", ops.toLong(), away, "every call switches threads twice")

        val (_, same) =
            withContext(Dispatchers.Default) {
                measure { repeat(ops) { db.get(key(r.nextInt(n))) } } // caller already on the db dispatcher
            }
        record("read.hit(caller on the db dispatcher)", ops.toLong(), same, "no switch")
        note(
            "=> a thread switch costs about ${((away - same) * 1_000_000 / ops).fmt(1)} µs per call. " +
                "Call the database from the dispatcher you configured (default: Dispatchers.Default) to avoid it.",
        )
        db.close()
    }

    suspend fun writePaths() {
        val n = minOf(cfg.records, 100_000)
        println("\n[write] $n records into fresh databases")
        var db = open("write-single")
        val (_, s1) = measure { for (i in 0 until n) db.put(key(i), valueFor(i)) }
        db.flush()
        record("write.single", n.toLong(), s1, "one WAL append per record")
        db.close()

        db = open("write-batch100")
        val (_, s2) =
            measure {
                var i = 0
                while (i < n) {
                    val b = WriteBatch()
                    val end = minOf(i + 100, n)
                    while (i < end) {
                        b.put(key(i), valueFor(i))
                        i++
                    }
                    db.write(b)
                }
            }
        db.flush()
        record("write.batch(100)", n.toLong(), s2, "one WAL append per 100 records")
        db.close()
    }

    suspend fun typed() {
        val n = cfg.docs
        println("\n[typed] $n documents, 2 secondary indexes")
        val db = open("typed")
        val docs = db.collection<Doc>("docs")
        val byAge = docs.index(Doc::age)
        val byCity = docs.index(Doc::city)

        val (_, s1) =
            measure {
                var i = 0
                while (i < n) {
                    val chunk = HashMap<String, Doc>()
                    val end = minOf(i + 1000, n)
                    while (i < end) {
                        chunk["d${i.toString().padStart(8, '0')}"] = Doc("name$i", i % 100, "city-${i % 50}", listOf("a", "b"))
                        i++
                    }
                    docs.putAll(chunk)
                }
            }
        record("typed.putAll(1000) + 2 indexes", n.toLong(), s1, "each record also writes 2 index entries")

        val r = Random(6)
        var hits = 0L
        val queries = 300
        val (_, s2) = measure { repeat(queries) { hits += byAge.eq(r.nextInt(100)).count() } }
        record(
            "typed.index.eq(...).count()",
            queries.toLong(),
            s2,
            "avg ${hits / queries} matches/query = ${(s2 * 1_000_000 / hits).fmt(1)} µs per matched record",
        )

        val (_, s3) = measure { repeat(3) { docs.where { it.city == "city-7" }.count() } }
        record("typed.where{} full scan x3", (n * 3).toLong(), s3, "filter on decoded records, no index")

        val (_, s4) = measure { repeat(3) { byCity.eq("city-7").count() } }
        record("typed.index.eq(city) x3", 3, s4, "same question answered through the index")

        val (_, s5) = measure { repeat(2000) { docs.get("d${r.nextInt(n).toString().padStart(8, '0')}") } }
        record("typed.get(id)", 2000, s5, "decode included")
        db.close()
    }

    /**
     * The DaFLKt adapter: the same filter expressed several ways, so the rows can be read apart —
     * a hand-written `where` lambda (the baseline: decode + field reads per record); the same filter
     * as a DaFLKt predicate through the adapter (the parsed tree walk + the column projections on
     * top — the delta IS the query language's cost); the regex operator (its pattern is memoized per
     * leaf: only the match itself runs per record); and the translated, index-served path (`findByDafl`
     * on a selective query, warm after an untimed first evaluation) against its own condition baseline.
     * Opt-in (--only=daflkt): it needs the adapter module.
     */
    suspend fun daflkt() {
        val n = cfg.docs
        println("\n[daflkt] $n documents; the same filter, hand-written vs daflkt")
        val db = open("daflkt")
        val docs = db.collection<Doc>("docs")
        var i = 0
        while (i < n) {
            val chunk = HashMap<String, Doc>()
            val end = minOf(i + 1000, n)
            while (i < end) {
                chunk["d${i.toString().padStart(8, '0')}"] = Doc("name$i", i % 100, "city-${i % 50}", listOf("a", "b"))
                i++
            }
            docs.putAll(chunk)
        }

        // the SAME logical filter — city-7 with age in [40, 60) — as the baseline lambda...
        val (_, s1) =
            measure {
                repeat(3) {
                    docs.where { it.city == "city-7" && it.age >= 40 && it.age < 60 }.count()
                }
            }
        record("daflkt.baseline where{} x3", (n * 3).toLong(), s1, "the hand-written lambda: decode + three field reads per record")

        // ...and as a DaFLKt predicate: the parsed tree walks per record, the columns project
        val (_, s2) =
            measure {
                repeat(3) {
                    docs
                        .filterByDafl("city:city-7 and age:>=40 and age:<60") {
                            field("city") { it.city }
                            field("age") { it.age.toString() }
                        }.count()
                }
            }
        record("daflkt.predicate x3", (n * 3).toLong(), s2, "the same filter through DaFLKt: the tree walk + the column projections")

        // the regex operator: the pattern is memoized per leaf, so only the match runs per record
        val (_, s3) =
            measure {
                docs
                    .filterByDafl("name:matches:^name\\d{1,8}$") {
                        field("name") { it.name }
                    }.count()
            }
        record("daflkt.matches (memoized regex)", n.toLong(), s3, "n matches = every record: the regex runs on all $n documents")

        // the translated, index-served path: an INDEX on the filtered field, a SELECTIVE
        // query — the index hands over the candidates, the predicate re-checks them; the
        // scan disappears, which is the whole point of the translated path. One untimed
        // count first: the FIRST evaluation of an index range on a settled database pays
        // the warm-up (~seconds at this corpus size — the cold cost is the countdiff
        // scenario's subject); the rows below measure warm, steady behavior.
        val byAge = docs.index(Doc::age)
        val selective = "age:>=40 and age:<41" // ~1% of the corpus
        docs.findByDafl(selective) { column(Doc::age) { it.toInt() } }.count()
        val (_, s4) = measure { repeat(10) { docs.findByDafl(selective) { column(Doc::age) { it.toInt() } }.count() } }
        record(
            "daflkt.translated (index-served) x10",
            10,
            s4,
            "the selective query through the age index; the predicate re-checks the candidates",
        )
        val (_, s5) = measure { repeat(10) { docs.find { (Doc::age gte 40) and (Doc::age lt 41) }.count() } }
        record(
            "daflkt.translated's baseline: find{} condition x10",
            10,
            s5,
            "the same question as the library's own typed condition (now interval-served)",
        )

        db.close()
    }

    /**
     * The count path's differential: the SAME 1%-selective question answered by every plan the engine can
     * choose — an equality index drive, an explicit `between`, two adjacent open ranges (`gte X and lt Y`,
     * the shape the DaFLKt translation and most range queries state), the daflkt translated path, and the
     * full scan. The `explain()` of every find variant is printed next to its cost, so the PLAN (which side
     * drives, whether an intersection prune ran) sits on the same page as what it costs. Opt-in
     * (--only=countdiff): it pins down where the index-count's per-matched-record cost lives.
     */
    suspend fun countdiff() {
        val n = cfg.docs
        println("\n[countdiff] $n documents, ages uniform mod 100; one question (age = 40), every plan")
        val db = open("countdiff")
        val docs = db.collection<Doc>("docs")
        var i = 0
        while (i < n) {
            val chunk = HashMap<String, Doc>()
            val end = minOf(i + 1000, n)
            while (i < end) {
                chunk["d${i.toString().padStart(8, '0')}"] = Doc("name$i", i % 100, "city-${i % 50}", listOf("a", "b"))
                i++
            }
            docs.putAll(chunk)
        }
        // a deliberate settle point: the measurements must reflect the plans, not the load's
        // in-flight flush/compaction; every count path sees the same settled database
        db.flush()
        docs.index(Doc::age)
        db.flush()

        // plan B: the explicit between — MEASURED FIRST, so the warm-up cannot hide behind plan A
        val qBetween = docs.find { Doc::age between 40..40 }
        println("[plan] between: ${qBetween.explain().replace("\n", " | ")}")
        val (_, s2) = measure { repeat(10) { qBetween.count() } }
        record("countdiff.between drive x10", 10, s2, "the explicit interval form: the narrow range drives alone (measured first)")

        // plan A: equality on the indexed property — a byte-identical index range to between(40..40):
        // if these differ, the difference is warm-up, not the plan
        val qEq = docs.find { Doc::age eq 40 }
        println("[plan] eq:      ${qEq.explain().replace("\n", " | ")}")
        val (_, s1) = measure { repeat(10) { qEq.count() } }
        record("countdiff.eq drive x10", 10, s1, "~1% of the corpus matches: byte-identical range to between, measured second")

        // plan C: two adjacent open ranges — what `age:>=40 and age:<41` translates to
        val qRanges = docs.find { (Doc::age gte 40) and (Doc::age lt 41) }
        println("[plan] ranges:  ${qRanges.explain().replace("\n", " | ")}")
        val (_, s3) = measure { repeat(10) { qRanges.count() } }
        record("countdiff.gte+lt ranges x10", 10, s3, "the same interval stated as two open ranges: where the cost lives")

        // plan D: the daflkt translated path over the same query text
        val (_, s4) = measure { repeat(10) { docs.findByDafl("age:>=40 and age:<41") { column(Doc::age) { it.toInt() } }.count() } }
        record(
            "countdiff.findByDafl translated x10",
            10,
            s4,
            "translated + re-checked: the translation states gte+lt, so the plan has plan C's shape",
        )

        // plan E: the full scan — the no-index answer, the reference the plans are judged against
        val (_, s5) = measure { repeat(3) { docs.all().where { it.age == 40 }.count() } }
        record("countdiff.full scan x3", (n * 3).toLong(), s5, "every record decoded and re-checked: the scan-shaped reference")

        db.close()
    }

    /**
     * Deep paging: `skip(depth).limit(page)` at growing depths on an index-ordered query. The served skip counts
     * the skipped rows as keys only, so the per-page cost should stay ~flat as the depth grows; a linear curve
     * means the deep-paging path is not engaging.
     */
    suspend fun paged() {
        val n = cfg.docs
        println("\n[paged] $n documents, index on age; 50-row pages at growing skip depths")
        val db = open("paged")
        val docs = db.collection<Doc>("docs")
        val byAge = docs.index(Doc::age)
        var i = 0
        val (_, s1) =
            measure {
                while (i < n) {
                    val chunk = HashMap<String, Doc>()
                    val end = minOf(i + 1000, n)
                    while (i < end) {
                        chunk["d${i.toString().padStart(8, '0')}"] = Doc("name$i", i % 100, "city-${i % 50}", listOf("a", "b"))
                        i++
                    }
                    docs.putAll(chunk)
                }
            }
        record("paged.putAll(1000) + 1 index", n.toLong(), s1)

        val pageSize = 50
        val pages = 400
        for (depth in listOf(0, n / 4, n - 4 * pages * pageSize)) {
            val q = byAge.all().orderBy(Doc::age, descending = true)
            q.skip(depth.coerceAtMost(n)).limit(pageSize).ids() // warm-up: the first run pays cold caches
            val (_, s) =
                measureMedian(3) {
                    repeat(pages) { p ->
                        q.skip((depth + p * pageSize).coerceAtMost(n)).limit(pageSize).ids()
                    }
                }
            record("paged.skip($depth).limit(50) x$pages", pages.toLong(), s, "${(s * 1_000_000 / pages).fmt(0)} µs per page (median of 3)")
        }
        db.close()
    }

    /**
     * The two compaction strategies on the same workload, one database each: leveled trades more rewriting for
     * fewer tables per read. Same seed, same data, so the rows compare line by line.
     */
    suspend fun strategy() {
        val n = cfg.docs
        for (strategy in listOf(CompactionStrategy.SizeTiered, CompactionStrategy.Leveled)) {
            val tag = if (strategy == CompactionStrategy.Leveled) "leveled" else "tiered"
            println("\n[strategy] $n documents, compactionStrategy = $tag")
            val db =
                treasureMap(storageFor("strategy-$tag")) {
                    cache = cfg.cacheMb.mb
                    compactionStrategy = strategy
                    if (cfg.memtableMb > 0) memTable = cfg.memtableMb.mb
                    if (cfg.compactionThreads > 0) compactionParallelism = cfg.compactionThreads
                }
            val docs = db.collection<Doc>("docs")
            docs.index(Doc::age)
            docs.index(Doc::city)
            var i = 0
            val (_, s1) =
                measure {
                    while (i < n) {
                        val chunk = HashMap<String, Doc>()
                        val end = minOf(i + 1000, n)
                        while (i < end) {
                            chunk["d${i.toString().padStart(8, '0')}"] = Doc("name$i", i % 100, "city-${i % 50}", listOf("a", "b"))
                            i++
                        }
                        docs.putAll(chunk)
                    }
                }
            record("strategy.$tag.load", n.toLong(), s1)
            val r = Random(9)
            val (_, s2) = measure { repeat(20_000) { docs.get("d${r.nextInt(n).toString().padStart(8, '0')}") } }
            record("strategy.$tag.get(id) x20000", 20_000, s2, "tables live: ${db.stats().tables}")
            val (_, s3) = measure { db.compactAll() }
            record("strategy.$tag.compactAll", 1, s3, "tables after: ${db.stats().tables}, ${(db.stats().bytesCompacted).mib()} compacted")
            db.close()
        }
    }

    /**
     * The query planner: the same question asked through the typed DSL (which can use indexes) and as an opaque
     * lambda (which cannot), on the same data. Both must find the same records, so this doubles as a correctness check.
     *
     * age = i % 100 and city = i % 50 (so city-7 documents have age 7 or 57; the combined query uses 50..59 on purpose).
     */
    suspend fun planner() {
        val n = cfg.docs
        println("\n[planner] $n documents, indexes on age (100 values) and city (50 values): index-driven vs full scan")
        val db = open("planner")
        val docs = db.collection<Doc>("docs")
        docs.index(Doc::age)
        docs.index(Doc::city)
        var i = 0
        while (i < n) {
            val chunk = HashMap<String, Doc>()
            val end = minOf(i + 1000, n)
            while (i < end) {
                chunk["d${i.toString().padStart(8, '0')}"] = Doc("name$i", i % 100, "city-${i % 50}", listOf("a", "b"))
                i++
            }
            docs.putAll(chunk)
        }
        db.flush()

        suspend fun compare(
            label: String,
            reps: Int,
            planned: suspend () -> Int,
            scan: suspend () -> Int,
        ) {
            planned()
            scan() // warm up both paths
            var a = 0
            var b = 0
            val (_, sp) = measure { repeat(reps) { a = planned() } }
            val (_, ss) = measure { repeat(reps) { b = scan() } }
            check(a == b) { "$label: the planner found $a records but the scan found $b" }
            val msPlanned = sp * 1000 / reps
            val msScan = ss * 1000 / reps
            val speedup = if (msPlanned > 0) (msScan / msPlanned).fmt(1) + "x" else "-"
            record(
                "planner.$label",
                reps.toLong(),
                sp,
                "$a matches: ${msPlanned.fmt(2)} ms planned vs ${msScan.fmt(2)} ms scanned = $speedup",
            )
        }

        val reps = 20
        compare(
            "city eq (2%)",
            reps,
            { docs.find { Doc::city eq "city-7" }.count() },
            { docs.where { it.city == "city-7" }.count() },
        )
        compare(
            "age between (5%)",
            reps,
            { docs.find { Doc::age between (10..14) }.count() },
            { docs.where { it.age in 10..14 }.count() },
        )
        compare(
            "age and city (1%)",
            reps,
            { docs.find { (Doc::age between (50..59)) and (Doc::city eq "city-7") }.count() },
            { docs.where { it.age in 50..59 && it.city == "city-7" }.count() },
        )
        compare(
            "city or city (4%)",
            reps,
            { docs.find { (Doc::city eq "city-3") or (Doc::city eq "city-9") }.count() },
            { docs.where { it.city == "city-3" || it.city == "city-9" }.count() },
        )
        val needle = "name${n / 2}"
        compare(
            "no index usable (1 doc)",
            reps,
            { docs.find { Doc::name eq needle }.count() },
            { docs.where { it.name == needle }.count() },
        )
        note("the last line has no index to use, so it should be about 1.0x: the planner adds no overhead when it cannot help")
        db.close()
    }

    /**
     * Scale: does throughput stay flat and memory stay bounded as the database grows? Loads --records in ten slices
     * and reports each slice's rate, table count, disk size and heap. Opt-in (--only=scale); try --records=10000000.
     */
    suspend fun scale() {
        val total = cfg.records
        val slices = 10
        println("\n[scale] $total records in $slices slices: is the rate flat and the heap bounded as the database grows?")
        val db = open("scale")
        var loaded = 0
        var loadSeconds = 0.0
        var writeNanos = 0L // time spent inside db.write: the rest of the load is the benchmark building keys and values
        for (slice in 1..slices) {
            val startOfSlice = loaded
            val upTo = (total.toLong() * slice / slices).toInt()
            val (_, s) =
                measure {
                    while (loaded < upTo) {
                        val batch = WriteBatch()
                        val end = minOf(loaded + 1000, upTo)
                        while (loaded < end) {
                            batch.put(keyAt(loaded, total), valueFor(loaded))
                            loaded++
                        }
                        val mark = TimeSource.Monotonic.markNow()
                        db.write(batch)
                        writeNanos += mark.elapsedNow().inWholeNanoseconds
                    }
                }
            loadSeconds += s
            val st = db.stats()
            val heap = usedMemoryBytes() // forces a GC, deliberately outside the timed part
            record(
                "scale.load slice $slice/$slices",
                (upTo - startOfSlice).toLong(),
                s,
                "total ${upTo.grouped()}, tables=${st.tables}, disk=${st.tableBytes.mib()}, " +
                    "heap=${if (heap >= 0) heap.mib() else "n/a"}, " +
                    "stalled ${st.writeStalls}x/${st.writeStallMillis} ms " +
                    "(${st.tableStalls} on table count), compactions=${st.compactions}",
            )
        }
        val afterLoad = db.stats()
        val tableWrites = (afterLoad.bytesFlushed + afterLoad.bytesCompacted).toDouble() / maxOf(1L, afterLoad.bytesFlushed)
        record(
            "scale.load total",
            total.toLong(),
            loadSeconds,
            "write stalls: ${afterLoad.writeStalls} (${afterLoad.writeStallMillis} ms of ${(loadSeconds * 1000).toLong()} ms), " +
                "${afterLoad.tableStalls} of them on table count; " +
                "flushes wrote ${afterLoad.bytesFlushed.mib()}, compaction rewrote ${afterLoad.bytesCompacted.mib()} " +
                "= ${tableWrites.fmt(1)}x write amplification (table files; the WAL is extra)",
        )
        val writeSeconds = writeNanos / 1e9
        record(
            "scale.load (db.write only)",
            total.toLong(),
            writeSeconds,
            "the same load counting only the time inside db.write: " +
                "${(writeSeconds / loadSeconds * 100).fmt(0)}% of the ${loadSeconds.fmt(1)} s; " +
                "the rest is the benchmark building keys and values",
        )
        db.flush()

        suspend fun randomHits(label: String) {
            val r = Random(21)
            val reads = minOf(cfg.reads, 200_000)
            repeat(minOf(reads, 20_000)) { db.get(key(r.nextInt(total))) } // warm up
            val before = db.stats()
            val (_, sHit) = measure { repeat(reads) { db.get(key(r.nextInt(total))) } }
            val after = db.stats()
            val hits = after.blockCacheHits - before.blockCacheHits
            val misses = after.blockCacheMisses - before.blockCacheMisses
            val ratio = if (hits + misses > 0) (hits * 100.0 / (hits + misses)).fmt(0) + "%" else "-"
            record(label, reads.toLong(), sHit, "${after.tables} tables, block cache hit rate $ratio")
        }

        randomHits("scale.read.hit(random) as loaded")
        val r2 = Random(22)
        val missReads = minOf(cfg.reads, 200_000)
        val (_, sMiss) = measure { repeat(missReads) { db.get(key(total + r2.nextInt(total))) } }
        record(
            "scale.read.miss(out of range)",
            missReads.toLong(),
            sMiss,
            "above every table's largest key: the key ranges answer, the bloom filters are never asked",
        )
        val x = byteArrayOf('x'.code.toByte())
        // sorts right after an existing key: inside every range
        val (_, sMissIn) = measure { repeat(missReads) { db.get(key(r2.nextInt(total)) + x) } }
        record("scale.read.miss(in range)", missReads.toLong(), sMissIn, "inside the key ranges, so only the bloom filters can say no")

        // Reads right after the load compete with the compactions that are still running (CPU, page cache). Wait for them to
        // finish, then read again: if this matches the compacted figure, the table count is not what makes "as loaded" slower.
        var quiet = 0
        var lastCompactions = -1L
        var waited = 0
        while (quiet < 3 && waited < 120) {
            delay(500)
            waited++
            val c = db.stats().compactions
            if (c == lastCompactions) {
                quiet++
            } else {
                quiet = 0
                lastCompactions = c
            }
        }
        randomHits("scale.read.hit(random) settled")

        val tablesBefore = db.stats().tables
        val (_, sCompact) = measure { db.compactAll() }
        val after = db.stats()
        record("scale.compactAll", total.toLong(), sCompact, "tables $tablesBefore -> ${after.tables}, disk ${after.tableBytes.mib()}")
        randomHits("scale.read.hit(random) compacted")
        val heapAfter = usedMemoryBytes()
        if (heapAfter >= 0) note("heap after compaction: ${heapAfter.mib()} (the ${cfg.cacheMb} MiB block cache is part of this)")

        db.close()
        val (reopened, sOpen) = measure { open("scale") }
        record("scale.reopen", 1, sOpen, "${reopened.stats().tables} tables")
        reopened.close()
    }

    /**
     * The cost of turning data into tables, apart from the write path: a memtable big enough that nothing flushes by
     * itself, then one explicit flush (encode, compress, checksum, bloom) and one merge of two tables, with and without
     * LZ4. The difference between the two shows what compression costs. Opt-in (--only=tablewrite).
     */
    suspend fun tableWrite() {
        val n = minOf(cfg.records, 1_000_000)
        val half = n / 2
        println("\n[tablewrite] $n records: flush and merge speed (huge memtable, explicit flush), $half entries per table")
        for (c in listOf(Compression.None, Compression.Lz4)) {
            val db =
                treasureMap(storageFor("tablewrite-${c.name}")) {
                    memTable = 1024.mb
                    compression = c
                    cache = cfg.cacheMb.mb
                    if (cfg.compactionThreads > 0) compactionParallelism = cfg.compactionThreads
                }

            suspend fun fillHalf(from: Int) {
                var i = from
                val to = from + half
                while (i < to) {
                    val batch = WriteBatch()
                    val end = minOf(i + 1000, to)
                    while (i < end) {
                        batch.put(keyAt(i, n), valueFor(i))
                        i++
                    }
                    db.write(batch)
                }
            }
            fillHalf(0)
            val (_, s1) = measure { db.flush() }
            record(
                "tablewrite.flush ${c.name}",
                half.toLong(),
                s1,
                "${(s1 * 1_000_000_000 / half).fmt(0)} ns/entry, table ${db.stats().tableBytes.mib()}",
            )
            fillHalf(half)
            db.flush()
            val before = db.stats().tableBytes
            val (_, s2) = measure { db.compactAll() }
            record(
                "tablewrite.merge ${c.name}",
                n.toLong(),
                s2,
                "${(s2 * 1_000_000_000 / n).fmt(0)} ns/entry, 2 tables -> 1, ${before.mib()} -> ${db.stats().tableBytes.mib()}",
            )
            db.close()
        }
    }

    /**
     * What a durable commit costs. With Durability.PowerLoss every commit waits for an fsync, so single writes can be
     * orders of magnitude slower than with the default; batches amortize the fsync, and concurrent writers share fsyncs
     * (group commit), so eight writers should beat one by a wide margin. Opt-in (--only=durability); the counts are small on purpose.
     */
    suspend fun durability() {
        println("\n[durability] commit cost: ProcessCrash (default, no fsync) vs PowerLoss (fsync per commit)")
        for (mode in listOf(Durability.ProcessCrash, Durability.PowerLoss)) {
            val db =
                treasureMap(storageFor("durability-${mode.name}")) {
                    cache = cfg.cacheMb.mb
                    durability = mode
                }
            val v = valueFor(0)
            val singles = 2_000
            val (_, s1) = measure { for (i in 0 until singles) db.put(key(i), v) }
            record("durability.${mode.name}.single put", singles.toLong(), s1, "one commit each")

            val batched = 20_000
            val (_, s2) =
                measure {
                    var i = 0
                    while (i < batched) {
                        val b = WriteBatch()
                        val end = minOf(i + 100, batched)
                        while (i < end) {
                            b.put(key(10_000 + i), v)
                            i++
                        }
                        db.write(b)
                    }
                }
            record("durability.${mode.name}.batch(100)", batched.toLong(), s2, "one commit per 100 records")

            val writers = 8
            val each = 250
            val before = db.stats()
            val (_, s3) =
                measure {
                    coroutineScope {
                        (0 until writers).map { w -> async { for (j in 0 until each) db.put(key(100_000 + w * each + j), v) } }.awaitAll()
                    }
                }
            val after = db.stats()
            val shared =
                if (mode == Durability.PowerLoss) {
                    "${after.commits - before.commits} commits shared ${after.walSyncs - before.walSyncs} fsyncs (group commit)"
                } else {
                    "no fsyncs"
                }
            record("durability.${mode.name}.$writers writers x $each", (writers * each).toLong(), s3, "concurrent single puts: $shared")
            db.close()
        }
    }

    /**
     * Splits the cost of a typed `putAll` (a record plus two index entries per document) into its parts, to find which part a
     * platform is slow at: serializing, staging the writes, appending them to the log and the memtable, and reading old records.
     * Opt-in (--only=typedparts); compare the ns per operation between platforms.
     */
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    suspend fun typedParts() {
        val n = cfg.docs
        println("\n[typedparts] $n documents, 3 writes each: where does a typed putAll spend its time?")
        val docs = List(n) { Doc("name$it", it % 100, "city-${it % 50}", listOf("a", "b")) }
        val format = kotlinx.serialization.protobuf.ProtoBuf
        val serializer = Doc.serializer()

        val encoded = ArrayList<ByteArray>(n)
        val (_, sSer) = measure { for (d in docs) encoded.add(format.encodeToByteArray(serializer, d)) }
        record("typedparts.serialize", n.toLong(), sSer, "${(sSer * 1e9 / n).fmt(0)} ns per document (ProtoBuf)")

        // the putAll path also DECODES: reading the old record back to maintain the indexes; measured with the
        // same bytes so the encode/decode split is one variable apart (a serializer release can move either side)
        var sink = 0
        val (_, sDe) = measure { for (b in encoded) sink += format.decodeFromByteArray(serializer, b).age }
        record("typedparts.decode", n.toLong(), sDe, "${(sDe * 1e9 / n).fmt(0)} ns per document (ProtoBuf)")
        if (sink == 42) println()

        val batches = ArrayList<WriteBatch>()
        val marker = ByteArray(0)
        val (_, sStage) =
            measure {
                var i = 0
                while (i < n) {
                    val staged = HashMap<StageKey, ByteArray>()
                    val end = minOf(i + 1000, n)
                    while (i < end) {
                        staged[StageKey(recordKey(i))] = encoded[i]
                        staged[StageKey(ageKey(i))] = marker
                        staged[StageKey(cityKey(i))] = marker
                        i++
                    }
                    val b = WriteBatch()
                    for ((k, v) in staged) b.put(k.b, v)
                    batches.add(b)
                }
            }
        record(
            "typedparts.stage",
            n.toLong(),
            sStage,
            "${(sStage * 1e9 / n).fmt(0)} ns per document: 3 keys built, staged in a hash map, turned into a batch",
        )

        val db = open("typedparts")
        val (_, sWrite) = measure { for (b in batches) db.write(b) }
        record(
            "typedparts.write",
            n * 3L,
            sWrite,
            "${(sWrite * 1e9 / (n * 3L)).fmt(0)} ns per put: log record and memtable insert, in hash order like a transaction",
        )

        val (_, sGetHit) = measure { for (i in 0 until n) db.get(recordKey(i)) }
        record("typedparts.get(present)", n.toLong(), sGetHit, "${(sGetHit * 1e9 / n).fmt(0)} ns per get")
        val x = byteArrayOf('x'.code.toByte())
        val (_, sGetMiss) = measure { for (i in 0 until n) db.get(recordKey(i) + x) }
        record(
            "typedparts.get(absent, in range)",
            n.toLong(),
            sGetMiss,
            "${(sGetMiss * 1e9 / n).fmt(0)} ns per get: what a putAll pays to look for the old record",
        )
        db.close()

        // The real collection layer, with 0, 1 and 2 indexes: the 0-index run is everything but index maintenance (transaction,
        // serialization, staging, the old-record read); the step to 1 and to 2 indexes is what index maintenance costs.
        for (indexCount in 0..2) {
            val dbx = open("typedparts-$indexCount")
            val coll = dbx.collection<Doc>("docs")
            if (indexCount >= 1) coll.index(Doc::age)
            if (indexCount >= 2) coll.index(Doc::city)
            val (_, s) =
                measure {
                    var i = 0
                    while (i < n) {
                        val chunk = HashMap<String, Doc>()
                        val end = minOf(i + 1000, n)
                        while (i < end) {
                            chunk["d${i.toString().padStart(8, '0')}"] = docs[i]
                            i++
                        }
                        coll.putAll(chunk)
                    }
                }
            record(
                "typedparts.putAll($indexCount indexes)",
                n.toLong(),
                s,
                "${(s * 1e9 / n).fmt(0)} ns per document through the collection layer",
            )
            dbx.close()
        }
    }

    /** What the benchmark itself costs: building keys and values, with no database. Opt-in (--only=generate). */
    suspend fun generate() {
        val n = minOf(cfg.records, 1_000_000)
        println("\n[generate] $n records: the benchmark's own cost of building keys and values (no database involved)")
        var sink = 0L
        val (_, sKeys) = measure { for (i in 0 until n) sink += keyAt(i, n).size }
        record("generate.key", n.toLong(), sKeys, "${(sKeys * 1e9 / n).fmt(0)} ns per key")
        val (_, sVals) = measure { for (i in 0 until n) sink += valueFor(i).size }
        record("generate.value", n.toLong(), sVals, "${(sVals * 1e9 / n).fmt(0)} ns per ${cfg.valueSize}-byte value")
        record(
            "generate.key+value",
            n.toLong(),
            sKeys + sVals,
            "${((sKeys + sVals) * 1e9 / n).fmt(0)} ns per record: the most any load of this benchmark can reach is " +
                "${(n / (sKeys + sVals)).toLong().grouped()} records/s",
        )
        if (sink == 42L) println()
    }

    suspend fun compression() {
        val n = minOf(cfg.records, 200_000)
        println("\n[compression] $n records, compactAll, on-disk size")
        val sizes = HashMap<Compression, Long>()
        for (c in listOf(Compression.None, Compression.Lz4)) {
            val db = open("compress-${c.name}", c)
            val (_, s) =
                measure {
                    var i = 0
                    while (i < n) {
                        val b = WriteBatch()
                        val end = minOf(i + 1000, n)
                        while (i < end) {
                            b.put(key(i), valueFor(i))
                            i++
                        }
                        db.write(b)
                    }
                    db.flush()
                    db.compactAll()
                }
            sizes[c] = db.stats().tableBytes
            record("compress.${c.name}", n.toLong(), s, "tables ${sizes[c]!!.mib()}")
            db.close()
        }
        val none = sizes[Compression.None]!!
        val lz4 = sizes[Compression.Lz4]!!
        note("LZ4 is ${(lz4 * 100.0 / none).fmt(0)}% of the uncompressed size")
    }

    fun printSummary() {
        println("\nCSV (name,ops,seconds,ops_per_second)")
        for (r in rows) println("csv,${r.name},${r.ops},${r.seconds.fmt(3)},${if (r.seconds > 0) (r.ops / r.seconds).toLong() else 0}")
    }
}

suspend fun runBench(cfg: BenchConfig) {
    val fs = systemFileSystem()
    val parent = cfg.dir?.toPath() ?: systemTempDir()
    val root = parent / "treasuremap-bench-${Random.nextLong().toString(16).removePrefix("-")}"
    fs.createDirectories(root)

    println("TreasureMap benchmark")
    println("  platform: ${platformName()}")
    println(
        "  records=${cfg.records} valueSize=${cfg.valueSize} reads=${cfg.reads} docs=${cfg.docs} readers=${cfg.readers} " +
            "values=${if (cfg.randomValues) "random" else "text-like"}",
    )
    println(
        "  memtable=${if (cfg.memtableMb > 0) "${cfg.memtableMb} MiB" else "default"} cache=${cfg.cacheMb} MiB " +
            "compaction threads=${if (cfg.compactionThreads > 0) cfg.compactionThreads.toString() else "default"}",
    )
    println(
        "  keys=${if (cfg.randomKeys) "random order" else "ascending"} " +
            "durability=${if (cfg.powerLoss) "PowerLoss (fsync per commit)" else "default"} " +
            "block=${if (cfg.blockKb > 0) "${cfg.blockKb} KiB" else "default"} " +
            "frozen memtables=${if (cfg.maxFrozen > 0) cfg.maxFrozen.toString() else "default"} " +
            "storage=${if (cfg.singleFile) "ONE file" else "directory"}",
    )
    println("  data in: $root")

    val bench = Bench(cfg, fs, root)
    try {
        val needsMain = listOf("load", "read", "scan", "update", "compact", "reopen").any { bench.wants(it) }
        if (bench.wants("switch")) bench.threadSwitch() // deliberately from the caller's own thread
        // Everything else runs on the dispatcher the database uses, so it measures the database and not thread switches.
        withContext(Dispatchers.Default) {
            if (needsMain) bench.mainDataSet()
            if (bench.wants("write")) bench.writePaths()
            if (bench.wants("typed")) bench.typed()
            if (bench.wants("paged")) bench.paged()
            if (bench.wants("strategy")) bench.strategy()
            if (bench.wants("planner")) bench.planner()
            if (bench.cfg.only.contains("scale")) bench.scale() // opt-in: never part of a default run
            if (bench.cfg.only.contains("tablewrite")) bench.tableWrite() // opt-in as well
            if (bench.cfg.only.contains("durability")) bench.durability() // opt-in as well
            if (bench.cfg.only.contains("typedparts")) bench.typedParts() // opt-in as well
            if (bench.cfg.only.contains("daflkt")) bench.daflkt() // opt-in as well: it needs the adapter module
            if (bench.cfg.only.contains("countdiff")) bench.countdiff() // opt-in as well: the count-path differential
            if (bench.cfg.only.contains("generate")) bench.generate() // opt-in as well
            if (bench.wants("compression")) bench.compression()
        }
        bench.printSummary()
    } finally {
        if (cfg.keep) println("\nkept: $root") else fs.deleteRecursively(root)
    }
}
