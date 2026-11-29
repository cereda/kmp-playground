// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.flow.toSet
import kotlinx.coroutines.launch
import kotlinx.serialization.BinaryFormat
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.protobuf.ProtoBuf
import kotlinx.serialization.serializer
import org.islandoftex.treasuremap.internal.bytesToLong
import org.islandoftex.treasuremap.internal.longToBytes
import org.islandoftex.treasuremap.internal.prefixEnd
import kotlin.reflect.KMutableProperty1
import kotlin.reflect.KProperty1
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.ExperimentalTime

/** How many staged operations a bulk rewrite (index rebuild, migration) collects before it writes a batch. */
private const val FLUSH_BATCH = 1000

/** Upper bound for the number of ids an index query fetches records for in one go. */
private const val MAX_FETCH_BATCH = 256

/**
 * A typed, namespaced set of records with full CRUD, secondary indexes, queries and change observation.
 *
 * Key layout (all inside the one sorted keyspace):
 *   records : `name 0x00 id`
 *   indexes : `name 0x01 indexName 0x00 <ordered value> id`  ->  id
 * Collection and index names must not contain NUL.
 *
 * **Schema and indexes are persisted.** The first time a collection is used in a session it is synchronized with
 * a catalog stored in the database ([schemaVersion] and the index definitions it was last written with):
 *  - an index that is new, or whose `version` or uniqueness changed, is (re)built from the records;
 *  - an index that is no longer registered is dropped;
 *  - if the stored [schemaVersion] is lower, the matching [migrateFrom] rewrites every record (and all indexes
 *    are rebuilt); if it is higher, or no migration is registered, opening fails instead of corrupting data.
 * All of this happens in one transaction, so a failure leaves the database untouched. Because it is held in
 * memory, migrating or rebuilding a very large collection needs memory proportional to its size.
 * Register indexes and migrations right after creating the collection, before using it.
 *
 * CRUD at a glance:
 *   Create  [insert] (fails on duplicate) · [put] / `set` (upsert) · [putAll]
 *   Read [get] / `[]` · [getOrThrow] · [getAll] · [exists] / `in` · [count] · [isEmpty] · queries · [observe]
 *   Update  [put] / `set` · [replace] (only if present) · [update] (read-modify-write) · [putAll]
 *   Delete  [delete] (blind) · [remove] (reports whether it existed) · [deleteAll] · [clear]
 */
