// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap.compare

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.islandoftex.treasuremap.bench.fmt
import org.islandoftex.treasuremap.bench.grouped
import org.islandoftex.treasuremap.bench.key
import org.islandoftex.treasuremap.bench.value
import java.io.File
import java.util.concurrent.Executors
import kotlin.random.Random

private const val USAGE = """TreasureMap comparison with other embedded databases (JVM only)

  --records=N      records in the data set                          (default 1000000)
  --value-size=N   bytes per value                                  (default 100)
  --reads=N        operations per read scenario                     (default 200000)
  --readers=N      concurrent readers in the parallel scenario      (default 8)
  --cache-mb=N     block / page cache per engine, in MiB            (default 64)
  --memtable-mb=N  write buffer per engine, in MiB                  (default 8)
  --repeat=N       run each read scenario N times, report the median (default 3)
  --random         incompressible random values (default: text-like, compressible)
  --power          make every commit durable (fsync) on the engines that can; see the notes printed at the start
  --dir=PATH       parent directory for the databases               (default: the system temp dir)
  --keep           do not delete the databases afterwards
  --no-warmup      skip the throwaway warm-up each engine gets before its measured run
  --engines=a,b    treasuremap, treasuremap-file, rocksdb, sqlite, mvstore            (default: all)
  --only=a,b       load, read, miss, scan, range, parallel, put, reopen                (default: all)

Run:  ./gradlew -Pcompare :benchmarks-compare:jvmRun --args="--records=500000"
"""

private val ALL_ENGINES = listOf("treasuremap", "treasuremap-file", "rocksdb", "sqlite", "mvstore")
private val ALL_SCENARIOS = listOf("load", "read", "miss", "scan", "range", "parallel", "put", "reopen")
private const val RANGE_ROWS = 100
private const val WARMUP_FRACTION = 10
private const val MAX_WARMUP = 20_000
private const val MAX_PUTS = 20_000
private const val BYTES_PER_MIB = 1024.0 * 1024.0
private const val WARMUP_RECORDS = 200_000
private const val WARMUP_READS = 100_000
private const val WARMUP_PUTS = 2_000

private class Config(
    val records: Int,
    val valueSize: Int,
    val reads: Int,
    val readers: Int,
    val cacheMb: Int,
    val memtableMb: Int,
    val repeat: Int,
    val random: Boolean,
    val power: Boolean,
    val dir: File,
    val keep: Boolean,
    val warmup: Boolean,
    val engines: List<String>,
    val scenarios: Set<String>,
)

private fun parse(args: Array<String>): Config {
    val kv = HashMap<String, String>()
    val known =
        setOf(
            "records",
            "value-size",
            "reads",
            "readers",
            "cache-mb",
            "memtable-mb",
            "repeat",
            "random",
            "power",
            "dir",
            "keep",
            "no-warmup",
            "engines",
            "only",
        )
    for (a in args) {
        require(a.startsWith("--")) { "unexpected argument '$a' (try --help)" }
        val body = a.removePrefix("--")
        val name = body.substringBefore('=')
        require(name in known) { "unknown option '--$name' (try --help)" }
        kv[name] = if ('=' in body) body.substringAfter('=') else "true"
    }

    fun int(
        name: String,
        default: Int,
    ) = kv[name]?.toInt() ?: default

    fun list(
        name: String,
        all: List<String>,
    ): List<String> {
        val picked = kv[name]?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() } ?: return all
        for (p in picked) require(p in all) { "unknown value '$p' in --$name (known: ${all.joinToString()})" }
        return picked
    }
    return Config(
        records = int("records", 1_000_000),
        valueSize = int("value-size", 100),
        reads = int("reads", 200_000),
        readers = int("readers", 8),
        cacheMb = int("cache-mb", 64),
        memtableMb = int("memtable-mb", 8),
        repeat = int("repeat", 3).coerceAtLeast(1),
        random = kv.containsKey("random"),
        power = kv.containsKey("power"),
        dir = File(kv["dir"] ?: System.getProperty("java.io.tmpdir")).resolve("treasuremap-compare"),
        keep = kv.containsKey("keep"),
        warmup = !kv.containsKey("no-warmup"),
        engines = list("engines", ALL_ENGINES),
        scenarios = list("only", ALL_SCENARIOS).toSet(),
    )
}

fun main(args: Array<String>) {
    if (args.any { it == "--help" || it == "-h" }) {
        println(USAGE)
        return
    }
    val cfg = parse(args)
    val threads = maxOf(cfg.readers, Runtime.getRuntime().availableProcessors())
    val pool = Executors.newFixedThreadPool(threads).asCoroutineDispatcher()
    try {
        runBlocking(Dispatchers.Default) { withContext(pool) { Comparison(cfg, pool).run() } }
    } finally {
        pool.close()
    }
}

