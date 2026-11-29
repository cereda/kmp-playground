// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap.internal

import okio.Buffer
import okio.FileSystem
import okio.Path

internal class FileMeta(
    val id: Long,
    val rank: Long,
)

/** One atomic change to the live file set. [logNumber] < 0 means "unchanged". */
internal class VersionEdit(
    val added: List<FileMeta>,
    val removed: List<Long>,
    val nextId: Long,
    val nextRank: Long,
    val logNumber: Long,
) {
    fun encode(): ByteArray {
        val b = Buffer()
        b.writeVarint(added.size.toLong())
        for (f in added) {
            b.writeVarint(f.id)
            b.writeVarint(f.rank)
        }
        b.writeVarint(removed.size.toLong())
        for (r in removed) b.writeVarint(r)
        b.writeVarint(nextId)
        b.writeVarint(nextRank)
        b.writeVarint(logNumber + 1)
        return b.readByteArray()
    }

    companion object {
        fun decode(bytes: ByteArray): VersionEdit {
            val r = ByteReader(bytes)
            // Checks the counts against the bytes that are actually there: one entry needs two varints (a
            // FileMeta) or one (a removed id), so each cannot be smaller than those minimums.
            val added = List(r.declaredCount(2)) { FileMeta(r.varint(), r.varint()) }
            val removed = List(r.declaredCount()) { r.varint() }
            return VersionEdit(added, removed, r.varint(), r.varint(), r.varint() - 1)
        }
    }
}

internal class ManifestState {
    val files = LinkedHashMap<Long, FileMeta>()
    var nextId = 1L
    var nextRank = 1L
    var logNumber = 0L

    fun apply(e: VersionEdit) {
        for (f in e.added) files[f.id] = f
        for (r in e.removed) files.remove(r)
        nextId = maxOf(nextId, e.nextId)
        nextRank = maxOf(nextRank, e.nextRank)
        if (e.logNumber >= 0) logNumber = e.logNumber
    }

    fun toEdit() = VersionEdit(files.values.toList(), emptyList(), nextId, nextRank, logNumber)
}

internal class Manifest(
    fs: FileSystem,
    path: Path,
) {
    private val handle = openSharedReadWrite(fs, path)
    private var end = handle.size()

    /** Durable on return. */
    fun append(edit: VersionEdit) {
        val rec = Records.frame(edit.encode())
        handle.write(end, rec, 0, rec.size)
        end += rec.size
        handle.flush()
    }

    fun close() = handle.close()

    /** Re-reads the manifest through the OPEN handle (a file system may forbid a second reader)
     * and returns the live file set it records. */
    internal fun snapshot(): ManifestState {
        val state = ManifestState()
        Records.parse(handle.readFully(0, end.toInt())) { state.apply(VersionEdit.decode(it)) }
        return state
    }

    companion object {
        const val NAME = "MANIFEST"

        fun load(
            fs: FileSystem,
            path: Path,
        ): ManifestState? {
            // readSharedBytes tolerates a concurrent writer's handle (the cross-process read seam); a vanished
            // manifest is a missing database, the same answer the existence check used to give
            val bytes = readSharedBytes(fs, path) ?: return null
            val state = ManifestState()
            Records.parse(bytes) { state.apply(VersionEdit.decode(it)) }
            return state
        }

        /** Atomically replaces the manifest with a single-record snapshot of [state]. */
        fun writeSnapshot(
            fs: FileSystem,
            dir: Path,
            state: ManifestState,
        ) {
            val tmp = dir / "$NAME.tmp"
            fs.delete(tmp, mustExist = false)
            fs.write(tmp) { write(Records.frame(state.toEdit().encode())) }
            syncFile(fs, tmp)
            fs.atomicMove(tmp, dir / NAME)
        }
    }
}
