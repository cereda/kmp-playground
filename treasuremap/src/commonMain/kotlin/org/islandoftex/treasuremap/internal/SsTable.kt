// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap.internal

import kotlinx.atomicfu.atomic
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import okio.Buffer
import okio.BufferedSink
import okio.FileHandle
import okio.FileSystem
import okio.IOException
import okio.Path
import okio.buffer
import org.islandoftex.treasuremap.TreasureMapCorruptionException

/*
 * SSTable v3 layout (ints big-endian, magic "TRSRMP03"). Every block is stored as  [payload][type:1][crc32c:4]
 * where crc covers payload+type and type is 0 = raw, 1 = LZ4 (payload = varint rawLen + lz4 data).
 *
 *   data block*  : entries  [varint shared][varint unshared][varint valLen+1 (0 = tombstone)][key suffix][value]
 *                  keys are prefix-compressed against the previous key; the first entry has shared = 0
 *   index block  : varint n, then n x ([varint shared][varint unshared][first-key suffix][varint blockSize]),
 *                  then the table's largest key as [varint length][key]; its smallest key is the first block's first key
 *                  (offsets are implicit: data blocks are contiguous from offset 0)
 *   bloom block  : [format:1][probes k:1][n x 64-byte blocks]  (cache-line-blocked filter, see Bloom.kt)
 *   footer (48 B): indexOff, indexLen, bloomOff, bloomLen, entryCount, MAGIC   (8 bytes each)
 */
private const val DEAD = -1
private const val FOOTER_SIZE = 48
private const val MAGIC = 0x545253524D503033L // "TRSRMP03"
private const val BLOCK_SLACK = 256 // room for the last entry before a block is cut