public class TreasureMapCollection<T>(
    private val db: TreasureMapDb,
    /** The collection's name; the prefix shared by all of its keys. Must not contain NUL. */
    public val name: String,
    private val serializer: KSerializer<T>,
    private val format: BinaryFormat,
    /** Version of the record layout your code writes. When it is higher than the stored version, the matching [migrateFrom] runs. */
    public val schemaVersion: Int = 1,
) {
    private val prefix = name.encodeToByteArray() + byteArrayOf(0)

    /**
     * The per-record ttl metadata space: `name` bytes, then 0x02, then the record id — the value holds the
     * expiry deadline in epoch millis (0 = none).
     */
    private val ttlSpace = name.encodeToByteArray() + byteArrayOf(2)
    private val indexes = ArrayList<TreasureMapIndex<T, *>>()
    private val migrations = HashMap<Int, (ByteArray) -> T>()
    private val byProperty = HashMap<String, PropertyIndex<T>>()

    /** Whether any ttl metadata exists: discovered on first use, then true from the first ttl write on. */
    private var hasTtl: Boolean? = null

    private class PropertyIndex<T>(
        val index: TreasureMapIndex<T, *>,
        val multi: Boolean,
    )

    private var ready = false

    private fun keyOf(id: String): ByteArray {
        val idBytes = id.encodeToByteArray()
        val out = ByteArray(prefix.size + idBytes.size)
        prefix.copyInto(out)
        idBytes.copyInto(out, prefix.size)
        return out
    }

    private fun enc(v: T) = format.encodeToByteArray(serializer, v)

    private fun dec(b: ByteArray) = format.decodeFromByteArray(serializer, b)

    // ---- indexes and migrations -------------------------------------------------------------

    /**
     * Single-valued index. [extract] may return null to leave a record out of the index.
     * Bump [version] whenever the extraction logic changes, so the index is rebuilt on the next open.
     * The key type [K] must be Byte, Short, Int, Long, Float, Double, Boolean, String or ByteArray.
     */
    public inline fun <reified K : Any> index(
        name: String,
        unique: Boolean = false,
        version: Int = 1,
        noinline extract: (T) -> K?,
    ): TreasureMapIndex<T, K> = registerIndex(name, unique, version, keyKindOf<K>()) { v -> extract(v)?.let { listOf(it) } ?: emptyList() }

    /** Multi-valued index (e.g. tags): one entry per element of the returned collection. */
    public inline fun <reified K : Any> indexMany(
        name: String,
        version: Int = 1,
        noinline extract: (T) -> Collection<K>,
    ): TreasureMapIndex<T, K> = registerIndex(name, false, version, keyKindOf<K>()) { v -> extract(v).toList() }

    @PublishedApi
    internal fun <K : Any> registerIndex(
        name: String,
        unique: Boolean,
        version: Int,
        kind: KeyKind,
        extract: (T) -> List<K>,
    ): TreasureMapIndex<T, K> = register(TreasureMapIndex(this, name, unique, version, kind, extract))

    private fun <K : Any> register(i: TreasureMapIndex<T, K>): TreasureMapIndex<T, K> {
        require(indexes.none { it.name == i.name }) { "duplicate index ${i.name}" }
        indexes.add(i)
        ready = false // the definitions changed: re-synchronize with the catalog before the next use
        return i
    }

    /**
     * Single-valued index on a property: `people.index(Person::age)`. The index is named after the property, and
     * [find] / [Query.where] conditions on that property use it automatically (see [Condition]).
     * Records whose property is null are left out of the index.
     */
    public inline fun <reified K : Any> index(
        property: KProperty1<T, K?>,
        unique: Boolean = false,
        version: Int = 1,
    ): TreasureMapIndex<T, K> =
        registerPropertyIndex(
            property.name,
            multi = false,
            index(property.name, unique, version) { property.get(it) },
        ).also { it.orderProp = property }

    /**
     * Multi-valued index on a collection property: `people.indexMany(Person::tags)`. One entry per element, and
     * `Person::tags contains "math"` conditions use it automatically.
     */
    public inline fun <reified K : Any> indexMany(
        property: KProperty1<T, Collection<K>>,
        version: Int = 1,
    ): TreasureMapIndex<T, K> =
        registerPropertyIndex(
            property.name,
            multi = true,
            indexMany(property.name, version) { property.get(it) },
        ).also { it.orderProp = property }

    @PublishedApi
    internal fun <K : Any> registerPropertyIndex(
        property: String,
        multi: Boolean,
        index: TreasureMapIndex<T, K>,
    ): TreasureMapIndex<T, K> {
        byProperty[property] = PropertyIndex(index, multi)
        return index
    }

    /**
     * Declares how to upgrade records stored with schema [version] to the current [T]. [Old] must be a
     * `@Serializable` class describing the old layout (encoded with this collection's format).
     * `version` must be lower than [schemaVersion]. Each old version needs its own `migrateFrom`.
     */
    public inline fun <reified Old> migrateFrom(
        version: Int,
        noinline transform: (Old) -> T,
    ): Unit = registerMigration(version, kotlinx.serialization.serializer<Old>(), transform)

    @PublishedApi
    internal fun <Old> registerMigration(
        version: Int,
        oldSerializer: KSerializer<Old>,
        transform: (Old) -> T,
    ) {
        require(version in 1 until schemaVersion) { "migrateFrom(version) must be lower than schemaVersion ($schemaVersion)" }
        migrations[version] = { bytes -> transform(format.decodeFromByteArray(oldSerializer, bytes)) }
        ready = false
    }

    internal fun indexPrefix(indexName: String) = name.encodeToByteArray() + byteArrayOf(1) + indexName.encodeToByteArray() + byteArrayOf(0)

    private fun indexSpace() = name.encodeToByteArray() + byteArrayOf(1)

    /**
     * The index entries of [value]: key (index prefix + encoded value + id) to (key, id). Called twice for every indexed write, so it
     * allocates as little as it can: one exactly sized array per entry, and a shared empty map when there is no record.
     */
    private fun indexEntries(
        id: String,
        value: T?,
    ): Map<ByteKey, Pair<ByteArray, ByteArray>> {
        if (value == null) return emptyMap()
        val out = LinkedHashMap<ByteKey, Pair<ByteArray, ByteArray>>()
        val idBytes = id.encodeToByteArray()
        for (ix in indexes) {
            for (v in ix.values(value)) {
                val enc = ix.encode(v)
                val key = ByteArray(ix.prefix.size + enc.size + idBytes.size)
                ix.prefix.copyInto(key)
                enc.copyInto(key, ix.prefix.size)
                idBytes.copyInto(key, ix.prefix.size + enc.size)
                out[ByteKey(key)] = Pair(key, idBytes)
            }
        }
        return out
    }

    // ---- catalog synchronization ------------------------------------------------------------

    /** Runs the one-time (per session) catalog synchronization; joins the caller's transaction if there is one. */
    internal suspend fun ensureReady() {
        if (ready) return
        if (db.isReadOnly) {
            ensureReadyReadOnly()
        } else {
            db.transaction {
                if (!ready && initialized.add(this@TreasureMapCollection)) {
                    sync()
                    onCommit.add { ready = true } // only once the outermost transaction really committed
                }
            }
        }
    }

    /**
     * Catalog check without any writer machinery: a read-only follower cannot run [sync] (it writes — catalog keys,
     * index rebuilds, stale-range cleanup), so it verifies instead that the collection is ALREADY consistent — the
     * catalog entry exists at the current schema version and describes every registered index as built. A writer
     * that ever created the collection guarantees exactly that, so every normal follower read passes. Only a
     * collection that would need index work (new or changed index definitions, a schema migration) is refused,
     * because doing it is a write.
     */
    private suspend fun ensureReadyReadOnly() {
        val stored = db.get(catalogKey(name))?.let { decodeCatalog(it) }
        val problem =
            when {
                stored == null -> {
                    "collection '$name' is not registered in this database's catalog; on a read-only open of " +
                        "OpenMode.ReadOnly the collection must already have been created by a writer"
                }

                stored.schemaVersion != schemaVersion -> {
                    "collection '$name' is at schema version ${stored.schemaVersion}, this code is at $schemaVersion: " +
                        "a read-only open cannot run the migration"
                }

                else -> {
                    val byName = stored.indexes.associateBy { it.name }
                    indexes.firstOrNull { i -> needsRebuild(i, byName[i.name]) }?.let { i ->
                        "collection '$name' has an index ('${i.name}') that is new or changed and would be rebuilt; " +
                            "a read-only open (OpenMode.ReadOnly) cannot write, so the collection cannot be used " +
                            "here — open it with a writing open once"
                    }
                }
            }
        if (problem != null) throw TreasureMapException(problem)
        ready = true
    }

    private suspend fun sync() {
        val key = catalogKey(name)
        val storedBytes = db.get(key)
        val stored = storedBytes?.let { decodeCatalog(it) }
        val registered = indexes.toList()

        val migrated = migrateIfNeeded(stored)
        val byName = stored?.indexes?.associateBy { it.name } ?: emptyMap()
        val rebuild: List<TreasureMapIndex<T, *>> =
            if (migrated) registered else registered.filter { needsRebuild(it, byName[it.name]) }

        if (migrated) {
            deleteRange(indexSpace())
        } else {
            for (ix in rebuild) deleteRange(ix.prefix)
            for (n in byName.keys) if (registered.none { it.name == n }) deleteRange(indexPrefix(n))
        }
        if (rebuild.isNotEmpty()) rebuildIndexes(rebuild)
        writeCatalog(key, storedBytes, registered)
    }

    /** Runs the registered migration when the stored schema version is behind this code's; returns whether it ran. */
    private suspend fun migrateIfNeeded(stored: CatalogEntry?): Boolean {
        if (stored == null || stored.schemaVersion == schemaVersion) return false
        if (stored.schemaVersion > schemaVersion) {
            throw TreasureMapException(
                "collection '$name' was written with schema version ${stored.schemaVersion}, " +
                    "but this code is at version $schemaVersion (opened by older code?)",
            )
        }
        val step =
            migrations[stored.schemaVersion] ?: throw TreasureMapException(
                "collection '$name' is at schema version ${stored.schemaVersion} but this code expects " +
                    "$schemaVersion and registers no migrateFrom(${stored.schemaVersion})",
            )
        migrateRecords(step)
        return true
    }

    /** True if the stored catalog entry [s] (null: the index is new) no longer describes [ix]. */
    private fun needsRebuild(
        ix: TreasureMapIndex<T, *>,
        s: IndexMeta?,
    ): Boolean = s == null || s.version != ix.version || s.unique != ix.unique || (s.kind != 0 && s.kind != ix.kind.ordinal + 1)

    private suspend fun writeCatalog(
        key: ByteArray,
        storedBytes: ByteArray?,
        registered: List<TreasureMapIndex<T, *>>,
    ) {
        val newBytes =
            encodeCatalog(
                CatalogEntry(
                    schemaVersion,
                    registered.map { IndexMeta(it.name, it.unique, it.version, it.kind.ordinal + 1) },
                ),
            )
        if (storedBytes == null || !storedBytes.contentEquals(newBytes)) db.writeInternal(WriteBatch().put(key, newBytes))
    }

    private suspend fun deleteRange(start: ByteArray) {
        var batch = WriteBatch()
        for (kv in db.scan(start, prefixEnd(start)).toList()) {
            batch.delete(kv.key)
            if (batch.size >= FLUSH_BATCH) {
                db.write(batch)
                batch = WriteBatch()
            }
        }
        db.write(batch)
    }

    private suspend fun migrateRecords(step: (ByteArray) -> T) {
        var batch = WriteBatch()
        for (kv in db.scan(prefix, prefixEnd(prefix)).toList()) {
            batch.put(kv.key, enc(step(kv.value)))
            if (batch.size >= FLUSH_BATCH) {
                db.write(batch)
                batch = WriteBatch()
            }
        }
        db.write(batch)
    }

    private suspend fun rebuildIndexes(which: List<TreasureMapIndex<T, *>>) {
        val seen = HashMap<ByteKey, String>() // value -> id, for unique indexes
        var batch = WriteBatch()
        for (kv in db.scan(prefix, prefixEnd(prefix)).toList()) {
            addIndexEntries(batch, which, dec(kv.value), kv.key.decodeToString(prefix.size, kv.key.size), seen)
            if (batch.size >= FLUSH_BATCH) {
                db.write(batch)
                batch = WriteBatch()
            }
        }
        db.write(batch)
    }

    /** Stages the entries of every index in [which] for one [record], checking unique indexes against [seen]. */
    private fun addIndexEntries(
        batch: WriteBatch,
        which: List<TreasureMapIndex<T, *>>,
        record: T,
        id: String,
        seen: HashMap<ByteKey, String>,
    ) {
        val idBytes = id.encodeToByteArray()
        for (ix in which) {
            for (v in ix.values(record)) {
                val indexed = ix.prefix + ix.encode(v)
                if (ix.unique) claimUniqueValue(ix, v, indexed, id, seen)
                batch.put(indexed + idBytes, idBytes)
            }
        }
    }

    private fun claimUniqueValue(
        ix: TreasureMapIndex<T, *>,
        value: Any,
        indexed: ByteArray,
        id: String,
        seen: HashMap<ByteKey, String>,
    ) {
        val other = seen.put(ByteKey(indexed), id)
        if (other != null && other != id) {
            throw TreasureMapException("cannot build unique index '${ix.name}': value $value is used by '$other' and '$id'")
        }
    }

    // ---- read -------------------------------------------------------------------------------

    /** Read from the live db, or pass a [Snapshot] for a consistent view. */
    public suspend fun get(
        id: String,
        from: ReadableStore = db,
    ): T? {
        ensureReady()
        val bytes = from.get(keyOf(id)) ?: return null
        val expired = ttlActive() && isExpired(deadlineOf(id, from), nowMillis())
        return if (expired) null else dec(bytes)
    }

    /** The record's decoded bytes WITHOUT the ttl check: for maintenance paths (index diffing, deletion). */
    private suspend fun getRaw(
        id: String,
        from: ReadableStore,
    ): T? = from.get(keyOf(id))?.let(::dec)

    /** Shorthand for [get] on the live database: `people["ada"]`. */
    public suspend operator fun get(id: String): T? = get(id, db)

    /** Like [get] but throws [NotFoundException] when the record does not exist. */
    public suspend fun getOrThrow(
        id: String,
        from: ReadableStore = db,
    ): T = get(id, from) ?: throw NotFoundException(id)

    /** Fetches several records; ids that do not exist are simply absent from the result. */
    public suspend fun getAll(
        ids: Collection<String>,
        from: ReadableStore = db,
    ): Map<String, T> {
        val out = LinkedHashMap<String, T>()
        for (id in ids) get(id, from)?.let { out[id] = it }
        return out
    }

    /** Whether a record with this [id] exists (in [from], by default the live database). */
    public suspend fun exists(
        id: String,
        from: ReadableStore = db,
    ): Boolean {
        ensureReady()
        if (from.get(keyOf(id)) == null) return false
        return !(ttlActive() && isExpired(deadlineOf(id, from), nowMillis()))
    }

    /** Shorthand for [exists]: `"ada" in people`. */
    public suspend operator fun contains(id: String): Boolean = exists(id)

    /** Number of records. O(n): it walks the collection. */
    public suspend fun count(from: ReadableStore = db): Int = all().from(from).count()

    /** Whether the collection has no records. */
    public suspend fun isEmpty(from: ReadableStore = db): Boolean = all().from(from).firstOrNull() == null

    // ---- observe ----------------------------------------------------------------------------

    /**
     * The record with [id] now (null if absent), and again after every change to it. Repeated identical values
     * are suppressed — "identical" by `equals`, which for a non-data-class `T` without its own `equals` means
     * identity, so prefer data classes (or override `equals`). The flow ends when the database is closed.
     */
    public fun observe(id: String): Flow<T?> =
        db.observeRanges(listOf(KeyRange(keyOf(id), keyOf(id) + byteArrayOf(0)))) { get(id) }.distinctUntilChanged()

    // ---- create / update --------------------------------------------------------------------

    /**
     * Create or overwrite (upsert). Atomic together with the index entries. With [ttl], the record expires
     * that long after the write: readers (including queries and snapshots) stop seeing it at the deadline,
     * and [purgeExpired] or compaction reclaims the space. WITHOUT [ttl] the overwrite clears any previous
     * expiry — like any replace; [update] and [increment] keep the record's expiry instead.
     */
    public suspend fun put(
        id: String,
        value: T,
        ttl: Duration? = null,
    ): Unit = putWithDeadline(id, value, if (ttl == null) 0L else nowMillis() + ttl.inWholeMilliseconds)

    @OptIn(ExperimentalTime::class)
    internal fun nowMillis(): Long = nowSource()

    /** The wall clock behind [ttl][put] deadlines; injectable so tests can move time without waiting. */
    internal var nowSource: () -> Long = { Clock.System.now().toEpochMilliseconds() }

    internal fun isExpired(
        deadline: Long,
        now: Long,
    ): Boolean = deadline != 0L && now >= deadline

    private fun ttlKeyOf(id: String): ByteArray {
        val idBytes = id.encodeToByteArray()
        val out = ByteArray(ttlSpace.size + idBytes.size)
        ttlSpace.copyInto(out)
        idBytes.copyInto(out, ttlSpace.size)
        return out
    }

    /** Whether the collection has any ttl metadata (a lazy one-key discovery, cached for the session). */
    internal suspend fun ttlActive(): Boolean {
        val known = hasTtl
        if (known != null) return known
        val found = db.scan(ttlSpace, prefixEnd(ttlSpace)).firstOrNull() != null
        hasTtl = found
        return found
    }

    /** The raw deadline stored for [id]: 0 when there is none (or the metadata is absent). */
    internal suspend fun deadlineOf(
        id: String,
        from: ReadableStore,
    ): Long = from.get(ttlKeyOf(id))?.let(::bytesToLong) ?: 0L

    /** The write behind [put]: [deadline] is the absolute expiry in epoch millis, or 0 to clear the ttl (a
     * plain put clears it, like any overwrite). The metadata joins the record's batch, so they commit
     * together; the index entries are diffed against the RAW old record, because an expired-but-unpurged
     * record being replaced must still lose its old entries.
     */
    private suspend fun putWithDeadline(
        id: String,
        value: T,
        deadline: Long,
    ) {
        ensureReady()
        // the one-time discovery must run before the checks below: a session that starts on a collection
        // whose ttl metadata is already on disk must still clear the stale deadline on a plain overwrite
        val ttlKnown = ttlActive()
        if (indexes.isEmpty() && deadline == 0L && !ttlKnown) {
            db.write(WriteBatch().put(keyOf(id), enc(value)))
            return
        }
        db.transaction {
            val old = getRaw(id, db)
            val batch = WriteBatch()
            if (indexes.isNotEmpty()) {
                val oldEntries = indexEntries(id, old)
                val newEntries = indexEntries(id, value)
                for (ix in indexes) if (ix.unique) ix.checkUnique(id, value)
                for ((k, e) in oldEntries) if (k !in newEntries) batch.delete(e.first)
                for ((k, e) in newEntries) if (k !in oldEntries) batch.put(e.first, e.second)
            }
            if (deadline != 0L) {
                batch.put(ttlKeyOf(id), longToBytes(deadline))
                hasTtl = true
            } else if (ttlKnown && deadlineOf(id, db) != 0L) {
                batch.delete(ttlKeyOf(id))
            }
            batch.put(keyOf(id), enc(value))
            db.write(batch)
        }
    }

    /**
     * Like a plain [put] but keeps the record's current expiry: what [update] and [increment] want. MUST run
     * inside the caller's transaction, so the expiry read and the write are one atomic step.
     */
    private suspend fun putPreservingTtl(
        id: String,
        value: T,
    ) = putWithDeadline(id, value, deadlineOf(id, db))

    /** Shorthand for [put]: `people["ada"] = person`. */
    public suspend operator fun set(
        id: String,
        value: T,
    ): Unit = put(id, value)

    /** Create only: throws [DuplicateIdException] if a record with this id already exists. */
    public suspend fun insert(
        id: String,
        value: T,
    ) {
        db.transaction {
            if (exists(id)) throw DuplicateIdException(id)
            put(id, value)
        }
    }

    /** Overwrite only if the record exists. Returns whether it did. */
    public suspend fun replace(
        id: String,
        value: T,
    ): Boolean =
        db.transaction {
            if (!exists(id)) {
                false
            } else {
                put(id, value)
                true
            }
        }

    /**
     * Atomic read-modify-write. Returns the new value, or null (and does nothing) if the record does not exist.
     * Concurrent updates cannot be lost: the transaction holds the writer lock.
     */
    public suspend fun update(
        id: String,
        transform: suspend (T) -> T,
    ): T? =
        db.transaction {
            val old = get(id, db) ?: return@transaction null
            val updated = transform(old)
            putPreservingTtl(id, updated) // joins this transaction; the expiry read happens inside it
            updated
        }

    /**
     * Atomic counter increment on one `var Long` (or `var Long?`) property of one record: `people.increment("ada",
     * Person::hits)` adds [delta] (default 1) in one transaction and returns the new value. A nullable field that
     * is currently null reads as 0; a missing record returns null and does nothing. Long overflow wraps, like
     * any Long arithmetic. An index on the property moves
     * with the value, and concurrent writers serialize on the writer lock, so no update can be lost.
     */
    public suspend fun increment(
        id: String,
        property: KMutableProperty1<T, *>,
        delta: Long = 1,
    ): Long? {
        var next: Long? = null
        val updated =
            update(id) { record ->
                val computed =
                    when (val current = property.get(record)) {
                        null -> {
                            delta
                        }

                        is Long -> {
                            current + delta
                        }

                        else -> {
                            throw TreasureMapException(
                                "increment needs a Long property (a nullable one reads null as 0): " +
                                    "'${property.name}' holds a ${current::class.simpleName}",
                            )
                        }
                    }
                @Suppress("UNCHECKED_CAST")
                (property as KMutableProperty1<T, Long?>).set(record, computed)
                next = computed
                record
            }
        return if (updated == null) null else next
    }

    /** Upserts all entries in one atomic transaction (indexes included). */
    public suspend fun putAll(entries: Map<String, T>) {
        if (entries.isEmpty()) return
        db.transaction { for ((id, v) in entries) put(id, v) }
    }

    // ---- delete -----------------------------------------------------------------------------

    /** Deletes the record if present; fast and idempotent (no read when there are no indexes and no ttl). */
    public suspend fun delete(id: String) {
        ensureReady()
        val ttlKnown = ttlActive() // one-time discovery: a stale on-disk deadline must not survive a delete
        if (indexes.isEmpty() && !ttlKnown) {
            db.write(WriteBatch().delete(keyOf(id)))
            return
        }
        db.transaction {
            val old = getRaw(id, db)
            val hadTtl = ttlKnown && deadlineOf(id, db) != 0L
            if (old == null && !hadTtl) return@transaction
            val batch = WriteBatch()
            if (old != null) for ((_, e) in indexEntries(id, old)) batch.delete(e.first)
            if (hadTtl) batch.delete(ttlKeyOf(id))
            batch.delete(keyOf(id))
            db.write(batch)
        }
    }

    /** Like [delete] but reports whether the record existed. */
    public suspend fun remove(id: String): Boolean =
        db.transaction {
            val had = exists(id)
            if (had) delete(id)
            had
        }

    /** Deletes all of [ids] atomically. */
    public suspend fun deleteAll(ids: Collection<String>) {
        if (ids.isEmpty()) return
        db.transaction { for (id in ids) delete(id) }
    }

    /**
     * Physically deletes every expired record — its index entries and ttl metadata included. Readers never
     * see an expired record even before a sweep, so this only reclaims space. Returns how many records were
     * purged. Not atomic as a whole: run it while nothing else writes to the collection.
     */
    public suspend fun purgeExpired(): Int {
        ensureReady()
        if (!ttlActive()) return 0
        val now = nowMillis()
        var purged = 0
        for (kv in db.scan(ttlSpace, prefixEnd(ttlSpace)).toList()) {
            if (isExpired(bytesToLong(kv.value), now)) {
                delete(kv.key.decodeToString(ttlSpace.size, kv.key.size))
                purged++
            }
        }
        return purged
    }

    /** The remaining time before [id] expires: null when the record has no ttl (or does not exist). */
    public suspend fun ttlOf(id: String): Duration? {
        ensureReady()
        val deadline = if (ttlActive()) deadlineOf(id, db) else 0L
        val remaining = deadline - nowMillis()
        return when {
            deadline == 0L || remaining <= 0L -> null
            else -> remaining.milliseconds
        }
    }

    /**
     * Deletes every record and every index entry of this collection, in batches.
     * Not atomic as a whole: run it while nothing else writes to the collection.
     */
    public suspend fun clear(batchSize: Int = 1000) {
        ensureReady()
        for (p in listOf(prefix, indexSpace(), ttlSpace)) {
            var batch = WriteBatch()
            db.scan(p, prefixEnd(p)).collect { kv ->
                batch.delete(kv.key)
                if (batch.size >= batchSize) {
                    db.write(batch)
                    batch = WriteBatch()
                }
            }
            db.write(batch)
        }
        hasTtl = null // the metadata space went away with everything else
    }

    /**
     * Rebuilds all index entries from the records. Normally unnecessary: indexes are kept in sync with the
     * catalog automatically. Not atomic; run it while nothing else writes.
     */
    public suspend fun reindex(batchSize: Int = 1000) {
        ensureReady()
        for (ix in indexes) {
            var batch = WriteBatch()
            db.scan(ix.prefix, prefixEnd(ix.prefix)).collect { kv ->
                batch.delete(kv.key)
                if (batch.size >= batchSize) {
                    db.write(batch)
                    batch = WriteBatch()
                }
            }
            db.write(batch)
        }
        var batch = WriteBatch()
        db.scan(prefix, prefixEnd(prefix)).collect { kv ->
            val id = kv.key.decodeToString(prefix.size, kv.key.size)
            for ((_, e) in indexEntries(id, dec(kv.value))) batch.put(e.first, e.second)
            if (batch.size >= batchSize) {
                db.write(batch)
                batch = WriteBatch()
            }
        }
        db.write(batch)
    }

    // ---- queries ----------------------------------------------------------------------------

    /** All records in id order. Start of most queries: `people.all().where { ... }.orderBy { ... }`. */
    public fun all(): Query<T> = Query(this, db, Scan(prefix, prefixEnd(prefix), false, "scan '$name'"))

    /** Records whose id starts with [idPrefix], in id order. */
    public fun idPrefix(idPrefix: String): Query<T> {
        val p = prefix + idPrefix.encodeToByteArray()
        return Query(this, db, Scan(p, prefixEnd(p), false, "scan '$name' where id starts with '$idPrefix'"))
    }

    /**
     * Records matching [condition], with an index chosen automatically.
     *
     * The planner looks at the property comparisons in the condition: an `and` of TWO range comparisons
     * over the SAME property is one interval and drives it directly (`age gte 18 and age lt 30` walks the
     * `[18, 30)` index range alone); otherwise for `and` it drives with the most selective indexed
     * comparison (equality, then `isIn`, `startsWith`, `between`, then open ranges), prunes its candidates
     * by the other conjuncts' own index matches (read as keys), and filters by the rest; for `or` it
     * needs every branch to be indexed (and unions them); `neq`, `not`, null checks and unindexed properties fall back
     * to scanning the collection. The whole condition is always re-checked on each candidate, so an index never
     * changes the result, only the speed. Use [Query.explain] to see the plan.
     *
     * Without [Query.orderBy] the order of the results is unspecified: it follows the index that was chosen, or
     * the id order when the collection is scanned.
     *
     * ```
     * people.find((Person::age gte 18) and (Person::tags contains "math")).orderBy(Person::name).limit(20).toList()
     * ```
     */
    public fun find(condition: Condition<T>): Query<T> {
        val source = plan(condition)?.query ?: all()
        return source.where(condition)
    }

    /** Same as [find], with the condition built in a lambda: `people.find { Person::age gte 18 }`. */
    public fun find(build: () -> Condition<T>): Query<T> = find(build())

    private class Planned<T>(
        val query: Query<T>,
        val rank: Int,
    )

    /**
     * Index intersection for an `and` condition whose BOTH halves are index-served: the more selective half
     * drives, and the other half's own index matches (a key-only read — no records fetched, nothing decoded)
     * prune the driven scan's candidates before they are fetched. The prune is only a candidate cut: the other
     * condition's index range is a superset of its matches, and [find] re-checks the whole condition on every
     * candidate afterwards, so the answer cannot change.
     */
    private fun intersectPlans(
        l: Planned<T>,
        r: Planned<T>,
    ): Planned<T> {
        val drive = if (l.rank <= r.rank) l else r
        val other = if (l.rank <= r.rank) r else l
        return Planned(drive.query.prunedBy { other.query.indexIds() }, drive.rank)
    }

    /**
     * An `and` of two range comparisons on the SAME property is one interval: `gte 40 and lt 41` is
     * [40, 41). Driving the interval directly is the whole difference between scanning ~990k index
     * entries and ~10k on a 1M-record collection (the measured count-path differential): one open side
     * drives + a full-range key read prunes; the interval drives the narrow range ALONE, no prune.
     * The synthesized `between` bounds drive INCLUSIVELY — a superset for the strict operators — and
     * [find]'s re-check keeps the answer exact. Null when the pair is not a same-property interval
     * (the normal plans apply). Mixed value types cannot arise from the DSL (one property, one type):
     * the class guard is the plan-time insurance against malformed callers.
     */
    @Suppress("UNCHECKED_CAST", "UNCHECKED_CAST_TO_TYPE_PARAMETER")
    private fun intervalPlan(
        left: Condition<T>,
        right: Condition<T>,
    ): Planned<T>? {
        val bounds = intervalBounds(left, right) ?: return null
        return plan(bounds)
    }

    /** The interval two range comparisons state together, or null when the pair is not one. */
    private fun intervalBounds(
        left: Condition<T>,
        right: Condition<T>,
    ): Cmp<T>? =
        when {
            left is Cmp<T> && right is Cmp<T> -> mergedInterval(left, right)
            else -> null
        }

    @Suppress("UNCHECKED_CAST", "UNCHECKED_CAST_TO_TYPE_PARAMETER")
    private fun mergedInterval(
        l: Cmp<T>,
        r: Cmp<T>,
    ): Cmp<T>? {
        val lo = intervalBound(l, r, low = true)
        val hi = intervalBound(l, r, low = false)
        val comparableBounds = lo != null && hi != null && lo::class == hi::class
        val ordered = comparableBounds && (lo as Comparable<Any>).compareTo(hi as Comparable<Any>) <= 0
        return if (l.property == r.property && ordered) Cmp(l.property, l.getter, Op.BETWEEN, lo, hi) else null
    }

    /**
     * The bound of one interval side as the pair states it: the lower comparison's value (`gt`/`gte`)
     * or the upper's (`lt`/`lte`), whichever conjunct carries it (either conjunct order).
     */
    private fun intervalBound(
        l: Cmp<T>,
        r: Cmp<T>,
        low: Boolean,
    ): Any? {
        val candidate =
            when {
                low -> if (l.op == Op.GT || l.op == Op.GTE) l else r
                else -> if (l.op == Op.LT || l.op == Op.LTE) l else r
            }
        val valid =
            if (low) candidate.op == Op.GT || candidate.op == Op.GTE else candidate.op == Op.LT || candidate.op == Op.LTE
        return if (valid) candidate.a else null
    }

    /** An index-driven superset of the records matching [c], or null when only a scan will do. Lower rank = more selective. */
    private fun plan(c: Condition<T>): Planned<T>? =
        when (c) {
            is Cmp -> {
                planComparison(c)
            }

            is And -> {
                // both conjuncts are range comparisons on ONE property: they are one interval
                // (`gte 40 and lt 41` is [40, 41)) — drive the interval, not one open range
                intervalPlan(c.left, c.right)?.let { return it }

                val l = plan(c.left)
                val r = plan(c.right)
                when {
                    l == null -> r

                    r == null -> l

                    // both conjuncts are index-served: drive with the more selective one and prune its
                    // candidates by the other's own index matches before any record is fetched
                    else -> intersectPlans(l, r)
                }
            }

            is Or -> {
                val l = plan(c.left)
                val r = plan(c.right)
                if (l != null && r != null) Planned(l.query or r.query, maxOf(l.rank, r.rank) + 1) else null
            }

            else -> {
                null
            }
        }

    @Suppress("UNCHECKED_CAST")
    private fun planComparison(c: Cmp<T>): Planned<T>? {
        val registered = byProperty[c.property] ?: return null
        val ix = registered.index as TreasureMapIndex<T, Any>
        return if (registered.multi) planMultiValued(c, ix) else planSingleValued(c, ix)
    }

    /** A multi-valued index answers only "contains". */
    private fun planMultiValued(
        c: Cmp<T>,
        ix: TreasureMapIndex<T, Any>,
    ): Planned<T>? = if (c.op == Op.CONTAINS) Planned(ix.eq(c.a!!), 0) else null

    private fun planSingleValued(
        c: Cmp<T>,
        ix: TreasureMapIndex<T, Any>,
    ): Planned<T>? =
        when (c.op) {
            Op.EQ -> {
                Planned(ix.eq(c.a!!), 0)
            }

            Op.IN -> {
                val values = (c.a as Collection<*>).filterNotNull()
                if (values.isNotEmpty()) Planned(ix.oneOf(values), 1) else null
            }

            Op.STARTS_WITH -> {
                Planned(ix.prefixQuery(c.a as String), 2)
            }

            Op.BETWEEN -> {
                Planned(ix.between(c.a!!, c.b!!), 3)
            }

            // Open ranges use the inclusive index range; the exact (strict) test is the condition re-check.
            Op.GT, Op.GTE -> {
                Planned(ix.atLeast(c.a!!), 4)
            }

            Op.LT, Op.LTE -> {
                Planned(ix.atMost(c.a!!), 4)
            }

            Op.CONTAINS, Op.NEQ, Op.IS_NULL, Op.IS_NOT_NULL -> {
                null
            }
        }

    /** Shorthand for `all().where(predicate)`. */
    public fun where(predicate: (T) -> Boolean): Query<T> = all().where(predicate)

    /** Ordered scan of ids starting with [idPrefix] (all records by default). */
    public fun scan(
        idPrefix: String = "",
        from: ReadableStore = db,
    ): Flow<Pair<String, T>> = idPrefix(idPrefix).from(from).flow()

    internal fun db(): TreasureMapDb = db

    internal fun keyFor(id: String) = keyOf(id)

    internal fun idOf(key: ByteArray) = key.decodeToString(prefix.size, key.size)

    internal fun decode(b: ByteArray) = dec(b)

    internal fun recordRange() = KeyRange(prefix, prefixEnd(prefix))
}

