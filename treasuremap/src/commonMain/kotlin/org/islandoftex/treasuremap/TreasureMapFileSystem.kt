// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap

import kotlinx.atomicfu.atomic
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import okio.Buffer
import okio.FileHandle
import okio.FileMetadata
import okio.FileSystem
import okio.IOException
import okio.Path
import okio.Path.Companion.toPath
import okio.Sink
import okio.Source
import org.islandoftex.treasuremap.internal.ByteReader
import org.islandoftex.treasuremap.internal.Crc32c
import org.islandoftex.treasuremap.internal.ignoringErrors
import org.islandoftex.treasuremap.internal.openSharedReadOnly
import org.islandoftex.treasuremap.internal.openSharedReadWrite
import org.islandoftex.treasuremap.internal.readFully
import org.islandoftex.treasuremap.internal.writeVarint

/**
 * A tiny virtual file system that lives inside ONE host file ("portable mode", like SQLite).
 * [TreasureMapDb] runs unchanged on top of it: `Storage.file(host, path)` does the opening and closing for you,
 * or use `Storage.directory(TreasureMapFileSystem.open(host, file), "/")` to manage the container yourself.
 *
 * Layout:
 *   [slot A: 4096][slot B: 4096][data region ...]
 *   A slot is a 64-byte superblock {magic, version, generation, dirOffset, dirLen, dirCrc, end, crc}.
 *   Logical files are lists of extents in the data region. The directory (names -> sizes + extents)
 *   is serialized into a fresh extent on every commit and made live by writing the slot of the
 *   next generation (alternating A/B), so the directory switch is atomic: a torn commit leaves the
 *   previous generation intact (copy-on-write; extents freed by a commit are only reused after it).
 *
 * Semantics:
 *  - Handles from [openReadWrite] (WAL, manifest) publish their new size after every write, so data
 *    survives a process crash; [FileHandle.flush] additionally fsyncs the host file (power-loss safe).
 *  - Streams from [sink] publish on flush/close; SSTables are always flushed before being referenced.
 *  - Free space is reused, but the host file never shrinks.
 *  - Thread-safe within one process. One process per file.
 */