internal class SsTableWriter(
    private val fs: FileSystem,
    private val path: Path,
    private val blockBytes: Int,
    private val bitsPerKey: Int,
    private val compress: Boolean,
    expectedKeys: Long,
) {
    private val sink: BufferedSink = fs.sink(path).buffer()
    private var offset = 0L
    private var buf = ByteArray(blockBytes + BLOCK_SLACK) // the block being built; entries are encoded straight into this array
    private var len = 0
    private var out = ByteArray(0) // reusable scratch for the stored form of a block: [payload][type]
    private val compressor = Lz4.Compressor()
    private var blockEmpty = true
    private var blockFirstKey: ByteArray = EMPTY_BYTES
    private val index = Buffer()
    private var prevIndexKey: ByteArray = EMPTY_BYTES
    private var blockCount = 0
    private val bloom = BloomBuilder(expectedKeys, bitsPerKey)
    private var lastKey: ByteArray? = null
    var count = 0L
        private set

    private fun ensure(extra: Int) {
        if (len + extra > buf.size) buf = buf.copyOf(maxOf(buf.size * 2, len + extra))
    }

    /** LEB128, the same bytes as [writeVarint]; [v] is never negative. */
    private fun putVarint(v: Int) {
        ensure(5)
        var x = v
        while ((x and 0x7F.inv()) != 0) {
            buf[len++] = ((x and 0x7F) or 0x80).toByte()
            x = x ushr 7
        }
        buf[len++] = x.toByte()
    }

    /** Keys must be added in strictly ascending order. */
    fun add(
        key: ByteArray,
        value: ByteArray?,
    ) {
        // One pass over the shared prefix serves both the ordering check and the prefix compression (they used to be two).
        val last = lastKey
        val lcp = if (last == null) 0 else commonPrefix(last, key)
        if (last != null) {
            // strictly ascending: at the first differing byte the new key is larger, or the old key is a proper prefix of the new one
            val ascending =
                if (lcp < last.size && lcp < key.size) {
                    (key[lcp].toInt() and 0xFF) > (last[lcp].toInt() and 0xFF)
                } else {
                    key.size > last.size
                }
            require(ascending) { "keys must be strictly ascending" }
        }
        lastKey = key
        val shared: Int
        if (blockEmpty) {
            blockFirstKey = key
            blockEmpty = false
            shared = 0
        } else {
            shared = lcp
        }
        val unshared = key.size - shared
        putVarint(shared)
        putVarint(unshared)
        putVarint(if (value == null) 0 else value.size + 1)
        ensure(unshared + (value?.size ?: 0))
        key.copyInto(buf, len, shared, key.size)
        len += unshared
        if (value != null) {
            value.copyInto(buf, len)
            len += value.size
        }
        bloom.add(BloomFilter.hash(key))
        count++
        if (len >= blockBytes) flushBlock()
    }

    /**
     * Writes `raw[0, rawLen)` as payload + type + crc and returns the total stored size. The stored form is assembled
     * once in a reusable array (it used to be copied six times per block).
     */
    private fun writeBlock(
        raw: ByteArray,
        rawLen: Int,
        tryCompress: Boolean,
    ): Long {
        val worst = Lz4.maxCompressedSize(rawLen) + 6 + 1 // varint header, LZ4 data, type byte
        if (out.size < worst) out = ByteArray(maxOf(worst, rawLen + 7))
        var payloadLen = -1
        var type = 0
        if (tryCompress && rawLen >= 64) {
            var p = 0
            var x = rawLen
            while ((x and 0x7F.inv()) != 0) {
                out[p++] = ((x and 0x7F) or 0x80).toByte()
                x = x ushr 7
            }
            out[p++] = x.toByte()
            val framed = p + compressor.compress(raw, rawLen, out, p)
            // keep only if saves >12.5%
            if (framed < rawLen - (rawLen shr 3)) {
                payloadLen = framed
                type = 1
            }
        }
        if (payloadLen < 0) {
            raw.copyInto(out, 0, 0, rawLen)
            payloadLen = rawLen
        }
        out[payloadLen] = type.toByte()
        val bodyLen = payloadLen + 1
        sink.write(out, 0, bodyLen)
        sink.writeInt(Crc32c.compute(out, 0, bodyLen))
        val size = bodyLen + 4L
        offset += size
        return size
    }

    private fun flushBlock() {
        if (blockEmpty) return
        val size = writeBlock(buf, len, compress)
        len = 0
        val shared = commonPrefix(prevIndexKey, blockFirstKey)
        index.writeVarint(shared.toLong())
        index.writeVarint((blockFirstKey.size - shared).toLong())
        index.write(blockFirstKey, shared, blockFirstKey.size - shared)
        index.writeVarint(size)
        prevIndexKey = blockFirstKey
        blockCount++
        blockEmpty = true
    }

    fun finish(): Long {
        flushBlock()
        val idx = Buffer()
        idx.writeVarint(blockCount.toLong())
        idx.write(index.readByteArray())
        val maxKey = lastKey ?: EMPTY_BYTES // lets readers skip tables that cannot hold a key or overlap a scan
        idx.writeVarint(maxKey.size.toLong())
        idx.write(maxKey)
        val indexOffset = offset
        val indexBytes = idx.readByteArray()
        val indexLen = writeBlock(indexBytes, indexBytes.size, false)
        val bloomOffset = offset
        val bloomBytes = bloom.build().serialize()
        val bloomLen = writeBlock(bloomBytes, bloomBytes.size, false)
        sink
            .writeLong(indexOffset)
            .writeLong(indexLen)
            .writeLong(bloomOffset)
            .writeLong(bloomLen)
            .writeLong(count)
            .writeLong(MAGIC)
        sink.flush()
        sink.close()
        return count
    }

    fun abort() {
        ignoringErrors { sink.close() }
        fs.delete(path, mustExist = false)
    }
}

/**
 * One block's entries, materialized for a backwards walk over a table (the walk itself costs nothing per step).
 */
private class DescWindow(
    val entries: List<Pair<ByteArray, ByteArray?>>,
) {
    var pos = entries.size - 1
}

/**
 * Decodes prefix-compressed entries of one block. The current key lives in ONE reusable buffer (each entry
 * only rewrites the bytes after its shared prefix), so scanning past non-matching entries allocates nothing;
 * call [keyCopy] only for the entry you actually keep.
 */
private class BlockCursor(
    private val r: ByteReader,
) {
    private var buf = ByteArray(64)
    private var keyLen = 0
    private var vl = 0

    fun next(): Boolean {
        if (!r.hasMore) return false
        val shared = r.varint().toInt()
        val unshared = r.varint().toInt()
        vl = r.varint().toInt()
        if (shared < 0 || shared > keyLen) throw TreasureMapCorruptionException("bad block entry")
        if (unshared < 0 || unshared > r.limit - r.pos) throw TreasureMapCorruptionException("bad block entry")
        val newLen = shared + unshared
        if (newLen > buf.size) buf = buf.copyOf(maxOf(newLen, buf.size * 2)) // keeps the shared prefix
        r.copyTo(buf, shared, unshared)
        keyLen = newLen
        return true
    }

    fun keyCopy(): ByteArray = buf.copyOf(keyLen)

    fun compareKeyTo(target: ByteArray): Int = compareBytes(buf, keyLen, target)

    fun value(): ByteArray? = if (vl == 0) null else r.bytes(vl - 1)

    fun skipValue() {
        if (vl > 0) r.skip(vl - 1)
    }
}