// ======================================================================================
// Indexes
// ======================================================================================

/** A typed secondary index with key type [K]. Obtain via [TreasureMapCollection.index] / [TreasureMapCollection.indexMany]. */
public class TreasureMapIndex<T, K : Any> internal constructor(
    private val collection: TreasureMapCollection<T>,
    /** The index's name, unique within its collection (for property indexes, the property's name). */
    public val name: String,
    internal val unique: Boolean,
    /** Bump this whenever the extraction logic changes, so the index is rebuilt on the next open. */
    public val version: Int,
    internal val kind: KeyKind,
    private val extract: (T) -> List<K>,
) {
    internal val prefix: ByteArray = collection.indexPrefix(name)

    /**
     * The property the index was registered from, when it was a `KProperty1` (`people.index(Person::age)`): an
     * `orderBy` on that property is then identifiable as this index's own order, and streams instead of sorting.
     * Set by the property-based [TreasureMapCollection.index] / [TreasureMapCollection.indexMany] overloads.
     */
    @PublishedApi
    internal var orderProp: KProperty1<T, *>? = null

    internal fun values(record: T): List<Any> = extract(record)

    internal fun encode(value: Any): ByteArray = encodeIndexValue(value, kind)

    internal suspend fun checkUnique(
        id: String,
        record: T,
    ) {
        for (v in extract(record)) {
            val p = prefix + encode(v)
            val hit = collection.db().scan(p, prefixEnd(p)).firstOrNull()
            if (hit != null && hit.value.decodeToString() != id) {
                throw TreasureMapException("unique index '$name' violated by value $v")
            }
        }
    }

    internal fun query(
        start: ByteArray,
        end: ByteArray?,
        label: String,
    ): Query<T> =
        Query(
            collection,
            collection.db(),
            Scan(start, end, true, label, index = this),
        )

    /** Records whose indexed string value starts with [text]. Only meaningful for String-keyed indexes. */
    internal fun prefixQuery(text: String): Query<T> {
        val p = prefix + encodeStringPrefix(text)
        return query(p, prefixEnd(p), "index '$name' starts with '$text'")
    }

    /** Records whose indexed value equals [value]. */
    public fun eq(value: K): Query<T> {
        val p = prefix + encode(value)
        return query(p, prefixEnd(p), "index '$name' = $value")
    }

    /** Inclusive on both ends. */
    public fun between(
        from: K,
        to: K,
    ): Query<T> = query(prefix + encode(from), prefixEnd(prefix + encode(to)), "index '$name' in [$from .. $to]")

    /** Records whose indexed value is greater than or equal to [from]. */
    public fun atLeast(from: K): Query<T> = query(prefix + encode(from), prefixEnd(prefix), "index '$name' >= $from")

    /** Records whose indexed value is less than or equal to [to]. */
    public fun atMost(to: K): Query<T> = query(prefix, prefixEnd(prefix + encode(to)), "index '$name' <= $to")

    /** Every indexed record, in index order. */
    public fun all(): Query<T> = query(prefix, prefixEnd(prefix), "index '$name' (full)")

    /** Records whose indexed value is any of [values] (a union; the result is in id order). */
    public fun oneOf(values: Collection<K>): Query<T> {
        require(values.isNotEmpty()) { "oneOf needs at least one value" }
        return values.map { eq(it) }.reduce { a, b -> a or b }
    }
}

