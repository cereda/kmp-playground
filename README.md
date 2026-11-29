# TreasureMap

_A pure-Kotlin Multiplatform embedded key-value database: an LSM tree with typed collections, secondary
indexes, transactions, snapshots, and an optional single-file ("portable") mode._

## Overview

TreasureMap is a persistent, ordered `Map` for your app's data, a *database* rather than a mapping or GIS tool.
You give it a key and it takes you straight to the valuable thing, much like a treasure map.

It is a log-structured merge tree (write-ahead log, in-memory memtable, immutable sorted tables) sitting
behind an ergonomic API: typed collections with `kotlinx.serialization`, secondary indexes with an
index-aware query planner, transactions that flow through the coroutine context, snapshots, and
observable queries. One line switches a directory of files into an SQLite-like single portable file.

> [!note]
> TreasureMap does not use JNI, JNA, or native library files (`.so`, `.dll`, or `.dylib`). It has one
> internal `expect/actual` family for shared file access: a roughly 220-line Windows shim opens table
> and follower handles with the sharing permissions concurrent readers need, which Okio's Windows
> handles don't provide by default. On other platforms, a roughly 25-line actual delegates to Okio,
> whose handles already support sharing. Everything else is `commonMain` Kotlin built on [Okio],
> [kotlinx.coroutines], [kotlinx.serialization], and [atomicfu]. The same code runs on JVM,
> Kotlin/Native (Linux, macOS, iOS, and MinGW), JS, and wasmJs.

## Highlights

