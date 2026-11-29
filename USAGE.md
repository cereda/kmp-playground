# TreasureMap usage guide

This is the full guide; the short version lives in the [README](README.md). All examples are
adapted from the test suite (see the quick start in the README first).

## Contents

The guide follows the numbered sections below; the same order as the original documentation:

1. [Opening a database](#1-opening-a-database)
2. [Options](#2-options)
3. [Raw key-value API](#3-raw-key-value-api)
4. [Atomic batches](#4-atomic-batches)
5. [Range and prefix scans](#5-range-and-prefix-scans)
6. [Snapshots](#6-snapshots)
7. [Transactions](#7-transactions)
8. [Collections and CRUD](#8-collections-and-crud)
9. [Secondary indexes](#9-secondary-indexes)
10. [Queries](#10-queries)
    - [Typed conditions and automatic index selection](#typed-conditions-and-automatic-index-selection)
11. [Observing changes](#11-observing-changes)
12. [Schema versions, migrations and index maintenance](#12-schema-versions-migrations-and-index-maintenance)
13. [Custom serialization formats](#13-custom-serialization-formats)
14. [Maintenance and statistics](#14-maintenance-and-statistics)
15. [Single-file (portable) mode](#15-single-file-portable-mode)
16. [Using `TreasureMapFileSystem` on its own](#16-using-treasuremapfilesystem-on-its-own)
17. [Platform notes](#17-platform-notes)
18. [Errors](#18-errors)
19. [Backup and integrity verification](#19-backup-and-integrity-verification)
20. [Crashes, corruption and recovery](#20-crashes-corruption-and-recovery)
21. [Read-only opens (cross-process followers)](#21-read-only-opens-cross-process-followers)
22. [Filtering collections with DaFLKt](#22-filtering-collections-with-daflkt)

The guide ends with an [API reference (cheat sheet)](#api-reference-cheat-sheet).

## Usage guide

All examples run inside a coroutine (`suspend` context). `db` is a `TreasureMapDb`.

### 1. Opening a database

There is **one** way to open a database: describe *where it lives* with a `Storage`, and pass it to `treasureMap(...)`
(or `TreasureMapDb.open(...)`). Everything else (options, API) is identical whichever storage you choose.

```kotlin
// A) A directory of files. Created if needed. Any Okio FileSystem works.
val db = treasureMap(Storage.directory(FileSystem.SYSTEM, "/data/mydb"))

// B) ONE portable file (like SQLite). Created if needed.
val db = treasureMap(Storage.file(FileSystem.SYSTEM, "/data/app.tmap"))

// With options:
val db = treasureMap(Storage.directory(FileSystem.SYSTEM, "/data/mydb")) {
    cache = 128.mb
    durability = Durability.PowerLoss
}

// Same thing without the DSL helper:
val db = TreasureMapDb.open(Storage.file(FileSystem.SYSTEM, "/data/app.tmap".toPath()))

// Open, use, and always close:
treasureMap(Storage.directory(FileSystem.SYSTEM, "/data/mydb")).use { db -> /* ... */ }

// Or manage the lifetime yourself:
db.close()    // stops background work, closes files; unflushed data stays in the WAL and is recovered next open
```

A `Storage` knows what it owns. `Storage.file(...)` opens a [`TreasureMapFileSystem`](#16-using-treasuremapfilesystem-on-its-own)
container and `db.close()` shuts it down again; `Storage.directory(fs, path)` never closes a `FileSystem` you
passed in (so `Storage.directory(someContainer, "/")` leaves the container to you). Paths can be `String` or
Okio `Path`. New kinds of storage are new factories on `Storage`, not new entry points.

One process per database, and the database now ENFORCES it: an open claims a `LOCK` file next to the data
(created atomically, deleted at close, never touched again in between), and a second writing open fails with
[`DatabaseLockedException`](#18-errors) naming the file. A crashed process cannot release its claim, so the
recovery step belongs to whoever KNOWS the owner died: the restart script deletes the lock file and opens
again. `lockPolicy = LockPolicy.Off` opts out (only when a second writer cannot happen); see section 20 for
the full recovery story.

The enforcement is about *writers*: a read-only open never claims the `LOCK` and never refuses a writer, so
a second process CAN open the same database read-only (on Windows through an internal handle-sharing shim,
since Okio's Windows backend is stricter than the OS is). See section 21.

### 2. Options

```kotlin
treasureMap(Storage.directory(fs, "/data/mydb")) {
    memTable = 8.mb                       // alias of memTableBytes: size at which a memtable is flushed
    cache = 32.mb                         // alias of blockCacheBytes: LRU of decoded blocks, 0 disables
    blockBytes = 4096                     // target (uncompressed) data block size
    readHandlesPerTable = 4               // handles each table rotates block reads over (1 = single handle; lower on iOS-like open-file limits)
    bloomBitsPerKey = 10                  // ~1% false positives (validated range 1..32)
    compression = Compression.Lz4         // or Compression.None
    durability = Durability.ProcessCrash  // or Durability.PowerLoss
    dispatcher = Dispatchers.IO           // where blocking file I/O and background work run; call the db from this dispatcher to avoid a thread switch per call
    maxImmutableMemTables = 4             // writers wait when this many frozen memtables await flushing
    compactionMinMerge = 4                // merge when this many same-tier tables are adjacent...
    compactionMaxMerge = 10               // ...and at most this many at once
    lockPolicy = LockPolicy.Refuse        // the single-owner claim; .Off removes it (only when a second writer cannot happen)
    compactionStrategy = CompactionStrategy.SizeTiered   // or Leveled: disjoint levels, pushes down by size target
    flushParallelism = 2                  // frozen memtables written to tables at the same time
    compactionParallelism = 2             // compactions allowed to run at once (on disjoint tables)
    forceCompactionAt = 20                // compact even without a full tier above this table count
    writeStallAt = 40                     // writers wait at/above this table count
}
```

| Option | Default | Meaning |
|---|---|---|
| `memTableBytes` / `memTable` | 8 MB | Memtable size before flush. Larger = fewer, bigger tables, more RAM, longer WAL replay. Worst-case memory is about `(1 + maxImmutableMemTables) * memTable`. |
| `blockBytes` | 4096 | Data block size. Larger blocks compress better and load faster but cost more per point read (16 KiB blocks made random reads about 2.7x slower in the benchmarks). |
| `blockCacheBytes` / `cache` | 32 MB | Shared LRU of decoded blocks. |
| `readHandlesPerTable` | 4 | Handles to the same file that each table rotates its block reads over. On the JVM one handle lets only one cache miss read at a time. Each extra handle is an open file per table in directory mode (a cheap view in single-file mode); values below 1 count as 1. |
| `bloomBitsPerKey` | 10 | Bloom filter size; makes lookups of absent keys nearly free. |
| `compression` | `Lz4` | Per-block compression. |
| `durability` | `ProcessCrash` | `PowerLoss` fsyncs every commit, so acknowledged writes survive a power cut too (the durability ladder is in section 20). |
| `dispatcher` | `Dispatchers.Default` | I/O is blocking Okio; give it a thread pool suited to blocking work (`Dispatchers.IO` on JVM/Native). |
| `maxImmutableMemTables` | 4 | Flush backpressure threshold. |
| `compactionMinMerge`/`MaxMerge` | 4 / 10 | Size-tiered merge window. |
| `lockPolicy` | `Refuse` | The single-owner claim: the open creates a `LOCK` file next to the data (a sibling of the container in portable mode), deleted at close, never touched in between: nothing on the read or write paths. A second open fails with [`DatabaseLockedException`](#18-errors). `Off` removes the claim, for the cases where a second writer cannot happen. |
| `openMode` | `ReadWrite` | `ReadOnly` opens the database as a read-only cross-process follower: no `LOCK` claim, no writing capability, a snapshot of tables and WAL tail as of the open, refused in portable mode (see [section 21](#21-read-only-opens-cross-process-followers)). |
| `flushParallelism` | 2 | Frozen memtables turned into tables at the same time (they are still published oldest first). 1 = one at a time. |
| `compactionParallelism` | 2 | Compactions that may run at once, on disjoint sets of tables. 1 = strictly sequential. |
| `compactionStrategy` | SizeTiered | Or `Leveled`: level 1 and below stay key-range disjoint and each level pushes down past ten times its predecessor's size, so reads touch at most one table per level at the cost of more rewriting. |
| `forceCompactionAt` | 20 | Safety valve against read amplification. |
| `writeStallAt` | 40 | Hard write stall if compaction is far behind. |

The default memtable (8 MiB, up to 4 frozen) loads 10 million records at about 1.0M records/s with ascending keys and about 680k/s with random keys as the benchmark loop runs them (including its own building of keys and values), with no write stalls to speak of. Larger memtables did not help in the measurements; with random keys smaller ones were faster, because the skip list stays in the CPU cache.

**Sizing the block cache.** The cache holds *decoded* blocks, so size it to the decoded size of the data you read, not the
compressed size on disk (1M records of 100 bytes: about 33 MiB on disk, about 110 MiB decoded). A block-cache miss costs about
7 µs (read, checksum, LZ4), a hit costs almost nothing. In the benchmarks, raising the cache from 64 to 128 MiB for that dataset
halved the misses (133k to 70k per 200k reads) and raised random reads from about 190k/s to 337k/s on the JVM (167k to 261k/s
native). `db.stats()` reports `blockCacheHits` and `blockCacheMisses`: if misses are a large share of lookups and memory allows,
raise `cache`; if the hit rate is already above about 90%, a larger cache will not help. The default (32 MiB) is deliberately
modest.

Size helpers: `4.kb`, `16.mb`, `2.gb` (all `Long` bytes).

### 3. Raw key-value API

Keys and values are `ByteArray`. Keys are ordered by unsigned lexicographic byte comparison, which
for UTF-8 strings equals code-point order. Do not mutate arrays after passing them in.

```kotlin
val k = "user:42".encodeToByteArray()

db.put(k, "hello".encodeToByteArray())
val v: ByteArray? = db.get(k)          // null if absent
db.delete(k)
db.get(k)                              // null
```

**Reserved keys:** raw keys that begin with the byte `0xFF` are TreasureMap's internal catalog keyspace; writes to them are rejected with a `TreasureMapException`.

`TreasureMapDb` and `Snapshot` both implement `ReadableStore { get(key); scan(start, endExclusive) }`, so code
that only reads can accept either.

### 4. Atomic batches

A `WriteBatch` is applied atomically: after a crash, all of it is visible or none of it.

```kotlin
val batch = WriteBatch()
    .put("a".encodeToByteArray(), "1".encodeToByteArray())
    .put("b".encodeToByteArray(), "2".encodeToByteArray())
    .delete("old".encodeToByteArray())

println(batch.size)        // 3
db.write(batch)            // one WAL record, one atomic apply
```

### 5. Range and prefix scans

`scan` returns a `Flow<KeyValue>` over the half-open range `[start, endExclusive)`; `null` bounds are open.
Scans see a consistent view taken when collection starts. By default it walks keys in ascending key order;
with `descending = true` it walks the same range from its highest key down. The two walks see exactly the
same keys in opposite order, and both stream with constant memory (each storage tier has its own downward
walk, and they are merged top-down). Inside a transaction with staged writes the merged keyspace is
materialized as usual and walked down.

```kotlin
// everything
db.scan().collect { kv -> println("${kv.key.decodeToString()} = ${kv.value.decodeToString()}") }

// a range
db.scan(start = "k100".encodeToByteArray(), endExclusive = "k200".encodeToByteArray()).toList()

// a prefix: end bound is the prefix with its last byte incremented (':' + 1 == ';')
db.scan("user:".encodeToByteArray(), "user;".encodeToByteArray())
    .take(10)                         // standard Flow operators apply
    .collect { /* ... */ }

// the latest keys first: the range walked from its top
db.scan(descending = true).take(5).collect { kv -> println(kv.key.decodeToString()) }
```

For typed data prefer [collections](#8-collections-and-crud), which compute prefix bounds for you.

### 6. Snapshots

A snapshot is a frozen view. Writes after it is taken are invisible to it, and it never blocks writers.
Release is automatic when the block ends.

```kotlin
db.put("x".encodeToByteArray(), "old".encodeToByteArray())

db.withSnapshot { snap ->
    db.put("x".encodeToByteArray(), "new".encodeToByteArray())      // live db changes...

    println(snap.get("x".encodeToByteArray())?.decodeToString())    // old   (snapshot does not)
    println(snap.scan().toList().size)
}
println(db.get("x".encodeToByteArray())?.decodeToString())          // new
```

Collections, indexes and queries can read through a snapshot too (see below).
Taking a snapshot copies the active memtable (bounded by `memTableBytes`).

### 7. Transactions

`db.transaction { ... }` runs a block as **one atomic, serialized read-write transaction**.

- Reads inside see the transaction's own uncommitted writes (including scans).
- If the block throws, **nothing** is written.
- Every `db` / collection call inside the block, including from child coroutines, automatically
  joins the transaction through the coroutine context. No handle to pass around.
- Nested `transaction { }` calls join the outer one.
- Writers are serialized for the duration of the block, so keep it short.
  Do not call `flush()`, `compactAll()` or `close()` inside it.

```kotlin
val accounts = db.collection<Account>("accounts")

// Atomic transfer: either both balances change or neither does.
db.transaction {
    val from = accounts["alice"]!!
    val to   = accounts["bob"]!!
    check(from.balance >= 100) { "insufficient funds" }     // throws -> rolled back
    accounts["alice"] = from.copy(balance = from.balance - 100)
    accounts["bob"]   = to.copy(balance = to.balance + 100)
}

// Read-your-writes
db.transaction {
    accounts["carol"] = Account(50)
    println(accounts["carol"])                  // Account(balance=50): visible before commit
    println(accounts.all().count())             // scans include staged writes
}

// Return values and rollback
val result = runCatching {
    db.transaction {
        accounts["dave"] = Account(1)
        error("boom")                           // dave is NOT written
    }
}
```

Raw writes join too: `db.put(...)` / `db.write(batch)` inside a transaction are staged, not applied immediately.

### 8. Collections and CRUD

A `TreasureMapCollection<T>` is a namespaced, typed set of records backed by `kotlinx.serialization`
(ProtoBuf by default). Records are addressed by a `String` id. Collection names must not contain NUL.

```kotlin
@Serializable data class Account(val owner: String, val balance: Long)

val accounts = db.collection<Account>("accounts")
```

**Create**

```kotlin
accounts.insert("alice", Account("Alice", 1_000))      // fails with DuplicateIdException if "alice" exists
accounts["bob"] = Account("Bob", 250)                  // put / set: create OR overwrite (upsert)
accounts.putAll(mapOf(                                 // many at once, one atomic transaction
    "carol" to Account("Carol", 40),
    "dave"  to Account("Dave", 75),
))
```

**Read**

```kotlin
accounts["alice"]                         // Account? (null if absent)
accounts.getOrThrow("alice")              // throws NotFoundException if absent
accounts.getAll(listOf("alice", "bob"))   // Map<String, Account>; missing ids are simply absent
accounts.exists("alice")                  // Boolean   (same as  "alice" in accounts)
accounts.count()                          // Int, O(n): it walks the collection
accounts.isEmpty()
accounts.all().flow().collect { (id, acc) -> println("$id -> $acc") }   // everything, in id order
accounts.idPrefix("a").ids()             // the ids starting with "a"
```

**Update**

```kotlin
accounts.replace("alice", Account("Alice", 900))          // only if it exists; returns Boolean
accounts.update("alice") { it.copy(balance = it.balance + 100) }   // atomic read-modify-write; returns the new value or null if absent
accounts["alice"] = accounts["alice"]!!.copy(balance = 0)           // plain overwrite, NOT atomic with the read: prefer update { }
```

`update` runs in a transaction that holds the writer lock, so concurrent updates cannot be lost.

**Counters**

```kotlin
@Serializable data class Page(var hits: Long = 0, var visits: Long? = null)

val pages = db.collection<Page>("pages")
pages.increment("home", Page::hits)           // 1: var hits by +1, atomically; returns the new value
pages.increment("home", Page::hits, delta = 10)
pages.increment("home", Page::visits)         // a null field reads as 0
```

One record, one `var Long` (or `var Long?`) property, one atomic transaction: concurrent writers serialize
on the writer lock so no update is lost, an index on the property moves with the value, and a missing
record returns null without writing. Long overflow wraps, like any Long arithmetic. For anything beyond
one field, `update(id) { }` is the general read-modify-write.

**Per-record ttl**

```kotlin
sessions.put("token-1", token, ttl = 30.minutes)   // expires 30 minutes after this write
sessions.ttlOf("token-1")                          // the remaining time (null: no ttl, or expired)
sessions.purgeExpired()                            // physically deletes expired records; returns the count
```

An expired record is invisible to every reader (`get`, `exists`, `count`, queries, snapshots), even before
the space is reclaimed. The deadline is absolute wall-clock time (not the snapshot's own moment), a plain
`put` without a ttl clears the expiry like any overwrite, while `update`/`increment` keep it, and `delete`
/ `clear` remove the metadata with the record. The expiry lives in the collection's own metadata key space,
not in the record format, so no migration is involved. While a collection HAS ttl metadata, every scanned
row pays one extra point read of its expiry; `purgeExpired()` (and deleting records) reclaims the space.
Expiry alone does not notify observers (no write happens at the deadline); a purge is ordinary deletes and
does.

**Delete**

```kotlin
accounts.delete("bob")                    // fast, idempotent; no read when the collection has no indexes and no ttl
accounts.remove("bob")                    // like delete but returns whether the record existed
accounts.deleteAll(listOf("carol", "dave"))   // atomic
accounts.clear()                          // every record AND every index entry, in batches (not atomic as a whole)
```

**Several operations atomically.** Any mix of puts and deletes across any collections, indexes included,
goes in a [transaction](#7-transactions):

```kotlin
db.transaction {
    accounts.insert("erin", Account("Erin", 500))
    accounts.delete("alice")
    audit.put("t-1", Audit("moved to erin"))     // another collection, same atomic commit
}
```

**Reading through a snapshot**

```kotlin
db.withSnapshot { snap ->
    val a = accounts.get("alice", from = snap)
    val n = accounts.count(from = snap)
}
```

### 9. Secondary indexes

Declare indexes on the collection. They are maintained **atomically** with the record on every write: the
record and its index entries change together or not at all. An index is typed by the value it extracts, so
`between(30, 40)` on an `Int` index is checked at compile time.

```kotlin
@Serializable
data class Person(val name: String, val age: Int, val email: String, val tags: List<String> = emptyList())

val people  = db.collection<Person>("people")

val byAge   = people.index("age") { it.age }                         // TreasureMapIndex<Person, Int>
val byName  = people.index("name") { it.name }                       // TreasureMapIndex<Person, String>
val byEmail = people.index("email", unique = true) { it.email }      // unique constraint
val byTag   = people.indexMany("tag") { it.tags }                    // one entry per element
val adults  = people.index("adult") { if (it.age >= 18) true else null }   // null = leave out of the index

// Or configure them inline when creating the collection:
val people2 = db.collection<Person>("people2") {
    index("age") { it.age }
    indexMany("tag") { it.tags }
}
```

Supported index value types: `Byte`, `Short`, `Int`, `Long`, `Boolean`, `Float`, `Double`, `String`, `ByteArray`.
The encoding is chosen once, from the *declared* key type (not by looking at values), so an unsupported type is rejected
when you register the index, and changing a property to a type that encodes differently (for example `Int` to `Double`)
rebuilds its index automatically on the next open.
The encoding is order-preserving and self-delimiting (negative numbers sort correctly; strings may contain any
byte).

```kotlin
people["ada"]  = Person("Ada", 36, "ada@x.org", listOf("math", "uk"))
people["alan"] = Person("Alan", 41, "alan@x.org", listOf("math"))

// Uniqueness is enforced inside the transaction that performs the write:
try {
    people["imposter"] = Person("Fake", 20, "ada@x.org")
} catch (e: TreasureMapException) {
    println(e.message)          // unique index 'email' violated by value ada@x.org
}

// Updates move index entries atomically
people.update("ada") { it.copy(age = 37) }
byAge.eq(36).ids()              // []
byAge.eq(37).ids()              // [ada]
```

**Indexes on properties.** Registering an index with a property reference names it after the property and lets
[typed conditions](#typed-conditions-and-automatic-index-selection) use it automatically:

```kotlin
val people = db.collection<Person>("people") {
    index(Person::age)                       // TreasureMapIndex<Person, Int>, named "age"
    index(Person::email, unique = true)
    indexMany(Person::tags)                  // one entry per element
}
```

**Adding an index to a collection that already has data.** Index definitions live in code, not in the
file. After registering a new index, build entries for existing records:

```kotlin
val byDomain = people.index("domain") { it.email.substringAfter('@') }
people.reindex()                // rewrites index entries from the records; not atomic, run it while nothing else writes
```

### 10. Queries

A `Query<T>` is a lazy, immutable description of "which records, in what order". Builder calls return a new
query; nothing runs until a *terminal* operation (`toList()`, `count()`, `flow()`, ...).

**Where queries come from**

```kotlin
people.all()                       // every record, in id order
people.idPrefix("a")               // ids starting with "a"
people.where { it.age >= 40 }      // shorthand for all().where { ... }

byAge.eq(37)                       // index exact match
byAge.between(30, 40)              // inclusive on both ends
byAge.atLeast(50)
byAge.atMost(18)
byAge.oneOf(listOf(20, 70))        // any of several values
byAge.all()                        // every indexed record, in index order (value, then id)
byName.startsWith("Al")            // String indexes: prefix search
byTag.eq("math")                   // multi-valued index lookup
```

**Refining**

```kotlin
people.all()
    .where { it.age >= 18 }                      // arbitrary predicate on the decoded record; several calls are ANDed
    .where { "math" in it.tags }
    .orderBy { it.name }                         // sort; call again to add tie-breakers
    .orderBy(descending = true) { it.age }
    .skip(20).limit(10)                          // paging; or .page(number = 2, size = 10)
```

`orderById(descending)`, `reversed()` and `page(n, size)` are also available. Ordering that the source can
serve itself **streams**: `orderById` on a plain scan, `reversed()` on a plain or index source, and `orderBy`
on the very property the source's index is registered from (`people.index(Person::age)` makes
`people.index(Person::age).all().orderBy(Person::age)` constant-memory, descending included, with equal
values coming back in id order). The last of these needs an index whose key kind is `Int`/`Long` or `Boolean`: the raw key walk IS that
ordering, so no comparison at all. An `orderBy` on a string or double index keeps
sorting in memory. Everything else (a selector `orderBy`, several `orderBy` keys, `reversed()` over a custom
sort, `or`) sorts its matches in memory as before.

The **skip window is served by the source** on every shape that streams (and on any unfiltered, unordered
query): the skipped rows are counted as raw keys, without decoding them or fetching their records, so paging
deeply (`page(40, 20)`) no longer pays for the pages before it. With `where { }` filters the window drops
after the filter as before. `explain()` marks it: `skip 20 (served by the source: keys only)`.

**Combining conditions**

```kotlin
byAge.between(30, 60) and byTag.eq("uk")         // records matched by BOTH (keeps the left query's order)
byAge.eq(20) or byTag.eq("uk")                   // records matched by EITHER (result in id order)
(byAge.atLeast(50) or byAge.atMost(18)).where { it.email.endsWith(".org") }.orderBy { it.name }
```

**Running a query**

```kotlin
val q = byAge.between(30, 60).where { "math" in it.tags }.orderBy { it.name }.limit(20)

q.toList()          // List<Pair<String, Person>>   (id, record)
q.values()          // List<Person>
q.ids()             // List<String>
q.select { it.name }                  // projection: List<String>
q.first()           // Pair<String, Person>; throws NoSuchElementException if nothing matches
q.firstOrNull()     // or null
q.count()           // Int
q.any()             // Boolean
q.fold(0) { acc, p -> acc + p.age }   // aggregate
q.flow()            // Flow<Pair<String, Person>>: collect lazily, combine with any Flow operator
q.from(snapshot)    // run the same query against a snapshot instead of live data
q.explain()         // text description of how it runs (index vs scan, filters, streamed or in-memory sort)
```

**Queries that change data**

```kotlin
people.where { it.age < 18 }.update { it.copy(tags = it.tags + "minor") }   // returns how many were updated
people.where { it.email.endsWith(".invalid") }.delete()                     // returns how many were deleted
```

Both run in one atomic transaction (index entries included) and evaluate the query inside it.

**Counters**

```kotlin
pages.increment("home", Page::hits)           // var hits: Long by 1; returns the new value (1)
pages.increment("home", Page::hits, delta = 10)
pages.increment("home", Page::visits)         // var visits: Long?; a null field reads as 0
```

One record, one `var Long` (or `var Long?`) property, one atomic transaction: concurrent writers
serialize on the writer lock so no update is lost, an index on the property moves with the value,
and a missing record returns null without writing anything. For anything beyond one field,
`update(id) { }` is the general read-modify-write.

**How a query runs.** The evaluation order is fixed, whatever order you call the builders in:

```
source (scan, index range, AND/OR)  →  where filters  →  ordering  →  skip  →  limit
```

- A *source* is either a range scan of the collection (id order) or of one index (value order).
  With the lambda-based `where { ... }` **there is no automatic index selection**: you choose the index by starting the
  query from it, because TreasureMap cannot see inside a lambda. Use [`find` with typed conditions](#typed-conditions-and-automatic-index-selection)
  to have the planner choose.
- Without ordering, results **stream** with constant memory. So do, wherever the source can serve the order
  itself: `reversed()` on a plain source (the scan runs backwards from the top), `orderById` on a scan
  (the scan already is id order), and `orderBy` on precisely the property the source's index serves
  (including descending, where equal values come back in id order). Everything else (a selector `orderBy`,
  several keys, `reversed()` over a custom sort) materializes the matching records in memory.
- `skip`/`limit` windows are evaluated where they are cheapest: on the streamed shapes (and on any
  unfiltered, unordered source) the skipped rows are counted as raw keys: `page(40, 20)` reads the keys
  of the skipped rows but decodes and fetches only the page itself. With filters the window drops after
  them, as the fixed evaluation order says.
- `and` streams the left query and holds the *right* query's ids in a set; `or` holds both result sets.

Queries compose with ordinary Flow operators via `flow()`:

```kotlin
byAge.all().flow()
    .filter { (_, p) -> "math" in p.tags }
    .map { (id, p) -> "$id:${p.name}" }
    .collect(::println)
```

#### Typed conditions and automatic index selection

A `where { it.age >= 18 }` lambda is opaque: TreasureMap can only run it on every record. A **condition** written with
property references can be *inspected*, so [`find`] chooses an index for you:

```kotlin
val people = db.collection<Person>("people") {
    index(Person::age); index(Person::name); indexMany(Person::tags)
}

people.find(Person::age gte 18)
people.find { (Person::age between 30..40) and (Person::tags contains "math") }
people.find { (Person::name startsWith "Al") or (Person::age gt 65) }
people.find(!(Person::age lt 18))

people.find { Person::age gte 18 }.orderBy(Person::name).page(0, 20).toList()   // it is an ordinary Query
people.all().where(Person::age gte 18)                                           // conditions also work as filters
```

| Operator | Meaning | Uses an index |
|---|---|---|
| `p eq v` / `p neq v` | equals / not equals (a null counts as not equal) | `eq` yes, `neq` no |
| `p gt v`, `gte`, `lt`, `lte` | comparisons | yes (inclusive range, then an exact re-check) |
| `p between a..b` | both ends included | yes |
| `p isIn listOf(...)` | equals one of the values | yes |
| `p startsWith "Al"` | string prefix | yes |
| `p contains x` | a collection property has this element | yes (needs `indexMany`) |
| `p.isNull()` / `p.isNotNull()` | null checks | no |
| `a and b`, `a or b`, `!a`, `allOf(...)`, `anyOf(...)` | combinators | see below |

**How the planner decides.** For `and` it drives the query with the most selective indexed comparison
(equality, then `isIn`, `startsWith`, `between`, then open ranges) and **intersects the other conjunct's
index**: the driven scan's candidates are pruned, before any record is fetched, by the ids the other
conjunct's own index matches (read as keys only). One shape is answered without any intersection: an `and`
of TWO range comparisons over the SAME property (`age gte 18 and age lt 30`, any strictness mix) is one
interval: the planner drives the interval itself, which is orders of magnitude cheaper than driving one
open range and pruning it. For `or` it needs *every* branch to be indexed and takes
the union of the index ranges. Anything else (`neq`, `!`, null checks, properties without an index) falls
back to scanning the collection. `explain()` shows the plan:

```kotlin
println(people.find { (Person::age gte 18) and (Person::name startsWith "Al") }.explain())
// index 'name' starts with 'Al'
//   prune: candidates limited by the other index condition (read as keys)
//   filter: 1 predicate(s) on decoded records
```

**An index can only make a query faster, never change its answer.** The planner's index range is always a superset
of the matches, and the *whole* condition is re-checked on every candidate. A randomized test checks 400 generated
condition trees against brute-force evaluation. Without `orderBy` the order of the results is unspecified: it follows
the chosen index (or the id order for a scan), so add `orderBy(...)` when order matters.

**Number encodings worth knowing**

- `-0.0` and `0.0` are the same index key: equal in Kotlin, so equal in the index. Either spelling finds both records.
- Every NaN bit pattern encodes as one canonical value, which sorts after +infinity; `eq(Double.NaN)` finds NaN
  records (the match is by encoding, since `NaN != NaN`), while ranges never contain them.
- Integers and doubles share one ordering scheme (sign bit flipped, big-endian), so negative numbers sort correctly.

**Things to know**

- **Parenthesize the operands of `and` / `or`.** Infix calls chain from left to right with equal precedence, so
  `Person::age gte 18 and Person::name eq "x"` is read as `((Person::age gte 18) and Person::name) eq "x"`, which does
  not compile. Write `(Person::age gte 18) and (Person::name eq "x")`. (A range such as `30..40` after `between` needs no parentheses.)
- The left side must be a **property of the record class** (`Person::age`). For anything computed (`it.name.length > 3`)
  use the lambda form `where { ... }`; it works on the same query, it just cannot use an index.
- Properties can be **nullable**. Comparisons against `null` are false (`neq` is true), `isNull()` / `isNotNull()` test for it,
  and records with a null in an indexed property are simply absent from that index.
- `orderBy(Person::name)` also takes a property, nullable ones included: nulls come first when ascending and last when `descending`.
- `query.where(condition)` filters any existing query by a condition; `find` is `all()` plus the planner.

**Building a condition from optional fields**, such as a search form: `allOf(...)` with nothing in it matches everything.

```kotlin
suspend fun search(minAge: Int?, tag: String?, namePrefix: String?): List<Person> {
    val filters = listOfNotNull(
        minAge?.let { Person::age gte it },
        tag?.let { Person::tags contains it },
        namePrefix?.let { Person::name startsWith it },
    )
    return people.find(allOf(*filters.toTypedArray()))     // indexes are chosen from whatever was filled in
        .orderBy(Person::name)
        .limit(50)
        .values()
}
```

**A complete example**

```kotlin
@Serializable data class Person(val name: String, val age: Int, val email: String, val tags: List<String> = emptyList())

val db = treasureMap(Storage.directory(FileSystem.SYSTEM, "/data/people"))
val people = db.collection<Person>("people") {
    index(Person::age)
    index(Person::name)
    indexMany(Person::tags)
}
people.putAll(mapOf(
    "ada" to Person("Ada", 36, "ada@x.org", listOf("math", "uk")),
    "bob" to Person("Bob", 20, "bob@x.org"),
    "cy"  to Person("Cy", 55, "cy@x.org", listOf("math")),
))

people.find { (Person::age gte 30) and (Person::tags contains "math") }.orderBy(Person::age).ids()   // [ada, cy]
people.find(Person::name startsWith "B").values()                                                  // [Person(Bob...)]
people.find { (Person::age lt 25) or (Person::tags contains "uk") }.orderById().ids()               // [ada, bob]
people.find(!(Person::age lt 50)).ids()                                                             // [cy] (a scan: nothing to index)
```

### 11. Observing changes

Queries, single records and raw key ranges can be **observed**: you get the current result immediately, and a new
one every time a write could have changed it. This is what reactive UIs (Compose, SwiftUI via a Flow adapter)
want, and it needs no polling.

```kotlin
// A query: re-emits when the matching set changes. Identical consecutive results are suppressed.
byAge.between(30, 50).observe().collect { rows -> render(rows) }          // Flow<List<Pair<String, Person>>>

people.where { it.age >= 18 }.orderBy { it.name }
    .observeValues()                                                       // Flow<List<Person>>
    .collect { adults -> showList(adults) }

people.where { it.age >= 18 }.observeCount().collect { badge.text = "$it" }   // Flow<Int>, emits only when the count changes

// One record: null while it does not exist, the new value after every change, null again after a delete.
people.observe("ada").collect { person -> show(person) }                   // Flow<Person?>

// Raw keys:
db.observe(start = "user:".encodeToByteArray(), endExclusive = "user;".encodeToByteArray())   // Flow<List<KeyValue>>
db.observeKey("settings".encodeToByteArray())                              // Flow<ByteArray?>
db.watch(start, end)                                                       // Flow<Unit>: just "something changed"
```

How it behaves:

- **No missed changes.** An observer registers *before* its first read, and wakes up by re-reading the current state,
  so a commit can never slip between "read" and "listen". Several commits in quick succession may be coalesced
  into one emission; use `debounce` / `conflate` from kotlinx.coroutines if you want more control.
- **Transactions emit once**, with the whole transaction applied, never half of it.
- **Precision is by key range, not by row.** A query depends on the key ranges it reads (the collection's records,
  plus the index range for index queries). A write inside those ranges triggers a re-read, and
  `distinctUntilChanged` hides re-reads that did not change the result. Writes to other collections do not wake it.
- **Only live queries can be observed.** `from(snapshot)` is rejected: a snapshot never changes.
- **Cancellation unregisters** the observer; closing the database completes every observer flow.
- Observers cost one `Channel` each plus a range check per commit, so thousands are fine, but it is not free:
  cancel flows you no longer need.

**The change feed: every change, in order**

Observing re-reads state; a *feed* delivers the changes themselves, which is what a sync or replication
destination wants:

```kotlin
// Flow<Change>: key, the committed value (null = deleted), and the commit number.
// Nothing is emitted for the current state: register the collector first, then read the range once
// for a full sync, and apply the changes as they arrive.
val feed = launch {
    db.changes(start = "user:".encodeToByteArray(), endExclusive = "user;".encodeToByteArray())
        .collect { change -> ship(change) }
}
```

- **In commit order, never coalesced**: one emission per change (a transaction emits all of its changes
  with one shared commit number).
- **Range-filtered per change**; the raw byte keys are the feed's vocabulary, so collections and the raw
  API share one feed.
- **A slow consumer is failed, not throttled.** Each subscriber holds a bounded buffer (`capacity = 1024`
  by default); when a consumer falls further behind, the feed fails with `FeedFellBehindException` instead
  of dropping a change: re-read the range and start a new feed.
- The flow ends when the database is closed; cancelling the collector unregisters it.

### 12. Schema versions, migrations and index maintenance

TreasureMap remembers, inside the database, which **schema version** and which **indexes** each collection was last
written with (a small *catalog* in the reserved key range that starts with byte `0xFF`; raw keys starting with
`0xFF` are reserved). The first time a collection is used in a session, it is synchronized with that catalog
automatically, in one transaction, so a failure leaves the database untouched.

**Indexes follow your code**

```kotlin
val people = db.collection<Person>("people")
val byAge  = people.index("age") { it.age }
val byName = people.index("name") { it.name }      // new in this release of your app? it is backfilled on first use
```

| What the catalog finds | What happens |
|---|---|
| an index you registered that is new | it is built from the existing records |
| an index whose `version` or `unique` changed | it is rebuilt |
| a stored index you no longer register | its entries are deleted |
| a unique index over existing duplicates | opening fails with a `TreasureMapException`; nothing is changed |

The extraction lambda itself cannot be stored or compared, so **bump `version` when you change what an index
extracts**:

```kotlin
val byDecade = people.index("age", version = 2) { it.age / 10 }     // was { it.age }: version 2 forces a rebuild
```

You no longer need to call `reindex()` after adding an index (it still exists for repairs).

**Schema migrations.** When the shape of the stored class changes incompatibly (a renamed field, a changed type),
give the collection a `schemaVersion` and describe how to upgrade each older version:

```kotlin
@Serializable data class PersonV1(val name: String, val age: Int)                       // how it used to look
@Serializable data class Person(val name: String, val age: Int, val city: String)       // how it looks now

val people = db.collection<Person>("people", schemaVersion = 2) {
    migrateFrom<PersonV1>(version = 1) { old -> Person(old.name, old.age, city = "unknown") }
}
```

- On the first use, if the stored version is **lower**, the matching `migrateFrom` rewrites every record and all
  indexes are rebuilt. Each old version you still want to support needs its own `migrateFrom` mapping *directly to the
  current class*. Missing one fails with a clear message.
- If the stored version is **higher** than your code's (an older app opening newer data), opening fails instead
  of misreading the data.
- A migration is atomic. Because it runs in one transaction it holds the affected records in memory, so very large
  collections need memory proportional to their size while migrating.
- Additive changes that your serialization format tolerates (a new field with a default, in ProtoBuf) need **no**
  migration and no version bump.

### 13. Custom serialization formats

Any `kotlinx.serialization.BinaryFormat` works. For example CBOR (add `kotlinx-serialization-cbor` to
your dependencies):

```kotlin
val people = db.collection<Person>("people", format = Cbor)
```

**Schema evolution** is up to the format. With ProtoBuf, give fields stable `@ProtoNumber`s and default
values so old records keep decoding as the class evolves:

```kotlin
@Serializable
data class Profile(
    @ProtoNumber(1) val name: String,
    @ProtoNumber(2) val age: Int = 0,          // added later; old records decode with the default
)
```

### 14. Maintenance and statistics

```kotlin
db.flush()          // freeze the active memtable and wait until everything is in SSTables
db.compactAll()     // flush, then merge every table into one (drops tombstones and old versions)
db.sync()           // fsync the write-ahead log (explicit commit point with Durability.ProcessCrash)

val s = db.stats()
println("${s.tables} tables, ${s.tableBytes} bytes on disk, " +
        "${s.memTableBytes} bytes in memtables, ${s.immutableMemTables} frozen")

// Is background work keeping up? Writers that had to wait, and how long:
println("${s.writeStalls} stalls, ${s.writeStallMillis} ms waited, ${s.tableStalls} of them on the table count")
// Write amplification of the table files (the log is extra):
println("${(s.bytesFlushed + s.bytesCompacted) * 10 / s.bytesFlushed / 10.0}x")
// With Durability.PowerLoss: commits per fsync (average group size)
println("${s.commits} commits, ${s.walSyncs} fsyncs")
```

Background flush and compaction run on their own; you rarely need these except before taking a backup
or measuring file size.

### 15. Single-file (portable) mode

```kotlin
val db = treasureMap(Storage.file(FileSystem.SYSTEM, "/data/app.tmap")) { memTable = 4.mb }
// ...use exactly the same API...
db.close()                       // commits (fsync) and closes the one file
```

- **Write in batches.** Every single `put` also commits the container's directory (the WAL handle publishes its size after each
  append), so single puts run about 2.6x slower than in directory mode (35k/s against 93k/s on the JVM in the benchmarks). Batches
  and transactions pay that once per batch and run at full speed.
- **Everything** (tables, WAL, manifest) lives inside that one file, so you can copy, email or sync it
  as a unit. Close the database first (or copy while it is closed).
- Free space inside the file is reused after deletes and compaction. **The file never shrinks**; to
  reclaim space, back the database up into a fresh file (`db.backupTo`, section 19).
- Each WAL write also publishes a directory record, so every single write costs about 22 µs more than in directory mode (about
  30k single writes per second, against 90k to 100k). Use batches and transactions for bulk loads.
- All file I/O goes through one lock in this mode, so flushes, compactions and the writer queue behind each other: on the JVM a bulk
  load runs at about 40% of the directory-mode rate (on Native it is within a few percent). Prefer directory storage for write-heavy
  workloads and large databases.
- For power-loss safety use `Durability.PowerLoss`. Concurrent commits do not share fsyncs in this mode (section 20), so batch your writes.
- It is the same engine: indexes, transactions, snapshots, compression all work unchanged.

### 16. Using `TreasureMapFileSystem` on its own

The container is a general-purpose Okio `FileSystem` that lives inside one file. You can use it for
anything that speaks Okio:

```kotlin
val container = TreasureMapFileSystem.open(FileSystem.SYSTEM, "/data/bundle.tmap".toPath())

container.createDirectory("/data".toPath())
container.write("/data/readme.txt".toPath()) { writeUtf8("hello") }

println(container.read("/data/readme.txt".toPath()) { readUtf8() })     // hello
println(container.list("/data".toPath()))                               // [/data/readme.txt]

container.atomicMove("/data/readme.txt".toPath(), "/data/README".toPath())
container.delete("/data/README".toPath())

container.shutdown()      // commit (fsync) and close the host file
```

It supports regular files and directories, `openReadOnly` / `openReadWrite` handles, sinks and sources,
atomic move and delete. It does not support symlinks. Thread-safe within one process.

You can also run the database on it explicitly:

```kotlin
val db = treasureMap(Storage.directory(container, "/"))     // db.close() does NOT shut the container down in this form
```

(`Storage.file(...)` does the open and the shutdown for you.)

### 17. Platform notes

| Target | Notes |
|---|---|
| **JVM** | `FileSystem.SYSTEM`. Use `dispatcher = Dispatchers.IO`. |
| **Linux / macOS / iOS / mingw** | `FileSystem.SYSTEM`. iOS: place files in the app container directory. |
| **Kotlin/JS (Node)** | Add `com.squareup.okio:okio-nodefilesystem` and use its `NodeJsFileSystem` (the library itself needs no file-system artifact: it uses whatever `FileSystem` you pass in). Check Okio's docs for the current class name. |
| **Kotlin/JS (browser), wasmJs** | No real file system. Supply an Okio `FileSystem` that is backed by memory (e.g. `FakeFileSystem` from `okio-fakefilesystem`) or your own IndexedDB-backed implementation. Portable mode makes this easy: persist the single container however you like. |
| **Android** | Not a declared target. The JVM artifact can be used on Android. |

In-memory database (tests, caches, browser):

```kotlin
val db = treasureMap(Storage.directory(FakeFileSystem(), "/mem"))
```

Note `FakeFileSystem` is not thread-safe; on multi-threaded targets wrap it or keep to one thread.
TreasureMap itself does not need any platform-specific code.

### 18. Errors

```kotlin
try {
    db.get(key)
} catch (e: TreasureMapCorruptionException) {
    // checksum mismatch, bad magic, truncated file: the data on disk is damaged
} catch (e: DuplicateIdException) {
    // insert() of an id that exists   (e.id)
} catch (e: NotFoundException) {
    // getOrThrow() of an id that does not exist   (e.id)
} catch (e: DatabaseLockedException) {
    // another writer owns this database (the open's LOCK claim); see sections 1 and 20
} catch (e: TreasureMapException) {
    // other database failures: unique-index violation, background flush/compaction failure,
    // database closed. A background failure puts the db in a failed state: later operations
    // rethrow it (wrapped), and the next open recovers from the WAL.
}
```

`TreasureMapCorruptionException`, `DuplicateIdException`, `NotFoundException` and `DatabaseLockedException`
are subtypes of `TreasureMapException`. I/O errors from Okio surface as `okio.IOException`.

### 19. Backup and integrity verification

`backupTo` writes the whole database (records, index entries and the catalog) as one portable file,
reading through a consistent snapshot (writers keep working during the copy). The backup IS a database:
open it with `TreasureMapDb.open(Storage.file(...))`. Because the copy drops tombstones and dead space,
it is also the way to shrink a portable file that grew:

```kotlin
db.backupTo(FileSystem.SYSTEM, "/backups/db-2026-10-30.tmap".toPath())
// ... later, on any target:
val restored = TreasureMapDb.open(Storage.file(FileSystem.SYSTEM, "/backups/db-2026-10-30.tmap".toPath()))
```

> [!note]
> A backup of a SMALL database carries the container's allocation slack (a few hundred KiB of file-growth
> headroom); the "smaller than the source" property shows on real data sizes, where tombstones and dead
> space dominate.

`verify` reads everything back and reports what is broken: every table block re-read and checksum-verified,
every entry decoded, footer counts cross-checked, and every manifest-recorded file present on disk:

```kotlin
val report = db.verify()
if (!report.ok) {
    report.problems.forEach { println(it) }   // e.g. "/data/db/00000048.sst: checksum mismatch"
} else {
    println("${report.tables} tables, ${report.entries} entries, all clean")
}
```

It never throws for damaged data (the problems come back in the report); it throws only when the database
cannot be read at all. Combine both for a backup you can trust: back up, open the backup, `verify()` it.

**Incremental backups**

`backupIncrementalTo` backs the database up into a DIRECTORY instead of one file, and repeated calls copy
only what changed:

```kotlin
db.backupIncrementalTo(FileSystem.SYSTEM, "/backups/db".toPath())     // first call: every table
db.backupIncrementalTo(FileSystem.SYSTEM, "/backups/db".toPath())     // later: flush + new tables only
```

Each call flushes (the backup holds the state as of that flush; later writes belong to the next
incremental), copies the manifest's immutable table files the target does not have yet, deletes the
target's tables that compaction has since merged away, and atomically replaces the target's manifest.
Writers keep working during the copy. The target IS a database directory; restoring is opening it:

```kotlin
val restored = treasureMap(Storage.directory(FileSystem.SYSTEM, "/backups/db"))
```

A partial copy cannot corrupt anything: table files land through a temporary name and an atomic move, and
the manifest is swapped only after every table it names is complete. Keep one target per database; it is
not a way to merge two databases.

### 20. Crashes, corruption and recovery

**What a crash can and cannot do.** Kill the process at any instant (`kill -9`, a crash, the OOM killer)
and the database reopens with every write it acknowledged: the write-ahead log replays to its last intact
frame and a torn tail is discarded silently. What "acknowledged" means is the one durability decision you
make: `Durability.ProcessCrash` (the default) guarantees survival of *process* crashes but may lose the last
frames of a power cut or a kernel panic; `Durability.PowerLoss` fsyncs every commit, so acknowledged writes
survive the machine dying too (at fsync cost; group commit amortizes it for concurrent writers, in directory
mode only, in single-file mode every commit serializes on the container's lock and fsyncs never share). Damage beyond that (a corrupt disk, a bit flip, a half-copied
file) is caught by checksums: the read (or the open) fails with `TreasureMapCorruptionException`. **A damaged
database never silently answers with wrong data.**

**Checking a database's health.** `db.verify()` reads every table end to end and reports:

```kotlin
val report = db.verify()
if (!report.ok) {
    println(report.problems)  // e.g. ["/data/db/00000045.sst: checksum mismatch"]
}
println("${report.tables} tables, ${report.entries} entries")
```

Run it after a suspicious event (a power cut under `ProcessCrash`, a full disk, a copy that went wrong) and
before taking a backup of a database you no longer trust. Reads of undamaged data keep working while damage
exists: a checksum failure hits only the block that carries it.

**Recovering a broken database.** The ladder, honest first:

1. **Restore from your latest incremental backup** (`backupIncrementalTo`, section 19): the backup directory
   *is* an openable database; open it, or copy its records into a fresh one. This is why you schedule backups;
   nothing below beats having one.
2. **No backup? Salvage what reads.** Damage is usually localized to one table's block. A full scan stops
   where the damage is; everything before it (and everything in other tables; point reads and bounded scans
   skip nothing) still reads. The recipe below copies every readable record into a fresh database and always
   terminates: when the scan hits the damage, it resumes from the last key that read, bumped past its own
   prefix, one pass per step, never returning wrong data on the way.

   ```kotlin
   val broken = treasureMap(Storage.directory(fs, "/broken"))
   val healed = treasureMap(Storage.directory(fs, "/salvaged"))

   var start: ByteArray? = null
   while (true) {
       var last: ByteArray = start ?: ByteArray(0)
       try {
           broken.scan(start).collect { kv ->
               healed.put(kv.key, kv.value)   // values are the encoded records; a raw copy keeps them exact
               last = kv.key
           }
           break                              // the scan reached the end: done
       } catch (e: TreasureMapCorruptionException) {
           // resume past the damaged block: take the last key that read, bump its last non-0xFF byte and
           // truncate there: the smallest position that certainly sorts after everything just lost (a byte
           // carry may step over a range; this is salvage, not surgery). Each pass either copies keys or
           // moves the start forward; the loop always terminates. If even the first record fails, there is
           // nothing to stand on: restore from a backup, or salvage with point reads.
           val cut = last.indexOfLast { b -> b != 0xFF.toByte() }
           if (cut < 0) throw e
           start = last.copyOf(cut + 1).also { it[cut] = (it[cut] + 1).toByte() }
       }
   }
   ```

3. **What not to do.** Never hand-edit the files (the manifest cross-checks the tables' counts and the
   checksums cross-check everything else; an edit only converts recoverable damage into certain damage);
   never copy a live directory (use `backupTo`/`backupIncrementalTo`, which snapshot consistently). Opening
   one database from two processes is no longer a mistake you CAN make: the open claims a `LOCK` file
   (created atomically, deleted at close, never touched again until then: zero cost on the read and write
   paths), and a second writing open fails with `DatabaseLockedException` naming it. A crashed process leaves
   the claim behind: whoever KNOWS the owner died (the restart script, the supervisor) deletes the lock
   file and opens again; the library cannot tell a dead owner from a live one and refuses to guess.
   `lockPolicy = LockPolicy.Off` opts out of the claim entirely (only when a second writer cannot happen).
   Read-only opens are the deliberate exception: a follower never claims the `LOCK` (section 21), because
   a reader cannot race the manifest or the WAL.

The safety of all of this is the crash tests' contract: the suites cut the power mid-write and reopen over and
over, and every acknowledged write must still be there.

### 21. Read-only opens (cross-process followers)

A second process can open the same database **read-only** while the writer holds it: a monitoring job, a
reporting process, a browser-side viewer. It works with `openMode = OpenMode.ReadOnly`:

```kotlin
val follower = treasureMap(Storage.directory(fs, "/data/mydb")) {
    openMode = OpenMode.ReadOnly
}
val report = follower.verify() // and reads, scans, snapshots, backups FROM the follower
follower.close()               // the writer never noticed
```

What it is, precisely:

- **No `LOCK` claim.** Writing opens claim the database; read-only opens never touch the lock file, never
  create it, and are never refused by it. A reader cannot race the manifest or the write-ahead log; that
  is why the lock refuses only writers. `lockPolicy` does not apply to a follower.
- **A snapshot as of the open.** The follower loads its own view once (every table, the manifest, and the
  WAL tail decoded to its last intact frame, even with a live writer's frame in flight) and holds every
  file handle for its own lifetime. Commits after the open stay invisible, exactly like a `withSnapshot`
  view: **re-open for a newer view.** There is no polling for changes (v1 keeps it simple; a self-refreshing
  reader would fight the writer where OS semantics are weakest).
- **Directory mode only.** One portable file means one container owner by design; a read-only open of a
  `.tmap` file is refused before the container opens. Copy the file with `backupTo` and open the copy instead.
- **Writes refused with a clear error.** `put`, `delete`, `write`, `transaction`, `flush`, `compactAll`,
  `sync`, `backupIncrementalTo` (it writes into the source) and the observation flows (`observe`, `observeKey`,
  `changes`) throw `IllegalStateException` naming `OpenMode.ReadOnly`. Reads, scans, snapshots, `verify()`,
  `stats()`, typed collections and `backupTo` (a full backup from the follower's snapshot into a fresh
  portable file) all work.
- **Typed collections read like a normal open**, provided a writer already created and synchronized them:
  a follower cannot run catalog writes (index rebuilds, migrations), so a collection whose definitions are
  new or changed is refused with an explanation. Open it with a writing open once.

Nothing in the format changes: the follower talks to the same files through the same readers a crash
recovery would use, and a follower's open and close are invisible to the writer. Table deletions are
tolerated in both directions: the writer's compaction may orphan a table a follower is still reading (the
delete failure is treated as deferred work and the next writer open retries it), and the follower's handles
keep serving the bytes it saw at open. One platform needed real help: Okio's Windows backend opens handles
with `FILE_SHARE_WRITE` only (no `SHARE_READ`, no `SHARE_DELETE`), so a plain second open of a held file
fails in any process; on Kotlin/Native-mingw, TreasureMap opens table (and follower manifest/WAL) handles
through a small internal sharing shim (`CreateFileW` with full sharing on both sides), which is the one
`expect/actual` in the project, internal, only in force for the real system file system, and unrelated to
the format.

### 22. Filtering collections with DaFLKt

[DaFLKt](https://gitlab.com/islandoftex/libraries/daflkt) is the Island of TeX's natural-language data
filtering language: queries like `title:contains:Dragons and year:>2000` or `tag:in:[fantasy,classic]`.
The optional adapter module (`org.islandoftex:treasuremap-daflkt`, resolved from the same repository as
the library; see the README's Installation section) evaluates those queries as predicates over collection
queries. Add the dependency, map every field the query uses to a per-record projection, and filter:

```kotlin
import org.islandoftex.treasuremap.daflkt.filterByDafl

val hits = books.filterByDafl("tag:in:[fantasy,classic] and (year:<1990 or pages:missing)") {
    field("tag") { it.tags.firstOrNull() }   // null when the book has no tags
    field("year") { it.year.toString() }
    field("pages") { it.pages?.toString() }  // null: DaFLKt sees a MISSING field
}
// an ordinary Query: orderBy, paging and further where stages compose as usual
```

- Every clause is `field:expression`, and the field is always followed by a colon. A projection returning
  **null** is a *missing* field: DaFLKt's `missing`, `has` and `not_in:` operators see exactly that, and
  `pages:has` matches every record whose projection is non-null and non-blank.
- The adapter evaluates through DaFLKt's zero-allocation lookup path, which applies the **default
  property matcher: exact string equality**. (DaFLKt's pluggable per-property matchers govern the
  equality-shaped operators when you evaluate against property lists yourself; through the adapter,
  comparisons are exact.)
- An unparsable or invalid query filters everything out instead of throwing, which is DaFLKt's own semantics.

When the query is **selective** (few matches in a large collection) and the filtered fields carry indexes,
prefer the second entry point, `findByDafl`: the query's parsed tree is translated into a typed condition
TreasureMap's planner serves from those indexes, and the candidates are then re-checked with the full
DaFLKt predicate, so the semantics stay exactly DaFLKt's at index-served cost (a selective query over one
million documents: about 0.07 s per query, against about 0.62 s for the scan):

```kotlin
import org.islandoftex.treasuremap.daflkt.findByDafl

val modern = books.findByDafl("year:>=2000 and title:starts_with:The") {
    column("year", Book::year) { it.toInt() }   // typed: parsed once, compared typed
    column("title", Book::title) { it }         // the property's name is the index the planner may serve from
}
```

The columns must be `Comparable` (the translation compares typed values), and an operator with no
index-served counterpart (`contains:`, `ends_with:`, `matches:` and friends) throws
`DaflktTranslationException` instead of silently degrading; use `filterByDafl` for those queries. An
`and` of two range comparisons over ONE property (`year:>=2000 and year:<2100`) is one interval to the
planner, which drives the interval's index range alone. The operator reference (what each
`field:expression` means, quoting and escapes) lives in DaFLKt's own README.

## API reference (cheat sheet)

**Opening**: `treasureMap(storage) { }` · `TreasureMapDb.open(storage) { }` · `Storage.directory(fs, path)` ·
`Storage.file(host, path)` · `db.use { }` · `db.close()` · `openMode = OpenMode.ReadOnly` (cross-process read-only follower, section 21) ·
`lockPolicy = LockPolicy.Refuse` (default; a second writing open fails with `DatabaseLockedException`) · `.Off`

**Raw**: `get(key)` · `getMany(keys)` · `put(key, value)` · `delete(key)` · `write(WriteBatch)` · `scan(start?, endExclusive?, descending? = false)` ·
`withSnapshot { snap -> }` · `transaction { }`

**WriteBatch**: `put(k, v)` · `delete(k)` · `size`

**Snapshot / ReadableStore**: `get(key)` · `scan(start?, endExclusive?, descending? = false)`

**Collections**: `db.collection<T>(name, format = ProtoBuf) { }`
- create: `insert` · `put` / `set` · `putAll`
- read: `get` / `[]` · `getOrThrow` · `getAll` · `exists` / `in` · `count` · `isEmpty` · `scan(prefix, from)`
- update: `replace` · `update(id) { }` · `put` / `set` · `putAll`
- delete: `delete` · `remove` · `deleteAll` · `clear`
- counters and ttl: `increment(id, Record::hits, delta)` · `put(id, value, ttl)` · `ttlOf(id)` · `purgeExpired()`
- indexes: `index(name, unique) { }` · `indexMany(name) { }` · `reindex()`
- query sources: `all()` · `idPrefix(p)` · `where { }`

**Typed conditions**: `collection.find(condition)` / `find { condition }` · `query.where(condition)` · `query.orderBy(Person::name)` ·
`eq` `neq` `gt` `gte` `lt` `lte` `between` `isIn` `startsWith` `contains` `isNull()` `isNotNull()` · `and` `or` `!` `allOf()` `anyOf()` ·
property indexes: `index(Person::age)` · `indexMany(Person::tags)`

**Index** (`TreasureMapIndex<T, K>`): `eq(v)` · `between(a, b)` · `atLeast(v)` · `atMost(v)` · `oneOf(values)` · `all()` ·
`startsWith(text)` (String indexes)

**Query**: builders `where { }` · `orderBy { }` · `orderById()` · `reversed()` · `skip(n)` · `limit(n)` · `page(n, size)` ·
`and` · `or` · `from(store)`; terminals `toList()` · `values()` · `ids()` · `select { }` · `first()` · `firstOrNull()` ·
`count()` · `any()` · `fold()` · `flow()` · `update { }` · `delete()` · `explain()`

**Observing**: `query.observe()` · `observeValues()` · `observeCount()` · `collection.observe(id)` ·
`db.observe(start, end)` · `db.observeKey(key)` · `db.watch(start, end)` · `db.changes(start, end)` → `Change`

**Schema**: `db.collection<T>(name, format, schemaVersion) { migrateFrom<Old>(version) { } }` ·
`index(name, unique, version) { }` · `indexMany(name, version) { }`

**DaFLKt adapter** (section 22): `collection.filterByDafl(query) { field(name) { projection } }` (scan-shaped) ·
`collection.findByDafl(query) { column(name, property) { parse } }` (index-served; `Comparable` columns; untranslatable
operators throw `DaflktTranslationException`)

**Maintenance**: `flush()` · `compactAll()` · `sync()` · `stats()`

**Backup and integrity**: `db.backupTo(fs, path)` · `db.backupIncrementalTo(fs, dir)` · `db.verify()` (see section 19)

**When things go wrong**: `Durability.ProcessCrash` / `.PowerLoss` · a crash never loses an acknowledged write · `TreasureMapCorruptionException` = checksums caught real damage · salvage recipe in section 20

**Container**: `TreasureMapFileSystem.open(host, file)` · `shutdown()` · and the whole Okio `FileSystem` API

**Helpers**: `Int.kb` / `.mb` / `.gb` · `TreasureMapOptions.memTable` / `.cache`

**Types**: `TreasureMapDb`, `Storage`, `TreasureMapCollection<T>`, `TreasureMapIndex<T, K>`, `Query<T>`, `Snapshot`, `Transaction`,
`WriteBatch`, `KeyValue`, `TreasureMapOptions`, `CompactionStrategy`, `TreasureMapStats`, `Durability`, `Compression`,
`Change`, `FeedFellBehindException`, `TreasureMapIntegrity`, `TreasureMapException`, `TreasureMapCorruptionException`,
`DuplicateIdException`, `NotFoundException`, `DaflktFilter`, `DaflktColumns`, `DaflktTypedColumns`,
`DaflktTranslationException` (the last four: the DaFLKt adapter, section 22)