/** For String indexes: records whose value starts with [text] (index order). */
public fun <T> TreasureMapIndex<T, String>.startsWith(text: String): Query<T> = prefixQuery(text)

// ======================================================================================
// Queries
// ======================================================================================

internal sealed class Source<T>

internal class Scan<T>(
    val start: ByteArray,
    val end: ByteArray?,
    val viaIndex: Boolean,
    val label: String,
    /**
     * The index serving this scan, if any (`people.index(Person::age)`): an `orderBy` on that index's own
     * property can then be identified with the index's order and streamed, and the entry keys can be split
     * into their value and id parts without decoding anything.
     */
    val index: TreasureMapIndex<T, *>? = null,
) : Source<T>() {
    /** Index sources: where the encoded value starts in an entry key (the index prefix length); -1 otherwise. */
    val valueStart: Int = index?.prefix?.size ?: -1

    /** The index's key kind, so an entry key can be split into value and id parts; null for a plain scan. */
    val kind: KeyKind? = index?.kind

    /** The index's own property name, when it was registered from a `KProperty1`; null otherwise. */
    val orderPropName: String? = index?.orderProp?.name
}

internal class Combine<T>(
    val and: Boolean,
    val left: Query<T>,
    val right: Query<T>,
) : Source<T>()

/** One ordering step: a comparator, plus what it is keyed on — enough to stream when it coincides with the source's own order. */
internal data class Order<T>(
    val cmp: Comparator<Pair<String, T>>,
    /** The (property) name the ordering is keyed on, for an `orderBy(Person::property)` step; null otherwise. */
    val prop: String? = null,
    /** True for `orderById`. */
    val byId: Boolean = false,
    val descending: Boolean = false,
)