public class TreasureMapFileSystem private constructor(
    private val host: FileSystem,
    private val hostFile: FileHandle,
    /** Where [hostFile] lives, so extra read-only handles can be opened for parallel reads. Null: all I/O goes through [hostFile]. */
    private val hostPath: Path? = null,
) : FileSystem() {
    private class Range(
        val start: Long,
        val len: Long,
    )

    private class Extent(
        val logical: Long,
        val phys: Long,
        var len: Long,
    )

    private class Node {
        var size = 0L
        val extents = ArrayList<Extent>()
        val capacity: Long get() = extents.lastOrNull()?.let { it.logical + it.len } ?: 0L
    }

    // Guards all fields below. NOT called `lock`: okio's FileHandle has a member of that name, which would capture it inside Handle
    private val stateLock = SynchronizedObject()

    // Serializes commits (taken before [stateLock])
    private val commitLock = SynchronizedObject()

    // Serializes access to the host handle (never taken before [stateLock])
    private val ioLock = SynchronizedObject()

    private val files = HashMap<String, Node>()
    private val dirs = HashSet<String>()
    private var end = DATA_START
    private var generation = 0L
    private var liveDir: Range? = null
    private var free = ArrayList<Range>()
    private val pendingFree = ArrayList<Range>()
    private var shutDown = false // NOT called `closed`: okio's FileHandle has a member of that name

    /** Opening a container. */
    public companion object {
        private const val SLOT_SIZE = 4096L
        private const val DATA_START = 2 * SLOT_SIZE
        private const val SB_SIZE = 64
        private const val MAGIC = 0x545253524D504653L
        private const val VERSION = 1
        private const val MIN_GROW = 64L * 1024
        private const val MAX_GROW = 16L * 1024 * 1024
        private const val READERS = 8 // extra read-only host handles for parallel reads

        /** Opens (or creates) the container file [file] on [host]. */
        public fun open(
            host: FileSystem,
            file: Path,
        ): TreasureMapFileSystem {
            // through the shared seam, NOT host.openReadWrite: on mingw the container must open with the full
            // sharing rules like every other file (and okio's own Windows resize has the SetFilePointer(0) bug —
            // a brand-new container's resize(0) at load died with "The operation completed successfully").
            val h = openSharedReadWrite(host, file)
            try {
                val c = TreasureMapFileSystem(host, h, file)
                c.load()
                return c
            } catch (t: Throwable) {
                ignoringErrors { h.close() }
                throw t
            }
        }
    }

    // ---- paths ------------------------------------------------------------------------------
    private fun norm(p: Path): String = (if (p.isAbsolute) p else "/".toPath().resolve(p)).normalized().toString()

    private fun parentOf(path: String): String? = path.toPath().parent?.toString()

    /** Host file access is serialized: positional I/O on one shared handle is not safe on every backend. */
    private inline fun <T> hostIO(block: () -> T): T = synchronized(ioLock) { block() }

    // ---- parallel reads -----------------------------------------------------------------------
    // Reads used to share ONE host handle behind [ioLock]: every block-cache miss of every reader queued behind one
    // lock (and, on the JVM, behind an fsync in progress, because Okio's handle methods are synchronized on the
    // handle). Reads now go round-robin over a few extra read-only host handles, each with its own lock and its own
    // file position, so they are safe on any backend. Writes and fsync still use [hostFile] alone. If the extra
    // handles cannot be opened, reads fall back to [hostFile].
    private class HostReader(
        val handle: FileHandle,
    ) {
        val lock = SynchronizedObject()
    }

    private val readers = atomic<Array<HostReader>?>(null)
    private val nextReader = atomic(0)

    /**
     * Bumped (under [stateLock]) whenever mapped bytes can change meaning: a file is released, truncated or shrunk.
     * Invalidates every [ReadMap].
     */
    private val epoch = atomic(0L)

    // Handle goes through these: atomicfu fields are safest touched only from their own class
    private fun currentEpoch(): Long = epoch.value

    private fun bumpEpoch() {
        epoch.incrementAndGet()
    }

    private fun hostReaders(): Array<HostReader>? {
        val found = readers.value ?: openHostReaders()
        return if (found.isEmpty()) null else found
    }

    /** Opens the extra read handles once. An empty result means "use the shared handle", and is remembered. */
    private fun openHostReaders(): Array<HostReader> {
        val path = hostPath
        if (path == null) {
            readers.value = emptyArray<HostReader>()
            return emptyArray<HostReader>()
        }
        return synchronized(ioLock) { readers.value ?: openReadersLocked(path) }
    }

    private fun openReadersLocked(path: Path): Array<HostReader> {
        val opened = ArrayList<HostReader>(READERS)
        val made =
            try {
                // through the seam: on mingw the extra readers only open at all if they share like the owner does
                for (i in 0 until READERS) opened.add(HostReader(openSharedReadOnly(host, path)))
                opened.toTypedArray()
            } catch (ignored: Throwable) {
                for (r in opened) ignoringErrors { r.handle.close() }
                emptyArray<HostReader>() // do not retry: use the shared handle
            }
        readers.value = made
        return made
    }

    private fun hostRead(
        pos: Long,
        array: ByteArray,
        off: Int,
        n: Int,
    ): Int {
        val rs = hostReaders() ?: return hostIO { hostFile.read(pos, array, off, n) }
        val r = rs[(nextReader.getAndIncrement() and Int.MAX_VALUE) % rs.size]
        return synchronized(r.lock) { r.handle.read(pos, array, off, n) }
    }

    /**
     * An immutable copy of a file's extent map. A read-only handle reads through it without taking [stateLock]: bytes
     * below [size] keep their physical location until [epoch] changes (files only grow, and an extent never moves).
     */
    private class ReadMap(
        val epoch: Long,
        val size: Long,
        val logical: LongArray,
        val phys: LongArray,
        val len: LongArray,
    ) {
        /** Physical (offset, length) segments covering [off, off+n), or null if the map does not cover them. */
        fun segments(
            off: Long,
            n: Int,
        ): List<Pair<Long, Int>>? {
            val out = ArrayList<Pair<Long, Int>>(2)
            var pos = off
            var left = n
            for (i in logical.indices) {
                if (left == 0) break
                if (pos < logical[i] + len[i]) {
                    val inExt = pos - logical[i]
                    val take = minOf(left.toLong(), len[i] - inExt).toInt()
                    out.add(Pair(phys[i] + inExt, take))
                    pos += take
                    left -= take
                }
            }
            return if (left == 0) out else null
        }

        /** True if this map was taken at [currentEpoch] and covers `[off, off+n)`. */
        fun covers(
            currentEpoch: Long,
            off: Long,
            n: Int,
        ): Boolean = epoch == currentEpoch && off >= 0 && off + n <= size
    }

    // ---- allocation -------------------------------------------------------------------------
    private fun alloc(len: Long): Long { // under lock
        for (i in free.indices) {
            val r = free[i]
            if (r.len >= len) {
                if (r.len == len) free.removeAt(i) else free[i] = Range(r.start + len, r.len - len)
                return r.start
            }
        }
        val p = end
        end += len
        return p
    }

    private fun ensureCapacity(
        node: Node,
        needed: Long,
    ) { // under lock
        val cap = node.capacity
        if (needed <= cap) return
        val grow = maxOf(needed - cap, minOf(maxOf(cap, MIN_GROW), MAX_GROW))
        val last = node.extents.lastOrNull()
        if (last != null && last.phys + last.len == end) {
            last.len += grow
            end += grow
        } else {
            node.extents.add(Extent(cap, alloc(grow), grow))
        }
    }

    /** Returns physical (offset, length) segments covering logical [off, off+n). Under lock. */
    private fun map(
        node: Node,
        off: Long,
        n: Int,
    ): List<Pair<Long, Int>> {
        val out = ArrayList<Pair<Long, Int>>(2)
        var pos = off
        var left = n
        for (e in node.extents) {
            if (left == 0) break
            if (pos < e.logical + e.len) {
                val inExt = pos - e.logical
                val take = minOf(left.toLong(), e.len - inExt).toInt()
                out.add(Pair(e.phys + inExt, take))
                pos += take
                left -= take
            }
        }
        check(left == 0) { "extent map does not cover range" }
        return out
    }

    private fun releaseAll(node: Node) { // under lock
        for (e in node.extents) pendingFree.add(Range(e.phys, e.len))
        node.extents.clear()
        node.size = 0
        epoch.incrementAndGet()
    }

    /** Gives back capacity beyond the logical size (freed space is reused after the next commit). */
    private fun trim(node: Node) { // under lock
        val size = node.size
        while (true) {
            val last = node.extents.lastOrNull() ?: return
            if (last.logical >= size) {
                pendingFree.add(Range(last.phys, last.len))
                node.extents.removeAt(node.extents.size - 1)
                continue
            }
            val tail = last.logical + last.len - size
            if (tail > 0) {
                pendingFree.add(Range(last.phys + last.len - tail, tail))
                last.len -= tail
            }
            return
        }
    }

    // ---- commit -----------------------------------------------------------------------------
    private class Snap(
        val payload: ByteArray,
        val dirOffset: Long,
        val end: Long,
        val gen: Long,
        val toFree: List<Range>,
    )

    private fun encodeDirectory(): ByteArray { // under lock
        val b = Buffer()
        b.writeVarint(dirs.size.toLong())
        for (d in dirs) {
            val s = d.encodeToByteArray()
            b.writeVarint(s.size.toLong())
            b.write(s)
        }
        b.writeVarint(files.size.toLong())
        for ((name, node) in files) {
            val s = name.encodeToByteArray()
            b.writeVarint(s.size.toLong())
            b.write(s)
            b.writeVarint(node.size)
            b.writeVarint(node.extents.size.toLong())
            for (e in node.extents) {
                b.writeVarint(e.phys)
                b.writeVarint(e.len)
            }
        }
        return b.readByteArray()
    }

    private fun commit(sync: Boolean) {
        synchronized(commitLock) {
            if (sync) hostIO { hostFile.flush() } // file data must be durable before the directory that references it
            val s =
                synchronized(stateLock) {
                    val payload = encodeDirectory()
                    val off = alloc(payload.size.toLong())
                    val frees = ArrayList(pendingFree)
                    pendingFree.clear()
                    Snap(payload, off, end, generation + 1, frees)
                }
            hostIO { hostFile.write(s.dirOffset, s.payload, 0, s.payload.size) }
            val sb =
                Buffer()
                    .writeLong(MAGIC)
                    .writeInt(VERSION)
                    .writeLong(s.gen)
                    .writeLong(s.dirOffset)
                    .writeInt(s.payload.size)
                    .writeInt(Crc32c.compute(s.payload))
                    .writeLong(s.end)
            val body = sb.readByteArray()
            val slot = ByteArray(SB_SIZE)
            body.copyInto(slot)
            val crc = Crc32c.compute(slot, 0, SB_SIZE - 4)
            slot[SB_SIZE - 4] = (crc ushr 24).toByte()
            slot[SB_SIZE - 3] = (crc ushr 16).toByte()
            slot[SB_SIZE - 2] = (crc ushr 8).toByte()
            slot[SB_SIZE - 1] = crc.toByte()
            hostIO { hostFile.write((s.gen % 2) * SLOT_SIZE, slot, 0, SB_SIZE) }
            if (sync) hostIO { hostFile.flush() }
            synchronized(stateLock) {
                val old = liveDir
                liveDir = Range(s.dirOffset, s.payload.size.toLong())
                generation = s.gen
                addFree(if (old != null) s.toFree + old else s.toFree)
            }
        }
    }

    /**
     * Returns [ranges] to the free list. Freeing space that is still in use would corrupt data, so that
     * is checked (and reported precisely); freeing the same bytes twice is harmless and is merged away.
     */
    private fun addFree(ranges: List<Range>) { // under lock
        for (r in ranges) {
            if (r.len <= 0) continue
            val end = r.start + r.len
            for ((name, node) in files) {
                for (e in node.extents) {
                    check(end <= e.phys || e.phys + e.len <= r.start) {
                        "free-space corruption: freeing [${r.start}, $end) which overlaps live extent " +
                            "[${e.phys}, ${e.phys + e.len}) of $name"
                    }
                }
            }
            val d = liveDir
            check(d == null || end <= d.start || d.start + d.len <= r.start) {
                "free-space corruption: freeing [${r.start}, $end) which overlaps the live directory [${d!!.start}, ${d.start + d.len})"
            }
            free.add(r)
        }
        free.sortBy { it.start }
        val merged = ArrayList<Range>(free.size)
        for (r in free) {
            val l = merged.lastOrNull()
            if (l != null && r.start <= l.start + l.len) {
                merged[merged.size - 1] = Range(l.start, maxOf(l.start + l.len, r.start + r.len) - l.start)
            } else {
                merged.add(r)
            }
        }
        free = merged
    }

    // ---- open / load ------------------------------------------------------------------------
    private class Super(
        val gen: Long,
        val dirOffset: Long,
        val dirLen: Int,
        val dirCrc: Int,
        val end: Long,
    )

    private fun readSlot(i: Int): Super? {
        if (hostFile.size() < i * SLOT_SIZE + SB_SIZE) return null
        return try {
            parseSlot(hostFile.readFully(i * SLOT_SIZE, SB_SIZE))
        } catch (e: TreasureMapCorruptionException) {
            null
        }
    }

    /** The superblock in [raw], or null if its checksum, magic or version is wrong. */
    private fun parseSlot(raw: ByteArray): Super? {
        if (Crc32c.compute(raw, 0, SB_SIZE - 4) != ByteReader(raw, SB_SIZE - 4).int()) return null
        val r = ByteReader(raw)
        return if (r.long() != MAGIC || r.int() != VERSION) null else Super(r.long(), r.long(), r.int(), r.int(), r.long())
    }

    private fun looksUninitialized(): Boolean {
        val size = hostFile.size()
        if (size == 0L) return true
        val head = hostFile.readFully(0, minOf(size, 2 * SLOT_SIZE).toInt())
        return head.all { it == 0.toByte() }
    }

    private fun load() {
        if (looksUninitialized()) { // brand new, or a crash interrupted the very first commit
            hostFile.resize(0)
            dirs.add("/")
            end = DATA_START
            commit(sync = true)
            return
        }
        val candidates = listOfNotNull(readSlot(0), readSlot(1)).sortedByDescending { it.gen }
        var problem: String? = null
        for (sb in candidates) {
            val payload = readDirectory(sb)
            if (payload != null) {
                val failure = adopt(sb, payload)
                if (failure == null) return
                problem = failure
            }
        }
        throw TreasureMapCorruptionException(
            if (problem != null) {
                "the container's directory is inconsistent ($problem)"
            } else {
                "no valid superblock: not a TreasureMap file or file is damaged"
            },
        )
    }

    /** The directory [sb] points at, or null if it cannot be read or fails its checksum. */
    private fun readDirectory(sb: Super): ByteArray? {
        val payload =
            try {
                hostFile.readFully(sb.dirOffset, sb.dirLen)
            } catch (e: TreasureMapCorruptionException) {
                null
            }
        return if (payload != null && Crc32c.compute(payload) == sb.dirCrc) payload else null
    }

    /** Makes [sb] and its directory [payload] the current state. Returns null on success, else why the directory is inconsistent. */
    private fun adopt(
        sb: Super,
        payload: ByteArray,
    ): String? {
        files.clear()
        dirs.clear()
        parseDirectory(payload)
        end = sb.end
        generation = sb.gen
        liveDir = Range(sb.dirOffset, sb.dirLen.toLong())
        rebuildFree()
        return try {
            checkInvariants()
            null
        } catch (e: IllegalStateException) {
            "generation ${sb.gen}: ${e.message}"
        }
    }

    private fun parseDirectory(payload: ByteArray) {
        val r = ByteReader(payload)
        // The counts are checked against the bytes that are actually there: a crafted (or corrupt)
        // directory must fail loudly, never parse into a silently empty state.
        repeat(r.declaredCount(2)) { dirs.add(r.bytes(r.declaredCount()).decodeToString()) }
        repeat(r.declaredCount(3)) {
            val name = r.bytes(r.declaredCount()).decodeToString()
            val node = Node()
            node.size = r.varint()
            var logical = 0L
            val extents = r.declaredCount(2) // an extent is at least two varints
            repeat(extents) {
                val phys = r.varint()
                val len = r.varint()
                node.extents.add(Extent(logical, phys, len))
                logical += len
            }
            files[name] = node
        }
        dirs.add("/")
    }

    /** Free space = everything in the data region not referenced by the live directory or any extent. */
    private fun rebuildFree() {
        val used = ArrayList<Range>()
        liveDir?.let { used.add(it) }
        for (n in files.values) for (e in n.extents) used.add(Range(e.phys, e.len))
        used.sortBy { it.start }
        free = ArrayList()
        var cursor = DATA_START
        for (u in used) {
            if (u.start > cursor) free.add(Range(cursor, u.start - cursor))
            cursor = maxOf(cursor, u.start + u.len)
        }
        if (end > cursor) free.add(Range(cursor, end - cursor))
    }

    private class Owner(
        val name: String,
        val start: Long,
        val end: Long,
    )

    /**
     * Verifies the allocator's invariants: extents of all files, the live directory record and the free
     * list never overlap, everything lies inside the data region, and sizes fit their extents.
     * Intended for tests; call it while no writes are in flight.
     */
    internal fun checkInvariants() {
        synchronized(stateLock) {
            val all = ArrayList<Owner>()
            for ((name, node) in files) {
                var logical = 0L
                for (e in node.extents) {
                    check(e.logical == logical) { "$name: extents are not contiguous in logical space" }
                    logical += e.len
                    all.add(Owner(name, e.phys, e.phys + e.len))
                }
                check(node.size <= logical) { "$name: size ${node.size} exceeds its capacity $logical" }
            }
            liveDir?.let { all.add(Owner("<directory>", it.start, it.start + it.len)) }
            for (f in free) all.add(Owner("<free>", f.start, f.start + f.len))
            all.sortBy { it.start }
            for (o in all) {
                check(o.start >= DATA_START && o.end <= end) {
                    "${o.name} [${o.start}, ${o.end}) lies outside the data region [$DATA_START, $end)"
                }
            }
            for (i in 1 until all.size) {
                val a = all[i - 1]
                val b = all[i]
                check(a.end <= b.start) { "overlap: ${a.name} [${a.start}, ${a.end}) and ${b.name} [${b.start}, ${b.end})" }
            }
        }
    }

    /** Commits (fsync) and closes the container. The instance must not be used afterwards. */
    public fun shutdown() {
        val already =
            synchronized(stateLock) {
                val c = shutDown
                shutDown = true
                c
            }
        if (already) return
        try {
            commit(sync = true)
        } finally {
            closeReaders()
            hostFile.close()
        }
    }

    private fun closeReaders() {
        val rs = readers.value ?: return
        for (r in rs) ignoringErrors { r.handle.close() }
    }

    // ---- handles ----------------------------------------------------------------------------
    private inner class Handle(
        private val node: Node,
        readWrite: Boolean,
        private val publishEachWrite: Boolean,
    ) : FileHandle(readWrite) {
        private val view = atomic<ReadMap?>(null) // read-only handles only

        override fun protectedSize(): Long = synchronized(stateLock) { node.size }

        override fun protectedRead(
            fileOffset: Long,
            array: ByteArray,
            arrayOffset: Int,
            byteCount: Int,
        ): Int {
            var found: List<Pair<Long, Int>>? = null
            if (!readWrite) { // lock-free fast path through the cached extent map
                val m = view.value
                if (m != null && m.covers(currentEpoch(), fileOffset, byteCount)) {
                    found = m.segments(fileOffset, byteCount)
                }
            }
            val segs =
                found ?: synchronized(stateLock) {
                    if (fileOffset >= node.size) return -1
                    val n = minOf(byteCount.toLong(), node.size - fileOffset).toInt()
                    if (!readWrite) {
                        val ex = node.extents
                        view.value =
                            ReadMap(
                                currentEpoch(),
                                node.size,
                                LongArray(ex.size) { ex[it].logical },
                                LongArray(ex.size) { ex[it].phys },
                                LongArray(ex.size) { ex[it].len },
                            )
                    }
                    map(node, fileOffset, n)
                }
            var done = 0
            for ((phys, len) in segs) {
                var got = 0
                while (got < len) {
                    val r = hostRead(phys + got, array, arrayOffset + done + got, len - got)
                    if (r <= 0) throw IOException("container truncated")
                    got += r
                }
                done += len
            }
            return done
        }

        override fun protectedWrite(
            fileOffset: Long,
            array: ByteArray,
            arrayOffset: Int,
            byteCount: Int,
        ) {
            if (byteCount == 0) return
            val segs =
                synchronized(stateLock) {
                    check(!shutDown) { "container closed" }
                    ensureCapacity(node, fileOffset + byteCount)
                    map(node, fileOffset, byteCount)
                }
            var done = 0
            for ((phys, len) in segs) {
                hostIO { hostFile.write(phys, array, arrayOffset + done, len) }
                done += len
            }
            // Publish the new size only now. A directory commit by another thread (or a crash) must never see
            // bytes that are not on the host yet, otherwise the file would end in zeros.
            synchronized(stateLock) { if (fileOffset + byteCount > node.size) node.size = fileOffset + byteCount }
            if (publishEachWrite) commit(sync = false)
        }

        override fun protectedFlush() {
            commit(sync = true)
        }

        override fun protectedResize(size: Long) {
            synchronized(stateLock) {
                if (size < node.size) bumpEpoch()
                if (size > node.size) {
                    ensureCapacity(node, size)
                    val zeros = ByteArray((size - node.size).toInt())
                    val segs = map(node, node.size, zeros.size)
                    var done = 0
                    for ((phys, len) in segs) {
                        hostIO { hostFile.write(phys, zeros, done, len) }
                        done += len
                    }
                }
                node.size = size
            }
        }

        override fun protectedClose() {
            if (!readWrite) return
            synchronized(stateLock) { if (!shutDown) trim(node) }
            if (!synchronized(stateLock) { shutDown }) commit(sync = false)
        }
    }

    // ---- FileSystem -------------------------------------------------------------------------

    /** Returns the path canonicalized into the container's namespace (absolute, no '..', no symlink semantics). */
    override fun canonicalize(path: Path): Path = norm(path).toPath()

    /** Metadata for [path] (a regular file, a directory, or `null` if neither), or `null` if [path] does not exist. */
    override fun metadataOrNull(path: Path): FileMetadata? =
        synchronized(stateLock) {
            val p = norm(path)
            files[p]?.let { return@synchronized FileMetadata(isRegularFile = true, size = it.size) }
            if (p in dirs) FileMetadata(isDirectory = true) else null
        }

    /** The directory's direct children (files and subdirectories), or `null` if [dir] is not a directory. */
    override fun listOrNull(dir: Path): List<Path>? =
        synchronized(stateLock) {
            val d = norm(dir)
            if (d !in dirs) return@synchronized null
            val out = ArrayList<Path>()
            for (f in files.keys) if (parentOf(f) == d) out.add(f.toPath())
            for (x in dirs) if (x != d && parentOf(x) == d) out.add(x.toPath())
            out
        }

    /** [listOrNull] failing with an [IOException] if [dir] is not a directory; the container has no explicit order. */
    override fun list(dir: Path): List<Path> = listOrNull(dir) ?: throw IOException("no such directory: $dir")

    /** A read-only handle into the container's file, failing if the file does not exist. Handles live until closed. */
    override fun openReadOnly(file: Path): FileHandle {
        val node =
            synchronized(stateLock) {
                check(!shutDown) { "container closed" }
                files[norm(file)]
            } ?: throw IOException("no such file: $file")
        return Handle(node, readWrite = false, publishEachWrite = false)
    }

    private fun openNode(
        file: Path,
        mustCreate: Boolean,
        mustExist: Boolean,
        truncate: Boolean,
    ): Node =
        synchronized(stateLock) {
            check(!shutDown) { "container closed" }
            val p = norm(file)
            if (p in dirs) throw IOException("is a directory: $file")
            val existing = files[p]
            if (existing != null && mustCreate) throw IOException("already exists: $file")
            if (existing == null && mustExist) throw IOException("no such file: $file")
            val parent = parentOf(p)
            if (parent != null && parent !in dirs) throw IOException("no such directory: $parent")
            val node = existing ?: Node().also { files[p] = it }
            if (truncate) releaseAll(node)
            node
        }

    /** A read-write handle; commits the file's content to the container's next journal commit on every write. */
    override fun openReadWrite(
        file: Path,
        mustCreate: Boolean,
        mustExist: Boolean,
    ): FileHandle = Handle(openNode(file, mustCreate, mustExist, truncate = false), readWrite = true, publishEachWrite = true)

    /** The file's whole detached content as a [Source]; the underlying handle closes when the source does. */
    override fun source(file: Path): Source {
        val h = openReadOnly(file)
        val s = h.source()
        h.close() // underlying handle stays open until the source is closed
        return s
    }

    /** A [Sink] that truncates on open and presents the whole result as the file's next committed state. */
    override fun sink(
        file: Path,
        mustCreate: Boolean,
    ): Sink {
        val h = Handle(openNode(file, mustCreate, mustExist = false, truncate = true), true, publishEachWrite = false)
        val s = h.sink()
        h.close()
        return s
    }

    /** A [Sink] positioned at the file's end; committed writes end up in the container's next journal commit. */
    override fun appendingSink(
        file: Path,
        mustExist: Boolean,
    ): Sink {
        val h = Handle(openNode(file, false, mustExist, truncate = false), true, publishEachWrite = true)
        val s = h.appendingSink()
        h.close()
        return s
    }

    /** Creates a directory entry; parents must exist and no intermediate directories are created. */
    override fun createDirectory(
        dir: Path,
        mustCreate: Boolean,
    ) {
        synchronized(stateLock) {
            check(!shutDown) { "container closed" }
            val d = norm(dir)
            if (d in files) throw IOException("a file exists at $dir")
            if (d in dirs) {
                if (mustCreate) throw IOException("already exists: $dir")
                return
            }
            val parent = parentOf(d)
            if (parent != null && parent !in dirs) throw IOException("no such directory: $parent")
            dirs.add(d)
        }
        commit(sync = false)
    }

    /** A rename that is atomic within the container's own journal (there is no directory-entry fsync to match). */
    override fun atomicMove(
        source: Path,
        target: Path,
    ) {
        synchronized(stateLock) {
            check(!shutDown) { "container closed" }
            val s = norm(source)
            val t = norm(target)
            val node = files[s] ?: throw IOException("no such file: $source")
            if (t in dirs) throw IOException("target is a directory: $target")
            files[t]?.let { if (it !== node) releaseAll(it) }
            files.remove(s)
            files[t] = node
        }
        commit(sync = false)
    }

    /** Deletes a file, or an empty directory; fails when [mustExist] is set and [path] does not exist. */
    override fun delete(
        path: Path,
        mustExist: Boolean,
    ) {
        synchronized(stateLock) {
            check(!shutDown) { "container closed" }
            val p = norm(path)
            val node = files.remove(p)
            if (node != null) {
                releaseAll(node)
                return@synchronized
            }
            if (p in dirs) {
                if (p == "/" || hasChildren(p)) {
                    throw IOException("directory not empty: $path")
                }
                dirs.remove(p)
            } else if (mustExist) {
                throw IOException("no such file: $path")
            }
        }
    }

    private fun hasChildren(dir: String): Boolean = files.keys.any { parentOf(it) == dir } || dirs.any { it != dir && parentOf(it) == dir }

    /** Always fails with an [IOException]: the portable container has no symlink entries. */
    override fun createSymlink(
        source: Path,
        target: Path,
    ): Unit = throw IOException("symlinks are not supported")
}