internal class SsTable private constructor(
    file: TableFile,
    index: TableIndex,
    private val bloom: BloomFilter,
    private val cache: BlockCache?,
    info: TableInfo,
) {
    /** Where the table lives: its path, the file system, and the primary handle. */
    private class TableFile(
        val path: Path,
        val fs: FileSystem,
        val handle: FileHandle,
    )

    /** The in-memory block index: first key, offset and size of every data block, and the table's largest key. */
    private class TableIndex(
        val firstKeys: Array<ByteArray>,
        val offsets: LongArray,
        val sizes: IntArray,
        val maxKey: ByteArray,
    )

    /** What identifies and sizes the table; [readHandleCount] is how many handles block reads rotate over (the primary one included). */
    private class TableInfo(
        val id: Long,
        val rank: Long,
        val entryCount: Long,
        val fileSize: Long,
        val readHandleCount: Int,
    )

    /** The footer fields [load] needs, read from the last [FOOTER_SIZE] bytes of the file. */
    private class Footer(
        val fileSize: Long,
        val indexOffset: Long,
        val indexLen: Int,
        val bloomOffset: Long,
        val bloomLen: Int,
        val entryCount: Long,
    ) {
        /** The offsets and lengths come from the file with no checksum over them: everything must lie inside the file,
         *  or decoding would read in undefined ways. */
        fun validate(path: Path) {
            val payloadEnd = fileSize - FOOTER_SIZE
            val inRange =
                indexOffset >= 0 && bloomOffset >= 0 && indexLen >= 0 && bloomLen >= 0 &&
                    indexOffset <= payloadEnd && bloomOffset <= payloadEnd &&
                    indexLen.toLong() <= payloadEnd - indexOffset && bloomLen.toLong() <= payloadEnd - bloomOffset
            if (!inRange) throw TreasureMapCorruptionException("$path: footer fields point outside the file")
        }
    }

    val id: Long = info.id
    val rank: Long = info.rank
    val entryCount: Long = info.entryCount
    val fileSize: Long = info.fileSize

    /** The largest key in the table. */
    val maxKey: ByteArray = index.maxKey
    private val readHandleCount: Int = info.readHandleCount
    private val path: Path = file.path
    private val fs: FileSystem = file.fs
    private val handle: FileHandle = file.handle
    private val firstKeys: Array<ByteArray> = index.firstKeys
    private val offsets: LongArray = index.offsets
    private val sizes: IntArray = index.sizes

    /** The smallest key in the table (the first key of its first block). */
    val minKey: ByteArray get() = if (firstKeys.isEmpty()) EMPTY_BYTES else firstKeys[0]

    /**
     * True if some key of this table may lie in `[start, end)` (null bounds are open).
     * A table that does not overlap cannot matter to the scan.
     */
    fun overlaps(
        start: ByteArray?,
        end: ByteArray?,
    ): Boolean {
        if (firstKeys.isEmpty()) return false
        return (start == null || compareBytes(maxKey, start) >= 0) && (end == null || compareBytes(firstKeys[0], end) < 0)
    }

    // Readers pin a table while they use it. A table that compaction removed is "retired" and destroyed as soon as
    // the last reader unpins it. All of this is lock-free; DEAD means destroyed (nobody can pin it any more).
    private val pins = atomic(0)
    private val retired = atomic(false)

    /** False if the table was already destroyed: the caller must take a fresh view of the tables and retry. */
    fun tryPin(): Boolean {
        while (true) {
            val p = pins.value
            if (p < 0) return false
            if (pins.compareAndSet(p, p + 1)) return true
        }
    }

    /** Releases a pin. Returns true if the caller must now [destroy] the table (it was retired meanwhile). */
    fun unpin(): Boolean {
        val p = pins.decrementAndGet()
        return p == 0 && retired.value && pins.compareAndSet(0, DEAD)
    }

    /**
     * Called after the table has been removed from the current table list. Returns true if nobody is using it,
     * so the caller must [destroy] it now; otherwise the last reader's [unpin] does.
     */
    fun retire(): Boolean {
        retired.value = true
        return pins.compareAndSet(0, DEAD)
    }

    companion object {
        fun load(
            fs: FileSystem,
            path: Path,
            id: Long,
            rank: Long,
            cache: BlockCache?,
            readHandles: Int = 4,
        ): SsTable {
            val handle = openSharedReadOnly(fs, path)
            try {
                val footer = readFooter(handle, path)
                val index = readIndex(decodeBlock(handle.readFully(footer.indexOffset, footer.indexLen), path), path)
                val bloom = BloomFilter.parse(decodeBlock(handle.readFully(footer.bloomOffset, footer.bloomLen), path))
                val info = TableInfo(id, rank, footer.entryCount, footer.fileSize, readHandles.coerceAtLeast(1))
                return SsTable(TableFile(path, fs, handle), index, bloom, cache, info)
            } catch (t: Throwable) {
                ignoringErrors { handle.close() }
                throw t
            }
        }

        private fun readFooter(
            handle: FileHandle,
            path: Path,
        ): Footer {
            val size = handle.size()
            if (size < FOOTER_SIZE) throw TreasureMapCorruptionException("$path: too small")
            val f = ByteReader(handle.readFully(size - FOOTER_SIZE, FOOTER_SIZE))
            val indexOffset = f.long()
            val indexLen = f.long().toInt()
            val bloomOffset = f.long()
            val bloomLen = f.long().toInt()
            val count = f.long()
            val magic = f.long()
            if (magic != MAGIC) {
                throw TreasureMapCorruptionException(
                    "$path: bad magic / unsupported version (file size $size, found 0x${magic.toULong().toString(16)})",
                )
            }
            val footer = Footer(size, indexOffset, indexLen, bloomOffset, bloomLen, count)
            footer.validate(path)
            return footer
        }

        /** Parses the (already decoded) index block: prefix-compressed first keys and sizes of the data blocks, then the largest key. */
        private fun readIndex(
            block: ByteArray,
            path: Path,
        ): TableIndex {
            val r = ByteReader(block)
            val n = r.declaredCount(3) // an index entry is at least three varints
            val keys = ArrayList<ByteArray>(n)
            val offs = LongArray(n)
            val szs = IntArray(n)
            var prev = EMPTY_BYTES
            var off = 0L
            for (i in 0 until n) {
                val shared = r.varint().toInt()
                val unshared = r.varint().toInt()
                if (shared < 0 || shared > prev.size) throw TreasureMapCorruptionException("$path: bad index")
                if (unshared < 0 || unshared > r.limit - r.pos) throw TreasureMapCorruptionException("$path: bad index")
                val k = ByteArray(shared + unshared)
                prev.copyInto(k, 0, 0, shared)
                r.copyTo(k, shared, unshared)
                val sz = r.varint().toInt()
                keys.add(k)
                offs[i] = off
                szs[i] = sz
                off += sz
                prev = k
            }
            val maxKeyLen = r.declaredCount()
            val maxKey = ByteArray(maxKeyLen)
            r.copyTo(maxKey, 0, maxKeyLen)
            return TableIndex(keys.toTypedArray(), offs, szs, maxKey)
        }

        /** Checks the block's trailing checksum; returns the length of what it covers (payload plus type byte). */
        private fun verifiedLength(
            raw: ByteArray,
            path: Path,
        ): Int {
            val len = raw.size - 4
            if (len < 1) throw TreasureMapCorruptionException("$path: short block")
            if (Crc32c.compute(raw, 0, len) != ByteReader(raw, len).int()) {
                throw TreasureMapCorruptionException("$path: checksum mismatch")
            }
            return len
        }

        /** Verifies the checksum and undoes compression. */
        private fun decodeBlock(
            raw: ByteArray,
            path: Path,
        ): ByteArray {
            val len = verifiedLength(raw, path)
            return when (raw[len - 1].toInt()) {
                0 -> {
                    raw.copyOf(len - 1)
                }

                1 -> {
                    val r = ByteReader(raw, 0, len - 1)
                    val rawLen = r.varint().toInt()
                    Lz4.decompress(raw, r.pos, len - 1 - r.pos, rawLen)
                }

                else -> {
                    throw TreasureMapCorruptionException("$path: unknown block type")
                }
            }
        }
    }

    // Block reads rotate over a few handles to the same file. On the JVM, Okio synchronizes every call on a handle, so one
    // handle lets only one reader at a time into the file; with several, cache misses of different readers overlap.
    // Opened on the first block read (load() uses the primary handle only). If they cannot be opened, the primary handle serves all.
    private val readHandles = atomic<Array<FileHandle>?>(null)
    private val nextHandle = atomic(0)
    private val openLock = SynchronizedObject()

    private fun readHandle(): FileHandle {
        val hs = readHandles.value ?: openReadHandles()
        return if (hs.size == 1) hs[0] else hs[(nextHandle.getAndIncrement() and Int.MAX_VALUE) % hs.size]
    }

    private fun openReadHandles(): Array<FileHandle> =
        synchronized(openLock) {
            readHandles.value?.let { return@synchronized it }
            val opened = ArrayList<FileHandle>(readHandleCount)
            opened.add(handle)
            try {
                for (i in 1 until readHandleCount) opened.add(openSharedReadOnly(fs, path))
            } catch (t: Throwable) {
                for (h in opened) {
                    if (h !== handle) ignoringErrors { h.close() }
                }
                opened.clear()
                opened.add(handle)
            }
            val made = opened.toTypedArray()
            readHandles.value = made
            made
        }

    private fun readBlock(i: Int): ByteArray {
        cache?.get(id, i)?.let { return it }
        val data = decodeBlock(readHandle().readFully(offsets[i], sizes[i]), path)
        cache?.put(id, i, data)
        return data
    }

    /** Index of the last block whose first key <= [key], or -1. */
    private fun blockFor(key: ByteArray): Int {
        var lo = 0
        var hi = firstKeys.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (compareBytes(firstKeys[mid], key) <= 0) lo = mid + 1 else hi = mid
        }
        return lo - 1
    }

    /**
     * False if this table certainly does not hold [key] (outside its key range, or rejected by the bloom filter). Reads only
     * in-memory data that never changes, so it is safe WITHOUT pinning the table: a point read pins only the tables that pass.
     */
    fun mayContain(key: ByteArray): Boolean {
        // Two comparisons skip the bloom hash and probes for every key outside this table's range
        // (all but one table, when keys arrive in order).
        if (firstKeys.isNotEmpty() && (compareBytes(key, firstKeys[0]) < 0 || compareBytes(key, maxKey) > 0)) return false
        return bloom.mayContain(key)
    }

    /** Returns the entry (value == null means tombstone) or null if this table has no such key. */
    fun get(key: ByteArray): Entry? = if (mayContain(key)) lookup(key) else null

    /**
     * Reads the WHOLE table back — every block re-read FROM DISK (never from the block cache: a cached block
     * would vouch for bytes that may no longer be on disk), which re-verifies its checksum; every entry decoded,
     * the total cross-checked against the footer's count. Adds one human-readable line per problem; returns
     * the number of entries found (tombstones and shadowed versions included). Used by the database's deep
     * integrity check.
     */
    fun deepVerify(problems: MutableList<String>): Long {
        var count = 0L
        try {
            for (i in firstKeys.indices) {
                val c = BlockCursor(ByteReader(decodeBlock(readHandle().readFully(offsets[i], sizes[i]), path)))
                while (c.next()) {
                    c.keyCopy()
                    c.value()
                    count++
                }
            }
            if (count != entryCount) problems += "$path: the footer declares $entryCount entries, $count found"
        } catch (e: TreasureMapCorruptionException) {
            problems += "$path: ${e.message}"
        } catch (e: IOException) {
            problems += "$path: ${e.message}"
        }
        return count
    }

    /** [get] without the range and bloom checks: the caller already called [mayContain] and holds a pin. */
    fun lookup(key: ByteArray): Entry? {
        val b = blockFor(key)
        return if (b < 0) null else findInBlock(readBlock(b), key)
    }

    private fun findInBlock(
        block: ByteArray,
        key: ByteArray,
    ): Entry? {
        val c = BlockCursor(ByteReader(block))
        var found: Entry? = null
        var searching = true
        while (searching && c.next()) {
            val cmp = c.compareKeyTo(key)
            if (cmp == 0) found = Entry(c.keyCopy(), c.value())
            if (cmp >= 0) searching = false else c.skipValue()
        }
        return found
    }

    fun iterator(start: ByteArray?): EntryIterator = iterator(start, null, false)

    fun iterator(
        start: ByteArray?,
        endExclusive: ByteArray?,
        descending: Boolean,
    ): EntryIterator = if (descending) DescIter(endExclusive, start) else Iter(start)

    private inner class Iter(
        start: ByteArray?,
    ) : EntryIterator() {
        private var blockIdx = if (start == null) 0 else maxOf(0, blockFor(start))
        private var cursor: BlockCursor? = null
        private var k: ByteArray = EMPTY_BYTES
        private var v: ByteArray? = null
        private var ok = false

        init {
            if (start != null && firstKeys.isNotEmpty() && compareBytes(start, maxKey) > 0) {
                blockIdx = firstKeys.size // every key is below the start: nothing to read
            } else if (blockIdx < firstKeys.size) {
                cursor = BlockCursor(ByteReader(readBlock(blockIdx)))
                advance()
                if (start != null) while (ok && compareBytes(k, start) < 0) advance()
            }
        }

        private fun advance() {
            while (true) {
                val c = cursor
                if (c != null && c.next()) {
                    k = c.keyCopy()
                    v = c.value()
                    ok = true
                    return
                }
                blockIdx++
                if (blockIdx >= firstKeys.size) {
                    ok = false
                    cursor = null
                    return
                }
                cursor = BlockCursor(ByteReader(readBlock(blockIdx)))
            }
        }

        override val valid: Boolean get() = ok
        override val key: ByteArray get() = k
        override val value: ByteArray? get() = v

        override fun next() = advance()
    }

    /**
     * Walks an index entry list downwards. Prefix compression decodes strictly forward, so a block's entries
     * are materialized once (keys copied, values sliced) when the block is first touched, then visited in
     * reverse; blocks are visited from the last one down. [topExclusive] is the range's upper limit the
     * iterator starts under, [lowerLimit] the limit the caller stops at — the same `[start, endExclusive)`
     * bounds as a forward scan, walked in the other direction.
     */
    private inner class DescIter(
        topExclusive: ByteArray?,
        private val lowerLimit: ByteArray?,
    ) : EntryIterator() {
        private var blockIdx = 0
        private var window: DescWindow? = null
        private var k: ByteArray = EMPTY_BYTES
        private var v: ByteArray? = null
        private var ok = false

        init {
            if (firstKeys.isNotEmpty() && (topExclusive == null || compareBytes(topExclusive, firstKeys[0]) > 0)) {
                blockIdx = if (topExclusive == null) firstKeys.size - 1 else blockFor(topExclusive)
                window = load(blockIdx)
                placeUnder(topExclusive)
            }
        }

        /** Decodes one block's entries for the backwards walk. */
        private fun load(b: Int): DescWindow {
            val c = BlockCursor(ByteReader(readBlock(b)))
            val entries = ArrayList<Pair<ByteArray, ByteArray?>>()
            while (c.next()) entries.add(c.keyCopy() to c.value())
            return DescWindow(entries)
        }

        /** Positions the current window's walk at [topExclusive] (moving to earlier blocks while nothing is under it). */
        private fun placeUnder(topExclusive: ByteArray?) {
            var w = window
            while (w != null) {
                if (topExclusive != null) {
                    while (w.pos >= 0 && compareBytes(w.entries[w.pos].first, topExclusive) >= 0) w.pos--
                }
                if (w.pos < 0) {
                    if (blockIdx == 0) break // this block is the first: nothing anywhere is under the limit
                    blockIdx--
                    w = load(blockIdx)
                    window = w
                } else {
                    k = w.entries[w.pos].first
                    v = w.entries[w.pos].second
                    ok = true
                    return
                }
            }
            ok = false
            window = null
        }

        override val valid: Boolean get() = ok && (lowerLimit == null || compareBytes(k, lowerLimit) >= 0)

        override val key: ByteArray get() = k

        override val value: ByteArray? get() = v

        override fun next() {
            val w = window!!
            w.pos--
            if (w.pos < 0) {
                if (blockIdx == 0) {
                    ok = false
                    window = null
                } else {
                    blockIdx--
                    window = load(blockIdx)
                    placeUnder(null) // below the started limit already: every earlier key qualifies
                }
            } else {
                k = w.entries[w.pos].first
                v = w.entries[w.pos].second
            }
        }
    }

    fun close() {
        ignoringErrors { handle.close() }
        val extra = readHandles.value
        if (extra != null) {
            for (h in extra) {
                if (h !== handle) ignoringErrors { h.close() }
            }
        }
    }

    fun destroy() {
        close()
        try {
            fs.delete(path, mustExist = false)
        } catch (e: IOException) {
            // A cross-process follower (or an unusual file-system personality) can still hold the file. It is no
            // longer in the manifest, so the leftover is harmless and invisible to reads: the next writer open's
            // leftover scan removes it (USAGE.md, section 21: deferred deletes).
        }
    }
}