/** How a [Query] refines its [Source]: filters, ordering, reversal, the skip/limit window, and an id prune. */
internal data class QueryShape<T>(
    val filters: List<(T) -> Boolean> = emptyList(),
    val orders: List<Order<T>> = emptyList(),
    val reverse: Boolean = false,
    val skipN: Int = 0,
    val limitN: Int = Int.MAX_VALUE,
    /**
     * Index intersection: when the planner drives an `and` condition with one index, this provides the OTHER
     * conjunct's own index matches (read as keys), and rows outside the set are dropped before their records
     * are fetched. It runs per evaluation (the index may have changed since the plan was built) and may report
     * no bound, in which case nothing is pruned. The whole condition is still re-checked afterwards.
     */
    val pruneIds: (suspend () -> Set<String>?)? = null,
)

/**
 * A lazy, immutable query over one collection. Builder calls return new queries.
 *
 * Evaluation order is fixed, whatever order you call the builders in:
 *   source (scan, index range, AND/OR) → `where` filters → ordering → `skip` → `limit`.
 * Without ordering, results come in the source's natural order: id order for collection scans, index
 * order (value, then id) for index queries — and that order is the source's to give, no sort needed.
 * `reversed()` on a plain source streams from the other end of the scan; so does `orderBy` on the very
 * property an integer or boolean index serves (the walk's order is provably the caller's order there;
 * a string or double index always materializes and sorts). On the streamed shapes — and on any source
 * queried without filters and without ordering — the `skip` window is served as keys: the skipped rows
 * are counted, not decoded or fetched. Multiple `orderBy` keys, orderings no index serves, `or`, and
 * `reversed()` over a custom `orderBy` materialize their matches in memory.
 */