private class Comparison(
    private val cfg: Config,
    private val pool: kotlinx.coroutines.CoroutineDispatcher,
) {
    /** scenario -> engine name -> printed value (the table at the end is built from this). */
    private val table = LinkedHashMap<String, LinkedHashMap<String, String>>()
    private val rnd = Random(42)

    private fun valueFor(i: Int) = value(i, cfg.valueSize, cfg.random, rnd)

    private fun wants(scenario: String) = scenario in cfg.scenarios

    private fun engineFor(
        id: String,
        dirName: String = id,
    ): Engine {
        val dir = cfg.dir.resolve(dirName)
        dir.deleteRecursively()
        dir.mkdirs()
        val ec = EngineConfig(dir, cfg.cacheMb, cfg.memtableMb, cfg.power, pool)
        return when (id) {
            "treasuremap" -> TreasureMapEngine(ec, singleFile = false)
            "treasuremap-file" -> TreasureMapEngine(ec, singleFile = true)
            "rocksdb" -> RocksDbEngine(ec)
            "sqlite" -> SqliteEngine(ec)
            "mvstore" -> MvStoreEngine(ec)
            else -> error("unknown engine $id")
        }
    }

    private fun report(
        scenario: String,
        engine: Engine,
        shown: String,
    ) {
        table.getOrPut(scenario) { LinkedHashMap() }[engine.name] = shown
        println("  ${scenario.padEnd(22)} $shown")
    }

    private fun perSecond(
        ops: Long,
        seconds: Double,
    ) = (ops / seconds).toLong().grouped()

    private suspend fun timed(block: suspend () -> Unit): Double {
        val t0 = System.nanoTime()
        block()
        return (System.nanoTime() - t0) / 1e9
    }

    /** Runs [block] [repeat] times and returns the median duration (a single run on a laptop varies by about +-30%). */
    private suspend fun median(block: suspend () -> Unit): Double {
        val times = DoubleArray(cfg.repeat) { timed(block) }
        times.sort()
        return times[times.size / 2]
    }

    suspend fun run() {
        println(
            "TreasureMap comparison: ${cfg.records.grouped()} records of ${cfg.valueSize} bytes, ${cfg.reads.grouped()} reads, " +
                "${cfg.readers} readers, ${cfg.cacheMb} MiB cache, median of ${cfg.repeat}",
        )
        println(
            "JVM ${System.getProperty("java.version")} on ${System.getProperty("os.name")} (${System.getProperty("os.arch")}), " +
                "${Runtime.getRuntime().availableProcessors()} hardware threads; databases under ${cfg.dir}",
        )
        println(
            "Durability: " +
                if (cfg.power) "every commit durable (fsync) where the engine allows it" else "each engine's default (no fsync per commit)",
        )
        val engines = cfg.engines.map { engineFor(it) }
        val fsType =
            runCatching {
                java.nio.file.Files
                    .getFileStore(cfg.dir.toPath())
                    .type()
            }.getOrDefault("unknown")
        println("File system under the databases: $fsType")
        if (fsType in setOf("tmpfs", "ramfs")) {
            println(
                "  WARNING: that is a RAM disk. Reads and scans are fine, but load, write, reopen and fsync " +
                    "results do not describe a real disk.",
            )
            println("           Use --dir=<a folder on your real disk> (for example under your home directory).")
        }
        for (e in engines) println("  ${e.name}: ${e.notes}")
        for ((id, e) in cfg.engines.zip(engines)) {
            println("\n== ${e.name}")
            if (cfg.warmup) warmUp(id)
            System.gc()
            runEngine(e)
        }
        printTable(engines)
        if (!cfg.keep) cfg.dir.deleteRecursively()
    }

    /**
     * A throwaway run of the same operations on a scratch copy of the engine, so that the measured run starts with warm JIT-compiled
     * code. Without it the first engine in the list pays for a cold JVM, and the others for whatever the previous one left behind.
     */
    private suspend fun warmUp(id: String) {
        val e = engineFor(id, "$id-warmup")
        val n = minOf(cfg.records, WARMUP_RECORDS)
        e.open()
        e.load(n, this::valueFor)
        e.settle()
        val r = Random(7)
        repeat(WARMUP_READS) { e.get(key(r.nextInt(n))) }
        repeat(WARMUP_READS) { e.get(key(r.nextInt(n)) + '.'.code.toByte()) }
        e.scanAll()
        repeat(WARMUP_READS / RANGE_ROWS) { e.scanRange(key(r.nextInt(maxOf(1, n - RANGE_ROWS))), RANGE_ROWS) }
        coroutineScope {
            (0 until cfg.readers)
                .map { id2 ->
                    async {
                        val rr = Random(200 + id2)
                        repeat(WARMUP_READS / cfg.readers) { e.get(key(rr.nextInt(n))) }
                    }
                }.awaitAll()
        }
        if (e.canSyncEachPut) {
            repeat(WARMUP_PUTS) {
                val i = r.nextInt(n)
                e.put(key(i), valueFor(i + n))
            }
        }
        e.close()
        e.dir.deleteRecursively()
    }

    private suspend fun runEngine(e: Engine) {
        val n = cfg.records
        e.open()
        val loadSeconds = timed { e.load(n, this::valueFor) }
        if (wants("load")) report("load (records/s)", e, perSecond(n.toLong(), loadSeconds))
        e.settle()
        report("size on disk (MiB)", e, (directoryBytes(e.dir) / BYTES_PER_MIB).fmt(1))

        val ops = cfg.reads
        val warm = minOf(ops / WARMUP_FRACTION, MAX_WARMUP)
        if (wants("read") || wants("miss") || wants("parallel")) {
            val w = Random(1)
            repeat(warm) { e.get(key(w.nextInt(n))) } // let the JIT and the caches settle
        }
        if (wants("read")) {
            val s =
                median {
                    val r = Random(11)
                    repeat(ops) { e.get(key(r.nextInt(n))) }
                }
            report("random read (reads/s)", e, perSecond(ops.toLong(), s))
        }
        if (wants("miss")) {
            val s =
                median {
                    val r = Random(12)
                    repeat(ops) { e.get(key(r.nextInt(n)) + '.'.code.toByte()) }
                }
            report("missing key (reads/s)", e, perSecond(ops.toLong(), s))
        }
        if (wants("scan")) {
            var rows = 0L
            val s = median { rows = e.scanAll() }
            check(rows == n.toLong()) { "${e.name}: a full scan saw $rows rows, expected $n" }
            report("full scan (rows/s)", e, perSecond(rows, s))
        }
        if (wants("range")) {
            val ranges = maxOf(1, ops / RANGE_ROWS / 2)
            var rows = 0L
            val s =
                median {
                    val r = Random(13)
                    rows = 0
                    repeat(ranges) { rows += e.scanRange(key(r.nextInt(maxOf(1, n - RANGE_ROWS))), RANGE_ROWS) }
                }
            report("$RANGE_ROWS-row ranges (rows/s)", e, perSecond(rows, s))
        }
        if (wants("parallel")) {
            val per = ops / cfg.readers
            val s =
                median {
                    coroutineScope {
                        (0 until cfg.readers)
                            .map { id ->
                                async {
                                    val r = Random(100 + id)
                                    repeat(per) { e.get(key(r.nextInt(n))) }
                                }
                            }.awaitAll()
                    }
                }
            report("${cfg.readers} readers (reads/s)", e, perSecond(per.toLong() * cfg.readers, s))
        }
        if (wants("put")) {
            if (e.canSyncEachPut) {
                val puts = minOf(ops, MAX_PUTS)
                val r = Random(14)
                // The new value must differ from the stored one: SQLite does not write a row back when the bytes are identical, so it
                // would skip the commit's work (and its fsync) entirely. valueFor(i + n) has the same size but other contents.
                val s =
                    timed {
                        repeat(puts) {
                            val i = r.nextInt(n)
                            e.put(key(i), valueFor(i + n))
                        }
                    }
                report("single put (puts/s)", e, perSecond(puts.toLong(), s))
            } else {
                report("single put (puts/s)", e, "n/a")
            }
        }
        e.close()
        if (wants("reopen")) {
            val s =
                timed {
                    e.open()
                    e.get(key(0))
                }
            report("reopen + first read (ms)", e, (s * 1000).fmt(1))
            e.close()
        }
    }

    private fun printTable(engines: List<Engine>) {
        println("\n\n| | " + engines.joinToString(" | ") { it.name } + " |")
        println("|---|" + engines.joinToString("") { "---|" })
        for ((scenario, byEngine) in table) {
            println("| $scenario | " + engines.joinToString(" | ") { byEngine[it.name] ?: "-" } + " |")
        }
        println("\nRead the numbers as ratios, from this run only. Engine settings are listed at the top of the output.")
    }
}