- **Pure Common Kotlin**: One source set, plus one internal `expect/actual` family, the shared-access seam
  (a ~220-line Windows shim; a ~25-line actual of Okio's own opens everywhere else). Runs wherever Okio runs.
  Nothing to bundle per platform.
- **Scales**: An LSM design: sequential writes, bounded memory, and background compaction.
- **Fast where it counts**: In our comparison with RocksDB, SQLite, and H2 MVStore: 5 to 8 times RocksDB's rate
  on lookups of missing keys, about 1.5 to 1.8 times on ordered scans, about 2 times on range scans, within
  about 10% on bulk load and on random reads that fit the cache, and the smallest on disk for compressible data.
  The full section is below.
- **Small**: ~7,800 lines of `commonMain` Kotlin (~8,180 with the six platform actuals), including the LZ4 codec,
  the single-file container, and the query layer.
- **Safe**: Checksums everywhere, atomic commits, and a crash-injection test suite that cuts power after _N_ operations.
- **Ergonomic**: Typed collections, indexes, and queries with a small DSL; transactions flow through coroutine context.
- **Portable**: Switch between a directory of files and a single `.tmap` file by changing one line.
- **Enforced single owner**: An open claims the database (a `LOCK` file, one create at open, one delete at close, nothing
  on the hot paths); a second writing open fails with `DatabaseLockedException` instead of two processes racing their
  manifests. Read-only cross-process followers exist beside the claim: `openMode = OpenMode.ReadOnly` opens an existing
  database without touching the `LOCK`.
- **Honest limits**: Single writer, no SQL. See [Limitations](#limitations-and-scope).

## The honest advantages

Every embedded database is a trade-off. Here is what choosing TreasureMap actually gets you, each claim
with the place where you can check it:

**One engine, one behavior, on every Kotlin platform.** The whole thing is a single `commonMain` source set,
with one deliberate, internal seam: the shared-access seam (`expect/actual`, six files total: a ~220-line
Windows (mingw) file-sharing shim, because Okio opens Windows handles without the sharing concurrent readers
need; the shim opens table and follower handles with full file sharing on both sides; and five ~25-line
actuals elsewhere, whose Okio backends already share). Beyond it, the JVM service, the Linux server binary,
the iOS app and the browser page run the same code, byte for byte. There is no JNI to bundle, no per-platform
artifact, and no platform where the features quietly differ. The same test suites run on every target that
has a host (the target-status table in [Testing](#testing) says exactly what was run where).

**You can read all of it.** Around 7,800 lines of `commonMain` including the LZ4 codec, the LSM machinery,
the query planner and the single-file container (about 8,180 with the six platform actuals). When something
behaves oddly, you can read to the bottom of it in an afternoon, and the formats, the formats' decisions
and the crash-safety argument are documented in KDoc alongside the code itself.

**The durability claims come with receipts.** Every block and record is checksummed, commits are atomic, and
the test suite cuts the power mid-write and reopens, over and over (`CrashTest`, `PowerLossTest`).
_"Your acknowledged write survives"_ is a tested invariant here, not a promise.

**The API is shaped like application code.** Typed collections with secondary indexes and an index-aware
planner, transactions that follow the coroutine context, snapshots, observable queries, per-record TTL, a
change feed, incremental backups: what a Kotlin application needs from its storage, without SQL strings and
without wrapping a byte-level API by hand.

**It is fast where the everyday workloads are.** On identical hardware and the same workload, lookups of
absent keys run 5 to 8 times RocksDB's rate, ordered and range scans 1.5 to 2 times, bulk load is within
about 10%, and it is the smallest on disk for compressible data. Where it is behind (cache-missing reads,
unsynced single writes), the numbers say that too, with the reasons ([Performance](#performance)).

## Installation

The artifacts publish to the Island of TeX GitLab package registry. For Gradle (Kotlin DSL):

```kotlin
repositories {
    maven("https://gitlab.com/api/v4/projects/88444416/packages/maven")
}
```

For JVM projects:

```kotlin
dependencies {
    implementation("org.islandoftex:treasuremap:<version>")
}
```

For multiplatform projects:

```kotlin
commonMain {
    dependencies {
        implementation("org.islandoftex:treasuremap:<version>")
    }
}
```

### The DaFLKt adapter (optional dependency, always built)

[DaFLKt](https://gitlab.com/islandoftex/libraries/daflkt) is our own natural-language data filtering language
(`title:contains:Dragons and year:>2000`, `tag:in:[fantasy,classic]`, `not (pages:<100) or classic:yes`).
Every clause is `field:expression`, and the field is always followed by a colon. The adapter module
evaluates DaFLKt queries as predicates over TreasureMap collection queries:

```kotlin
// brings org.islandoftex:daflkt in
implementation("org.islandoftex:treasuremap-daflkt:<version>")
```

```kotlin
import org.islandoftex.treasuremap.daflkt.filterByDafl

val hits = books.filterByDafl("title:contains:Dragons and year:>2000") {
    field("title") { it.title }
    field("year") { it.year?.toString() }
}
```

A worked example, the collection, the columns, and the operator families side by side:

```kotlin
@Serializable
data class Book(
    val title: String,
    val year: Int,
    val pages: Int? = null,
    val tags: List<String> = emptyList()
)

val books = library.collection<Book>("books")
val classics =
    books.filterByDafl("tag:in:[fantasy,classic] and (year:<1990 or pages:missing) and not title:matches:^The") {
        field("tag") { it.tags.firstOrNull() }           // null when the book has no tags
        field("year") { it.year.toString() }
        field("pages") { it.pages?.toString() }          // null: DaFLKt sees a MISSING field
        field("title") { it.title }
    }
    .orderBy { it.title }
classics.toList()   // List<Pair<id, Book>>, an ordinary Query result
```

What the mapping means: a projection returning `null` is a *missing* field. DaFLKt's
`pages:missing`, `pages:has` and `pages:not_in:[...]` operators see exactly that (a `pages:has`
matches every record whose projection is non-null and non-blank); equality-shaped operators
(`field:value`, `equals:`, `in:`/`not_in:` through the property matcher) are false for a missing
field. Every clause is `field:expression`: `field:value` is exact equality,
`field:contains:`, `starts_with:`, `ends_with:`, `matches:` are the string family, `field:>18`
(`>=`, `<`, `<=`) the numeric family, Double-based, and `field:in:[a,b]`/`not_in:` the list family,
joined with `and`/`or`/`not` and parentheses.

Filtering is a scan-shaped operation: every candidate is decoded and the query evaluated per record
(DaFLKt's own semantics: numeric comparisons are Double-based; an invalid query filters everything out
instead of throwing). Equality through the property matcher works the way DaFLKt documents it;
the adapter evaluates through the default matcher, exact string equality. The adapter is built for
the same nine targets as the library; `org.islandoftex:daflkt` ships on the same train.

**Selective queries with an index: `findByDafl`.** When the query is selective (few matches in a large
collection) and the filtered fields carry indexes, the second entry point translates the query's parsed tree
into a typed condition that TreasureMap's planner serves from the registered indexes. The found candidates
are then re-checked with the full DaFLKt predicate, so the semantics stay exactly DaFLKt's at index-served
cost:

```kotlin
import org.islandoftex.treasuremap.daflkt.findByDafl

val modern =
    books.findByDafl("year:>=2000 and title:starts_with:The") {
        column("year", Book::year) { it.toInt() }   // typed, Comparable-bound: parsed once, compared typed
        column("title", Book::title) { it }         // the property's name is the index the planner may serve from
    }
```

The columns must be `Comparable` (the translation compares typed values), and an operator with no
index-served counterpart (`contains:`, `ends_with:`, `matches:` and friends) throws
`DaflktTranslationException` instead of silently degrading; use `filterByDafl` for those queries. An `and`
of two range comparisons over ONE property (`year:>=2000 and year:<2100`) is one interval to the planner,
which drives the interval's index range alone.

>>> [!note]
The bytecode targets Java 11: the library runs anywhere Java 11+ runs, while building it needs a JDK 17+
(what Gradle 9 itself requires).

`kotlinx.serialization` must be applied in the consuming module (`kotlin("plugin.serialization")`) so
your `@Serializable` classes get serializers. Okio, coroutines and serialization-protobuf come in
transitively as `api` dependencies. For tests or in-memory use, add `com.squareup.okio:okio-fakefilesystem`.
>>>

Measured on the million-document scale (JVM, both paths): scan-shaped filtering runs at the engine's scan
speed. The record decode dominates and the DaFLKt tree walk is not measurable beyond run-to-run variance
(about 1.6M records/s; `matches:`'s regex is memoized per leaf, so a regex query costs the same as any other).
A selective query over an indexed field uses `findByDafl`: at 1% selectivity, about 0.07 s per query (an
interval plan over the index; the full scan of the same corpus takes about 0.62 s).

## Quick start

```kotlin
import kotlinx.serialization.Serializable
import okio.FileSystem
import org.islandoftex.treasuremap.*

@Serializable
data class User(
    val name: String,
    val age: Int,
    val email: String,
    val tags: List<String> = emptyList()
)

suspend fun main() {
    treasureMap(Storage.directory(FileSystem.SYSTEM, "/tmp/mydb")) { cache = 64.mb }.use { db ->
        val users = db.collection<User>("users")
        val byAge = users.index(User::age)          // an index on a property...
        users.indexMany(User::tags)                  // ...or on each element of a collection property

        users.insert("ada", User("Ada", 36, "ada@example.org", listOf("math")))
        users["linus"] = User("Linus", 55, "linus@example.org")

        println(users["ada"])                                                          // User(name=Ada, ...)
        println(byAge.between(30, 40).ids())                                           // [ada]
        println(users.find { (User::age gte 30) and (User::tags contains "math") }.ids())   // [ada], index chosen for you
        println(users.where { "math" in it.tags }.orderBy(User::name).ids())           // [ada], a plain lambda filter
    }
}
```

## The API at a glance

The complete, numbered guide lives in [`USAGE.md`](USAGE.md); the cheat sheet for every class
and method is at the end of it. The shapes you will use most:

| You want to... | Reach for... |
|---|---|
| open a database | `treasureMap(storage) { }` · `Storage.directory(fs, path)` / `Storage.file(host, path)` |
| raw key-value | `get` / `getMany` / `put` / `delete` / `write(batch)` / `scan(start?, endExclusive?, descending?)` |
| typed CRUD | `db.collection<T>(name)`, then `insert`, `put`/`set`, `get`, `update(id) { }`, `delete`, `.exists`, `.count` |
| a counter | `pages.increment(id, Page::hits)` (or `delta = 5`): atomic, returns the new value |
| expiring records | `put(id, value, ttl = 30.minutes)`; `ttlOf(id)`; `purgeExpired()` |
| an index | `users.index(User::age)`, `indexMany(User::tags)`, `index(name, unique = true) { }` |
| a targeted query | `byAge.between(30, 40)` or `users.find { Person::age gte 18 }` + `.orderBy`/`.reversed()`/`.limit`/`.ids()`/`.first()` |
| filter without an index | `users.where { "math" in it.tags }.orderBy { it.name }` |
| atomic multi-key work | `db.write { batch }`, `db.transaction { }` (collections and the raw API join automatically) |
| consistent reads | `db.withSnapshot { snap -> }` |
| watch for changes | `users.all().observe()` (the whole collection), `collection.observe(id)`, `db.observeKey(key)`, `db.changes(start, end)` for the raw change feed |
| back up / verify | `db.backupTo(fs, file)` (a portable file that reopens as the database), `db.backupIncrementalTo(fs, dir)` (a database DIRECTORY: repeated calls copy only the new tables), `db.verify()` (deep checksum + count report) |
| schema evolution | `db.collection<T>(name, schemaVersion = 2) { migrateFrom<Old>(1) { } }`, `people.reindex()` |
| maintenance/news | `db.flush()`, `db.compactAll()`, `db.stats()` |

**Indexes are range scans.** A collection is one contiguous key range of the shared ordered keyspace, and
each index is another; the planner reads only the ranges an index can match, and the result does not
depend on which index it chooses:

```kotlin
val adults = users.find { (User::age gte 30) and (User::tags contains "math") }
adults.explain()      // text description of how it runs (index vs scan, filters, streamed or in-memory sort)
```

**Ordering without a sort.** When the source can serve the order itself there is no sort step at all: the
query streams from the far end of the scan with constant memory:

```kotlin
byAge.all().reversed()                    // the index walked backwards (ties in id order)
users.all().orderById(descending = true)  // the id scan walked backwards
byAge.all().orderBy(User::age, descending = true)  // orderBy on the served property streams
```

**Atomic batches.** A `WriteBatch` is applied as one log record. After a crash, all of it is visible or none:

```kotlin
val batch = WriteBatch()
    .put("a".encodeToByteArray(), "1".encodeToByteArray())
    .put("b".encodeToByteArray(), "2".encodeToByteArray())
    .delete("old".encodeToByteArray())
db.write(batch)               // one WAL record, one atomic apply
```

**Transactions follow the coroutine.** Everything inside `db.transaction { }` sees its own staged writes
(read-your-writes) and commits all-or-nothing. Nested code, collections and the raw API included:

```kotlin
db.transaction {
    users.update("ada") { it.copy(age = it.age + 1) }
    users["linus"] = User("Linus", 56)          // stuck -> both writes roll back
}                                   // both writes commit together, or neither does
```

**Snapshots are frozen views.** Writes after the snapshot are invisible to it, and it never blocks writers:

```kotlin
db.withSnapshot { snap ->
    users["ada"] = User("Ada", 37)                       // the live db changes...
    println(snap.get("ada".encodeToByteArray()))         // ...the snapshot sees the old value
}
```

**Observers re-read the current result.** `query.observe()` emits the full result now and after every
relevant commit; narrow the query or debounce very large results:

```kotlin
users.find { (User::age gte 18) }.observeCount()
    .collect { count -> println("adults: $count") }
```

A **change feed** delivers the changes themselves instead: `db.changes(start, end)` emits every committed
put and delete in commit order (`Change(key, value, commit)`; a null value is a delete), one emission per
change with transactions sharing one commit number, which is what a sync destination wants. A subscriber that
falls behind its bounded buffer fails the feed with `FeedFellBehindException` rather than losing a change.

## How it works (architecture)

**The write path.** Every write is one append to the write-ahead log, applied to the in-memory memtable;
flushing turns full memtables into immutable, sorted, checksummed tables, and background compaction keeps
merging those into fewer, larger ones:

```mermaid
flowchart TD
    W["put · delete · write(batch) · transaction"] --> WAL["WAL append (crc32c)"]
    WAL --> MEM["memtable (sorted)"]
    MEM -->|"full: memTableBytes"| FROZEN["frozen memtables"]
    FROZEN -->|"flush"| SST["SSTable (immutable, sorted, checksummed)"]
    SST --> C["background compaction"]
    C -->|"size-tiered: merge same-tier neighbors"| BIG["fewer, larger SSTables"]
    C -->|"leveled: push down through levels"| BIG
    SST -.->|"registered as live"| MAN["MANIFEST (crc-framed, rewritten atomically on open)"]
```

**The read path.** A point read checks the memtables first, then the tables from newest to oldest; within
a table, three in-memory checks narrow the read to one cached block:

```mermaid
flowchart TD
    GET["get(key)"] --> AM["active memtable"]
    AM -->|miss| FM["frozen memtables"]
    FM -->|miss| T["SSTables, newest to oldest"]
    T --> P["per table: key range check, then bloom filter, then the sparse index,<br/>down to one block (cached)"]
```

**Key layout for collections** (all collections share the one ordered keyspace):

```
record :  <name> 00 <id>                                  -> serialized value
index  :  <name> 01 <indexName> 00 <ordered value> <id>   -> id
```

A collection is therefore one contiguous key range (`name\0` to `name\1`), and an index is another, so
scans, prefix queries and index range queries are all plain ordered range scans.

**Directory-mode files**

```
00000007.sst     immutable sorted tables
00000012.wal     write-ahead logs (one per memtable)
MANIFEST         live-file log
LOCK             the single owner's claim (created at open, deleted at close)
*.tmp            in-flight files, deleted on open if orphaned
```

## Testing

```bash
./gradlew gate               # the quality gate for a change: spotless, detekt, tapmoc, kover, changelogCheck, jvmTest, strict Dokka
scripts/test-all.sh          # every test target this machine can run, with a PASS/FAIL summary
```

Most tests live in `commonTest` and run on every target; a few use a real disk and are JVM-only
(`jvmTest`: the golden databases, group commit and fsync behavior). Each suite target runs the same
tests: model comparisons against an in-memory map, torn WAL tails, parallel writers/flushes/compactions,
a crash-injection sweep that "loses power" after N operations and reopens (every acknowledged write must
be there), container scenarios for the single-file mode, query/put correctness against brute force, and
the housekeeping flows (migration, reindex, unique-index failure). Browser targets need Chrome and run
on an in-memory file system, and single-threaded targets interleave instead of running in parallel.

| Target | Status |
|---|---|
| JVM | Full suite passes (current code), including the crash-injection, format-compatibility and real-disk tests. Most benchmark numbers are from here. |
| Linux native (x64) | Full common suite passes (current code). Benchmarked: see [Performance](#performance). |
| Linux native (arm64) | The full common suite passes under the emulator the Kotlin/Native toolchain brings (the qemu user-mode interpreter), cross-linked on an x64 Linux host. Kotlin/Native has no aarch64 host, so the native suite cannot be compiled on ARM64 hardware itself. |
| JS (Node), wasm (Node) | Full common suite passes (current code). |
| JS (browser), wasm (browser) | Full common suite passes in headless Chrome, on an in-memory file system. A browser has no persistent storage backend yet. |
| macOS | The full common suite passes on a real Apple Silicon host. |
| Windows (mingw) | The full common suite passes on a real Windows host (`mingwX64Test` on NTFS): the common suites on the fake file system plus the mingw-only suite that certifies the Windows sharing shim end to end. |
| iOS | Compiles from the same common sources (cross-compiled on every CI run and by `scripts/test-all.sh`); the test suite itself has never been run on it — it needs a device or a simulator. |

**Where the suites run.** The GitLab pipeline is the gate and the publisher: it runs the quality gate
and the JVM and Linux x64 suites on a Linux runner, and cross-compiles every other Kotlin/Native target
so a target that stops compiling fails CI instead of surfacing at publish time. The rest of the matrix
runs on the [kmp-playground](https://github.com/cereda/kmp-playground) bed, on the machines GitLab's
Linux-only runners cannot provide: an Apple Silicon host (the macOS suite), a Windows host (the Win32
suite), a real ARM64 host (the JVM suite, since Kotlin/Native has no aarch64 host) and an emulated
ARM64 host (the native ARM64 suite, under the toolchain's own qemu). The node and browser suites run
there too — GitLab's image carries no Node and no Chromium, so those suites used to run only locally,
by hand. Every lane is free (the bed is a public repository) and the lanes' reports ride their runs.

The declared targets, and what each one is:

| Target | Gradle task | Storage backend | Notes |
|---|---|---|---|
| JVM | `jvmTest` | real file system, real disk (+ fake/in-memory in tests) | Java 11 bytecode; the crash, group-commit, golden and cross-process suites run here |
| Linux x64 / arm64 | `linuxX64Test` / cross-compile | real file system | the `linuxX64Test` suite runs on the Linux runners; the arm64 suite runs under the toolchain's own emulator |
| Windows (mingw) | `mingwX64Test` | real file system | `mingwTest` adds the shared-access shim certification; the suite runs on the bed's Windows host |
| macOS (Apple Silicon) | `macosArm64Test` | real file system | only `macosArm64` is declared; no `macosX64` target; the suite runs on the bed's Apple Silicon host |
| iOS (device + simulator) | cross-compile | real file system | `iosArm64` + `iosSimulatorArm64` only; no `iosX64` |
| JS | `jsNodeTest` (+ `jsBrowserTest`) | Okio's Node file system (Node); in-memory (browser) | single-threaded: parallelism interleaves |
| wasmJs | `wasmJsNodeTest` (+ `wasmJsBrowserTest`) | Okio's Node file system (Node); in-memory (browser) | single-threaded: parallelism interleaves |

**The golden databases are the format contract.** `treasuremap/src/jvmTest/resources/golden/` holds a directory-mode
database and a single-file one written by an earlier build; every run opens copies and checks them. The
Gradle precondition `checkGoldenDatabases` fails a run that starts without those files (restore them from
git; nothing to lose). If `GoldenTest` fails after an engine change, there is a backward-compatibility
bug to resolve or a reader/migration to add; regeneration (`scripts/make-golden.sh`) is a deliberate,
reviewed, committed act that must be accompanied by a version bump and a reader for the previous format.

## Crashes, corruption and recovery

**What a crash can and cannot do.** Kill the process at any instant (`kill -9`, a crash, the OOM killer)
and the database reopens with every write it acknowledged: the write-ahead log replays to its last intact
frame and a torn tail is discarded silently. What "acknowledged" means is the one durability decision you
make: `Durability.ProcessCrash` (the default) guarantees survival of *process* crashes but may lose the last
frames of a power cut; `Durability.PowerLoss` fsyncs every commit, so acknowledged writes survive the machine
dying too. Damage beyond that (a bad disk, a bit flip, a half-copied file) is caught by checksums: the read
or the open fails with `TreasureMapCorruptionException`. **A damaged database never silently answers with
wrong data.**

**Check the damage.** `db.verify()` reads every table end to end and reports a `TreasureMapIntegrity`:
`ok`, a list of `problems` (for example `"...sst: checksum mismatch"`), the table count and the
entry count. Reads of undamaged data keep working while damage exists: a checksum failure hits only the
block that carries it.

**Recover.** The ladder, honest first:

1. **Restore from your latest incremental backup** (`backupIncrementalTo`): the backup directory *is* an
   openable database. Open it, or copy its records into a fresh one. Nothing below beats having one.
2. **No backup? Salvage what reads.** Damage is usually one table's block. A full scan stops where the
   damage is; everything before it still reads. The recipe in
   [USAGE.md §20](USAGE.md#20-crashes-corruption-and-recovery) copies every readable record into
   a fresh database and always terminates, never returning wrong data on the way.
3. **Never** hand-edit the files (the checksums and the manifest cross-checks turn edits into certain damage)
   and never copy a live directory (use `backupTo`, which snapshots consistently).
4. **A crashed process leaves its `LOCK` behind on purpose.** The single-owner claim (an open refuses a second
   writer with `DatabaseLockedException`) cannot know who died, so it refuses rather than guess; whoever KNOWS
   the owner is dead (the restart script, the supervisor) deletes the lock file and opens again. Set
   `lockPolicy = LockPolicy.Off` only when you know a second writer cannot happen.

The full operator story with the salvage loop is in [USAGE.md §20](USAGE.md#20-crashes-corruption-and-recovery).

## Performance

Everything quoted here is measured; [Is this for you?](#is-treasuremap-right-for-you) ends with what the
ratios mean for a project, and the reasons behind every headline are stated right with the number. Read
ratios, not absolute figures and, before relying on any of them, watch the same data-to-cache ratio as
your own. The headlines, from our comparison harness (each comparison runs all engines in one JVM, on the
same machine, with the same keys and values) against RocksDB (JNI), SQLite and H2 MVStore on two laptops,
1 and 5 million records:

- lookups of keys that are **absent** ran about 5 to 8 times RocksDB's rate. A miss never touches the
  block cache: the tables' key ranges reject it in memory before any block is read, so the cost is a
  handful of comparisons and entries from the WAL-tolerant in-memory state; SQLite measured 17 to 27
  times slower, MVStore 5.5 to 15 times;
- ordered scans about 1.5 to 1.8 times RocksDB's rate, 100-row range scans about 2 to 2.2 times (the rows
  arrive sequential and LZ4-decompressed, and the scan is the format's native shape);
- **smallest on disk for compressible values** (12% below RocksDB, ~30% below MVStore, 4.5 times smaller
  than SQLite); for **incompressible** values it is the largest, about 1.5 times RocksDB (size-tiered
  compaction leaves several similar-sized tables resident at once, which costs nothing when values
  compress well);
- bulk load and cached random reads **within about 10% of RocksDB**; where MVStore keeps decoded pages as
  heap objects it is about 2.3 times faster while the data fits in the cache;
- where it is **behind**, the reasons: a cache-missing read pays its fill-in (7 to 25% behind RocksDB with
  the data beyond it), and a single write appends through the WAL alone: the unsynced single-`put` rate
  keeps level with RocksDB at 5M records and sat about 15% behind it at 1M in the same runs.

| Scenario (both engines in one JVM, same workload) | TreasureMap vs. RocksDB                | vs. SQLite           | vs. H2 MVStore                                |
|---------------------------------------------------|----------------------------------------|----------------------|-----------------------------------------------|
| lookups of **missing** keys                       | about **5 to 8x faster**               | 17 to 27x            | 5.5 to 15x                                    |
| ordered full scans                                | about **1.5 to 1.8x faster**           | 1.4 to 1.8x          | MVStore ahead while data fits the cache       |
| 100-row range scans                               | about **2 to 2.2x faster**             | 2.4 to 2.7x          | MVStore ahead while data fits the cache       |
| bulk load / cached random reads                   | about level (within 10%)               | several times faster | reads/scan gap mostly closes beyond the cache |
| on-disk size, compressible values                 | about **12% smaller**                  | 4.5x smaller         | ~30% smaller                                  |
| unsynced single writes                            | 14 to 16% slower (level at 5M records) | n/a                  | n/a                                           |
| **Native code required**                          | **none** (pure Kotlin)                 | C library via JNI    | none (on the JVM, heap-resident pages)        |


**Current numbers, JVM** (10 million records of 100 bytes with text-like values, default options):

| Measurement                                       | Rate                                                                                                        |
|---------------------------------------------------|-------------------------------------------------------------------------------------------------------------|
| bulk load, ascending keys, inside `db.write`      | about 1.5M records/s (the benchmark loop as a whole: about 1.0M/s)                                          |
| bulk load, random key order, whole benchmark loop | about 680k records/s                                                                                        |
| random point read, after compaction (one table)   | about 125k/s                                                                                                |
| read of a missing key                             | about 750k/s inside the tables' key ranges (bloom filters), over 1M/s outside them                          |
| `compactAll` of 10M entries                       | 7.3 s (1.4M entries/s)                                                                                      |
| size on disk                                      | 290 MiB for about 1.1 GB of values (ascending keys)                                                         |
| reopen                                            | tens of milliseconds                                                                                        |
| typed `putAll` with 2 indexes (100k documents)    | about 130k docs/s (163k at 300k; 123k in the baseline table)                                                |
| commits with `Durability.PowerLoss`               | 700/s with one writer, 4.8k/s with eight concurrent writers (group commit), 63k records/s in batches of 100 |

## Is TreasureMap right for you?

**Reach for it when you want:**

- one persistent store for **every Kotlin target**, with no JNI and no native library
  to bundle per platform;
- reads that often **miss** (existence checks, de-duplication), ordered scans and
  range scans, the strongest cases in the comparison;
- **small on disk** when values compress, and competitive bulk loads;
- a real **application-level API** without SQL: typed collections, indexes with an
  index-aware planner, transactions, snapshots, observable queries;
- **safety you can check**: checksums everywhere, atomic commits, crash-injection
  tests, a format contract the tests enforce;
- **one file** when you need one, switchable with a line.

**Reach for something else when you need:**

- the most mature engine at very large scale: RocksDB has leveled compaction, column
  families, reverse iteration, TTL and a large tuning surface;
- write-heavy random I/O or random reads over data far larger than memory (about 15%
  behind RocksDB on unsynced single writes at 1M records, level at 5M; 7 to 25% behind
  on cache-missing reads);
- SQL, joins, ad hoc queries, or several processes and writers on one database: use SQLite;
- the fastest reads and scans with everything on-heap on the JVM: H2 MVStore on data
  that fits in memory;
- space back from a portable file, or fast single-file writes (single-file mode serializes
  all file I/O through one lock: about 40% of the JVM's bulk-load rate);
- browser persistence (browser builds run on a user-supplied `FileSystem`; nothing
  survives a page reload).

**A fair summary.** TreasureMap is a good fit for Kotlin Multiplatform applications that want one embedded
store with typed collections and indexes, and which read ordered or look up keys that are often absent,
with competitive speed and nothing native to ship. It is not trying to replace RocksDB for very large
write-heavy services, SQLite for relational data, or an in-memory structure when the data fits in the heap.

## License

This project is licensed under the [New BSD License](https://opensource.org/licenses/BSD-3-Clause).

[Okio]: https://square.github.io/okio/
[kotlinx.coroutines]: https://github.com/Kotlin/kotlinx.coroutines
[kotlinx.serialization]: https://github.com/Kotlin/kotlinx.serialization
[atomicfu]: https://github.com/Kotlin/kotlinx-atomicfu