public class Query<T> internal constructor(
    private val c: TreasureMapCollection<T>,
    private val store: ReadableStore,
    private val source: Source<T>,
    shape: QueryShape<T> = QueryShape(),
) {
    private val filters: List<(T) -> Boolean> = shape.filters
    private val orders: List<Order<T>> = shape.orders
    private val reverse: Boolean = shape.reverse
    private val skipN: Int = shape.skipN
    private val limitN: Int = shape.limitN
    private val pruneIds: (suspend () -> Set<String>?)? = shape.pruneIds

    private fun shape(): QueryShape<T> = QueryShape(filters, orders, reverse, skipN, limitN, pruneIds)

    private fun copy(shape: QueryShape<T>): Query<T> = Query(c, store, source, shape)

    // ---- builders ---------------------------------------------------------------------------

    /** Keep records matching [predicate]. Several calls are ANDed. Runs on decoded records. */
    public fun where(predicate: (T) -> Boolean): Query<T> = copy(shape().copy(filters = filters + predicate))

    /** Keep records satisfying [condition] (see [Condition]). Several calls are ANDed. */
    public fun where(condition: Condition<T>): Query<T> = where { condition.matches(it) }

    /**
     * Sort by a property: `orderBy(Person::name)`. The property may be nullable: nulls sort first when ascending
     * and last when [descending]. Call again to add tie-breakers. Streams when the source is a secondary index on
     * that very property whose kind's order the walk can prove (an `Int`/`Long` or `Boolean` index — a string or
     * double index materializes and sorts); otherwise materializes the matches in memory.
     */
    public fun <R : Comparable<R>> orderBy(
        property: KProperty1<T, R?>,
        descending: Boolean = false,
    ): Query<T> {
        val cmp: Comparator<Pair<String, T>> =
            if (descending) compareByDescending { property.get(it.second) } else compareBy { property.get(it.second) }
        return copy(shape().copy(orders = orders + Order(cmp, prop = property.name, descending = descending)))
    }

    /** Sort by [selector]; call again to add tie-breakers. Materializes the matches in memory. */
    public fun <R : Comparable<R>> orderBy(
        descending: Boolean = false,
        selector: (T) -> R,
    ): Query<T> {
        val cmp: Comparator<Pair<String, T>> =
            if (descending) compareByDescending { selector(it.second) } else compareBy { selector(it.second) }
        return copy(shape().copy(orders = orders + Order(cmp, descending = descending)))
    }

    /** Sort by record id. Streams from the source's own id order (backwards for `descending = true`). */
    public fun orderById(descending: Boolean = false): Query<T> {
        val cmp: Comparator<Pair<String, T>> = if (descending) compareByDescending { it.first } else compareBy { it.first }
        return copy(shape().copy(orders = orders + Order(cmp, byId = true, descending = descending)))
    }

    /**
     * Reverse the final order (after any `orderBy`). On a plain source — no `orderBy`, no `or` — the scan itself
     * runs backwards from the top and streams; otherwise the matches materialize and reverse in memory.
     */
    public fun reversed(): Query<T> = copy(shape().copy(reverse = !reverse))

    /**
     * Skip the first [n] results (after filtering and ordering). On the streamed shapes — and on any source
     * queried without filters and without ordering — the skipped rows are counted as raw keys (not decoded,
     * not fetched), so a deep page does not pay for the pages before it; `explain()` says which path it took.
     */
    public fun skip(n: Int): Query<T> {
        require(n >= 0)
        return copy(shape().copy(skipN = n))
    }

    /** Keep at most [n] results (after filtering, ordering and skipping). */
    public fun limit(n: Int): Query<T> {
        require(n >= 0)
        return copy(shape().copy(limitN = n))
    }

    /** Zero-based page of [size] results: `page(n, size)` is `skip(n * size).limit(size)`. */
    public fun page(
        number: Int,
        size: Int,
    ): Query<T> {
        require(number >= 0 && size > 0)
        return skip(number * size).limit(size)
    }

    /** Run against a [Snapshot] (or any [ReadableStore]) instead of the live db. */
    public fun from(s: ReadableStore): Query<T> = Query(c, s, source, shape())

    /** Records matched by both queries; keeps this query's order. */
    public infix fun and(other: Query<T>): Query<T> = combine(true, other)

    /** Records matched by either query; the result is in id order. */
    public infix fun or(other: Query<T>): Query<T> = combine(false, other)

    private fun combine(
        and: Boolean,
        other: Query<T>,
    ): Query<T> {
        require(other.c === c) { "queries from different collections cannot be combined" }
        return Query(c, store, Combine(and, this, other))
    }

    // ---- evaluation -------------------------------------------------------------------------

    /**
     * The ids this query's SOURCE matches, read from the index entries alone (an entry's value is the record
     * id): no record fetched, nothing decoded. Null when the source bounds nothing usable for pruning — a
     * plain collection scan. An `or` unions its sides, an `and` intersects them, and an existing prune on
     * this query narrows the result further. Re-read on every call, so live queries see the current index.
     */
    internal suspend fun indexIds(): Set<String>? {
        val own =
            when (val s = source) {
                is Scan -> {
                    if (s.viaIndex) {
                        store.scan(s.start, s.end, descending = false).map { kv -> kv.value.decodeToString() }.toSet()
                    } else {
                        null // a plain collection scan bounds nothing
                    }
                }

                is Combine -> {
                    val l = s.left.indexIds()
                    val r = s.right.indexIds()
                    when {
                        l == null || r == null -> null
                        s.and -> l intersect r
                        else -> l + r
                    }
                }
            }
        val narrowed = pruneIds?.invoke()
        return when {
            own == null -> null
            narrowed == null -> own
            else -> own intersect narrowed
        }
    }

    /**
     * Narrows this query's candidates by [other]'s index matches before they are fetched. The providers
     * compose: a query pruned twice keeps only ids both prunes matched.
     */
    internal fun prunedBy(other: suspend () -> Set<String>?): Query<T> {
        val mine = pruneIds
        val both: suspend () -> Set<String>? = {
            val a = mine?.invoke()
            val b = other()
            when {
                a == null -> b
                b == null -> a
                else -> a intersect b
            }
        }
        return copy(shape().copy(pruneIds = both))
    }

    /**
     * The source's rows in its natural order, forwards ([descending] = false) or from the top down — straight from
     * the store. A positive [skipRaw] skips the source's first [skipRaw] entries **as keys**: dropped entries are
     * counted but neither decoded nor, on an index source, fetched — a deep page does not pay for the pages before
     * it. With [runAware] (the descending index walk, where the skip must count the re-ordered tie runs) the
     * skipped prefix is counted run-aware: whole runs as keys, the run holding the line buffered and trimmed.
     */
    private fun rows(
        s: Scan<T>,
        descending: Boolean,
        skipRaw: Int = 0,
        runAware: Boolean = false,
    ): Flow<Pair<String, T>> {
        val scanned = store.scan(s.start, s.end, descending).droppingExpired(s.viaIndex)
        // index intersection: an `and` plan prunes this scan by the other conjunct's own index matches — an
        // entry's value IS the record id, so the test reads bytes only. It runs inside the collection (the
        // other index may have changed since the plan was built) and before the skip window, which counts
        // final rows.
        val pruned =
            if (pruneIds == null) {
                scanned
            } else {
                flow {
                    val ids = pruneIds.invoke()
                    if (ids == null) {
                        emitAll(scanned) // the other conjunct bounds nothing: fall back to the plain range
                    } else {
                        val idOfEntry: (KeyValue) -> String =
                            if (s.viaIndex) {
                                { kv -> kv.value.decodeToString() }
                            } else {
                                { kv -> c.idOf(kv.key) }
                            }
                        emitAll(scanned.filter { kv -> idOfEntry(kv) in ids })
                    }
                }
            }
        val preSkipped =
            if (skipRaw <= 0) {
                pruned
            } else if (runAware) {
                pruned.dropIndexRuns(skipRaw, s.valueStart, s.kind!!)
            } else {
                pruned.drop(skipRaw)
            }
        return if (!s.viaIndex) {
            preSkipped.map { kv -> c.idOf(kv.key) to c.decode(kv.value) }
        } else {
            fetchByIndex(preSkipped)
        }
    }

    /**
     * Filters a scan's raw entries to the unexpired ones. A no-op unless the collection has ttl metadata
     * (one lazy discovery per session); when it does, every entry pays one point read of its expiry — an
     * index entry's value IS the record id, a plain scan's id sits behind the prefix. The ttl read follows
     * the query's own store, so a snapshot filters by the snapshot's data.
     */
    private fun Flow<KeyValue>.droppingExpired(viaIndex: Boolean): Flow<KeyValue> =
        flow {
            if (!c.ttlActive()) {
                emitAll(this@droppingExpired)
            } else {
                val now = c.nowMillis()
                collect { kv ->
                    val id = if (viaIndex) kv.value.decodeToString() else c.idOf(kv.key)
                    if (!c.isExpired(c.deadlineOf(id, store), now)) emit(kv)
                }
            }
        }

    private fun base(): Flow<Pair<String, T>> =
        when (val s = source) {
            is Scan -> {
                rows(s, descending = false)
            }

            is Combine -> {
                flow {
                    val left = s.left.from(store)
                    val right = s.right.from(store)
                    if (s.and) {
                        val ids = right.ids().toHashSet()
                        emitAll(left.flow().filter { it.first in ids })
                    } else {
                        val merged = HashMap<String, T>()
                        left.flow().collect { merged[it.first] = it.second }
                        right.flow().collect { if (it.first !in merged) merged[it.first] = it.second }
                        emitAll(
                            merged.entries
                                .sortedBy { it.key }
                                .map { it.key to it.value }
                                .asFlow(),
                        )
                    }
                }
            }
        }

    /**
     * Index entries carry only the record id. Fetching each record separately would pay a dispatcher switch per
     * record (about as expensive as the read itself), so the ids are fetched in batches: small at first so
     * `first()` / `limit(n)` stay cheap, doubling up to 256.
     */
    private fun fetchByIndex(rows: Flow<KeyValue>): Flow<Pair<String, T>> =
        flow {
            var target = 8
            val ids = ArrayList<String>()
            rows.collect { kv ->
                ids.add(kv.value.decodeToString())
                if (ids.size >= target) {
                    for (item in fetchRecords(ids)) emit(item)
                    ids.clear()
                    target = minOf(target * 2, MAX_FETCH_BATCH)
                }
            }
            if (ids.isNotEmpty()) for (item in fetchRecords(ids)) emit(item)
        }

    private suspend fun fetchRecords(ids: List<String>): List<Pair<String, T>> {
        val values = store.fetchMany(ids.map { c.keyFor(it) })
        val out = ArrayList<Pair<String, T>>(ids.size)
        for (i in ids.indices) values[i]?.let { out.add(ids[i] to c.decode(it)) }
        return out
    }

    private fun pipeline(): Flow<Pair<String, T>> {
        val plan = streamedPipeline()
        var f = plan?.second ?: materializedPipeline()
        if (skipN > 0 && plan?.third != true) f = f.drop(skipN)
        if (limitN != Int.MAX_VALUE) f = f.take(limitN)
        return f
    }

    /** Which streamed order this query's source can serve: its explain() note, the walk direction, and whether ties must be re-ordered. */
    private fun streamingCase(s: Scan<T>): Triple<String, Boolean, Boolean>? =
        when {
            // nothing to order (the natural order was always streaming) except a plain reversal, which streams backwards
            orders.isEmpty() && reverse -> {
                Triple("source order backwards, streamed", true, false)
            }

            orders.isEmpty() || reverse || orders.size != 1 -> {
                null
            }

            // several keys, or a reversal over a custom sort: sort as before
            !s.viaIndex && orders[0].byId -> {
                idCase(orders[0])
            }

            s.viaIndex && streamedKind(s.kind) && orders[0].prop != null && orders[0].prop == s.orderPropName -> {
                indexCase(orders[0])
            }

            else -> {
                null
            }
        }

    /**
     * Whether an index of this kind may stream its order AS the caller's order — only when the kind's natural
     * comparator provably equals the encoded byte order and merges exactly what the encoding merges: INTEGER and
     * BOOLEAN do. Doubles do not (the encoding merges +0.0 with -0.0, which the comparator's total order keeps
     * apart) and strings do not (UTF-16 code-unit compare vs the encoding's code-point order) — an `orderBy` on
     * such an index always materializes instead of claiming an order the raw walk cannot prove.
     */
    private fun streamedKind(kind: KeyKind?): Boolean =
        when (kind) {
            KeyKind.INTEGER, KeyKind.BOOLEAN -> true
            else -> false
        }

    /** A collection scan IS id-ordered: orderById is the stream itself (downwards for descending). */
    private fun idCase(o: Order<T>): Triple<String, Boolean, Boolean> =
        Triple((if (o.descending) "id order backwards" else "id order") + ", streamed", o.descending, false)

    /** The served index's own order, walked down or up; a downward walk re-orders equal-value ties. */
    private fun indexCase(o: Order<T>): Triple<String, Boolean, Boolean> =
        Triple(
            (if (o.descending) "index order backwards" else "index order") + ", streamed" +
                (if (o.descending) " (ties in id order)" else ""),
            o.descending,
            o.descending,
        )

    /**
     * When the ordering asked for IS the source's natural order — backwards, or by the very property an index
     * serves — the sort disappears: the source streams from its far end and the pipeline keeps constant memory.
     * Returns the explain() line and the streaming flow, or null to sort in memory as before.
     */
    private fun streamedPipeline(): Triple<String, Flow<Pair<String, T>>, Boolean>? =
        (source as? Scan)?.let { s ->
            streamingCase(s)?.let { (note, down, reorderTies) -> streamedPlan(s, note, down, reorderTies) }
                ?: naturalSkip(s)
        }

    /**
     * The streamed plan for one order-claiming shape. The skip is served at the source (keys only) when the
     * streamed order IS the final row order: dropped entries are counted there, neither decoded nor fetched —
     * with filters it drops after the filter as before. (reorderTies only fires on a whitelisted index, so its
     * runs are always countable here; rows() turns it into the run-aware skip.)
     */
    private fun streamedPlan(
        s: Scan<T>,
        note: String,
        down: Boolean,
        reorderTies: Boolean,
    ): Triple<String, Flow<Pair<String, T>>, Boolean> {
        val skipServed = filters.isEmpty()
        return Triple(note, streamedRows(s, down, reorderTies, skipServed), skipServed)
    }

    /**
     * With no orders and no filters the source's own order IS the result's (that is the documented natural
     * order), so a skip window drops right at the scan — keys only, no decode, no record fetch. Only worth a
     * plan when there is a window; otherwise the plain pipeline is already the whole answer.
     */
    private fun naturalSkip(s: Scan<T>): Triple<String, Flow<Pair<String, T>>, Boolean>? {
        val unordered = orders.isEmpty() && !reverse
        return if (unordered && filters.isEmpty() && skipN > 0) {
            Triple("source order, streamed", streamedRows(s, down = false, reorderTies = false, skipServed = true), true)
        } else {
            null
        }
    }

    private fun streamedRows(
        s: Scan<T>,
        down: Boolean,
        reorderTies: Boolean,
        skipServed: Boolean,
    ): Flow<Pair<String, T>> =
        flow {
            var f = rows(s, down, if (skipServed) skipN else 0, reorderTies && skipServed)
            for (p in filters) f = f.filter { p(it.second) }
            if (reorderTies) f = f.stabilizeTies(orders[0].cmp)
            emitAll(f)
        }

    /**
     * Drops the first [skipN] entries of an index walk of whole runs (equal value = one run, re-emitted with ids
     * ascending) as the final ordering expects. Entire runs before the line are counted from their keys only — no
     * record fetched, no type decoded; the run that CONTAINS the line is buffered (bounded by that one run's size),
     * sorted by id ascending, trimmed at the line, and fetched from there on. Everything after the boundary streams
     * through, leaving tie re-ordering to the downstream [stabilizeTies] this is composed with.
     */
    private fun Flow<KeyValue>.dropIndexRuns(
        skipN: Int,
        valueStart: Int,
        kind: KeyKind,
    ): Flow<KeyValue> =
        channelFlow {
            // the source is read by one coroutine into a small channel; this loop drains it, counts the skipped
            // runs and emits from the skip line on — send suspends when the buffer fills, keeping the scan back-pressured
            val link = Channel<KeyValue>(64)
            val reader =
                launch {
                    try {
                        this@dropIndexRuns.collect { kv -> link.send(kv) }
                    } finally {
                        link.close()
                    }
                }
            var remaining = skipN
            var run = ArrayList<KeyValue>()
            var prevKey: ByteArray? = null
            var prevValueEnd = -1
            var atBoundary = false
            var kv = link.receiveCatching().getOrNull()
            while (kv != null) {
                val valueEnd = encodedValueParts(kv.key, valueStart, kind).first
                val emitThis =
                    when {
                        atBoundary -> {
                            true
                        }

                        // a value change closes the buffered run: is the line above it, or inside it?
                        prevKey != null && !sameValueRun(prevKey, prevValueEnd, kv.key, valueEnd, valueStart) -> {
                            when {
                                remaining >= run.size -> {
                                    remaining -= run.size
                                    run = ArrayList()
                                    atBoundary = remaining <= 0
                                    atBoundary // true exactly when the line happens to fall on this very boundary
                                }

                                else -> {
                                    for (entry in run.tailUnderSkipLine(remaining, valueStart, kind)) send(entry)
                                    run = ArrayList()
                                    atBoundary = true
                                    true
                                }
                            }
                        }

                        else -> {
                            false
                        }
                    }
                if (emitThis) {
                    send(kv)
                } else {
                    prevKey = kv.key
                    prevValueEnd = valueEnd
                    run.add(kv)
                }
                kv = link.receiveCatching().getOrNull()
            }
            // the source ended: the last buffered run may still hold the line
            if (!atBoundary && run.isNotEmpty() && remaining < run.size) {
                for (entry in run.tailUnderSkipLine(remaining, valueStart, kind)) send(entry)
            }
            reader.join()
        }

    /** The entries of one buffered run from the skip line on, in the run's final order (ids ascending). */
    private fun List<KeyValue>.tailUnderSkipLine(
        drop: Int,
        valueStart: Int,
        kind: KeyKind,
    ): List<KeyValue> =
        sortedBy { kv -> kv.key.decodeToString(encodedValueParts(kv.key, valueStart, kind).second, kv.key.size) }
            .drop(drop)

    /** True when two entry keys carry the same encoded value bytes (values start at [start] in both keys). */
    private fun sameValueRun(
        aKey: ByteArray,
        aEnd: Int,
        bKey: ByteArray,
        bEnd: Int,
        start: Int,
    ): Boolean = aEnd - start == bEnd - start && (start until aEnd).none { aKey[it] != bKey[it] }

    /** The old materializing pipeline: fetch, filter, sort (stable), reverse. */
    private fun materializedPipeline(): Flow<Pair<String, T>> {
        var f = base()
        for (p in filters) f = f.filter { p(it.second) }
        if (orders.isNotEmpty() || reverse) {
            val upstream = f
            val cmp = if (orders.isEmpty()) null else orders.map { it.cmp }.reduce { a, b -> a.then(b) }
            f =
                flow {
                    var list = upstream.toList()
                    if (cmp != null) list = list.sortedWith(cmp)
                    if (reverse) list = list.asReversed()
                    emitAll(list.asFlow())
                }
        }
        return f
    }

    /**
     * Buffers each run of rows that compare equal and emits the run with ids ASCENDING: exactly the tie order
     * the in-memory stable sort used to produce for rows that arrive grouped by (value, then descending id).
     */
    private fun Flow<Pair<String, T>>.stabilizeTies(cmp: Comparator<Pair<String, T>>): Flow<Pair<String, T>> =
        flow {
            var group = ArrayList<Pair<String, T>>()
            var open = false
            collect { row ->
                if (open && cmp.compare(group.last(), row) == 0) {
                    group.add(row)
                } else {
                    if (open) emitAll(group.sortedBy { it.first }.asFlow()) // this row starts a new group: flush the old one
                    group = ArrayList()
                    group.add(row)
                    open = true
                }
            }
            if (open) emitAll(group.sortedBy { it.first }.asFlow())
        }

    /** The results as a cold [Flow] of `(id, record)`; combine freely with Flow operators. */
    public fun flow(): Flow<Pair<String, T>> =
        flow {
            c.ensureReady()
            emitAll(pipeline())
        }

    // ---- observing --------------------------------------------------------------------------
    internal fun dependencies(): List<KeyRange> =
        when (val s = source) {
            is Scan -> if (s.viaIndex) listOf(KeyRange(s.start, s.end), c.recordRange()) else listOf(KeyRange(s.start, s.end))
            is Combine -> s.left.dependencies() + s.right.dependencies()
        }

    /**
     * The current results, then the full result again whenever a write could have changed it. Identical
     * consecutive results are suppressed, and bursts of writes may be coalesced into one emission (use
     * `debounce` for more control). Only for live queries: it cannot be combined with [from]. The flow ends
     * when the database is closed.
     */
    public fun observe(): Flow<List<Pair<String, T>>> {
        check(store === c.db()) { "observe() needs a live query: remove the from(...) call" }
        return c.db().observeRanges(dependencies()) { toList() }.distinctUntilChanged()
    }

    /** Like [observe], but only the records. */
    public fun observeValues(): Flow<List<T>> = observe().map { rows -> rows.map { it.second } }

    /** Like [observe], but only the number of matches (emits only when the count changes). */
    public fun observeCount(): Flow<Int> {
        check(store === c.db()) { "observeCount() needs a live query: remove the from(...) call" }
        return c.db().observeRanges(dependencies()) { count() }.distinctUntilChanged()
    }

    // ---- terminal operations ----------------------------------------------------------------

    /** Runs the query and returns the matches as `(id, record)` pairs. */
    public suspend fun toList(): List<Pair<String, T>> = flow().toList()

    /** Runs the query and returns just the records. */
    public suspend fun values(): List<T> = flow().map { it.second }.toList()

    /** Runs the query and returns just the ids. */
    public suspend fun ids(): List<String> = flow().map { it.first }.toList()

    /** The first match as an `(id, record)` pair, or null if nothing matches. Reads only as much as it needs. */
    public suspend fun firstOrNull(): Pair<String, T>? = copy(shape().copy(limitN = minOf(limitN, 1))).flow().firstOrNull()

    /**
     * The first match as an `(id, record)` pair.
     *
     * @throws NoSuchElementException if nothing matches.
     */
    public suspend fun first(): Pair<String, T> = firstOrNull() ?: throw NoSuchElementException("the query matched nothing")

    /** The number of matches. */
    public suspend fun count(): Int {
        var n = 0
        flow().collect { n++ }
        return n
    }

    /** Whether at least one record matches. */
    public suspend fun any(): Boolean = firstOrNull() != null

    /** Projection: map every match to [transform]'s result. */
    public suspend fun <R> select(transform: (T) -> R): List<R> = flow().map { transform(it.second) }.toList()

    /** Folds the matching records into one value, starting from [initial]. */
    public suspend fun <A> fold(
        initial: A,
        operation: (A, T) -> A,
    ): A {
        var acc = initial
        flow().collect { acc = operation(acc, it.second) }
        return acc
    }

    /** Deletes every match (index entries included), atomically. Returns how many were deleted. */
    public suspend fun delete(): Int =
        c.db().transaction {
            val matches = from(c.db()).ids()
            for (id in matches) c.delete(id)
            matches.size
        }

    /** Replaces every match with [transform]'s result (index entries included), atomically. Returns how many. */
    public suspend fun update(transform: suspend (T) -> T): Int =
        c.db().transaction {
            val matches = from(c.db()).toList()
            for ((id, v) in matches) c.put(id, transform(v))
            matches.size
        }

    /** A human-readable description of how the query runs, for debugging and tuning. */
    public fun explain(): String {
        val plan = streamedPipeline()
        val sb = StringBuilder(describe(source))
        pruneIds?.let { sb.append("\n  prune: candidates limited by the other index condition (read as keys)") }
        if (filters.isNotEmpty()) sb.append("\n  filter: ${filters.size} predicate(s) on decoded records")
        if (orders.isNotEmpty() || reverse) sb.append("\n  sort: ${plan?.first ?: "in memory"}")
        if (skipN > 0) {
            sb.append("\n  skip $skipN")
            if (plan?.third == true) sb.append(" (served by the source: keys only)")
        }
        if (limitN != Int.MAX_VALUE) sb.append("\n  limit $limitN")
        return sb.toString()
    }

    private fun describe(s: Source<T>): String =
        when (s) {
            is Scan -> {
                s.label
            }

            is Combine -> {
                val left = s.left.explain().replace("\n", "\n  ")
                val right = s.right.explain().replace("\n", "\n  ")
                "($left)\n  ${if (s.and) "AND" else "OR"}\n($right)"
            }
        }
}

/**
 * Returns the typed collection [name] of this database, stored with [format] (ProtoBuf by default).
 *
 * Register [TreasureMapCollection.index]es and [TreasureMapCollection.migrateFrom] migrations in [configure], before the first use.
 * A [schemaVersion] above 1 declares that the record layout changed incompatibly since version 1.
 *
 * ```
 * val people = db.collection<Person>("people", schemaVersion = 2) {
 *     index(Person::age)
 *     migrateFrom<PersonV1>(version = 1) { old -> Person(old.name, old.age, city = "unknown") }
 * }
 * ```
 */
@OptIn(ExperimentalSerializationApi::class)
public inline fun <reified T> TreasureMapDb.collection(
    name: String,
    format: BinaryFormat = ProtoBuf,
    schemaVersion: Int = 1,
    configure: TreasureMapCollection<T>.() -> Unit = {},
): TreasureMapCollection<T> = TreasureMapCollection(this, name, serializer<T>(), format, schemaVersion).apply(configure)
