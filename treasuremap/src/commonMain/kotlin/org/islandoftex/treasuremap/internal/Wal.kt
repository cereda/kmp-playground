// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap.internal

import okio.FileHandle
import okio.FileSystem
import okio.IOException
import okio.Path

/** Append-only write-ahead log. Not thread-safe; the db serializes access (appends under the writer lock, [sync] under the sync lock). */
internal class Wal(
    private val fs: FileSystem,
    val path: Path,
) {
    private val handle = openSharedReadWrite(fs, path)
    private var end = handle.size()

    /**
     * A SECOND handle on the same file, used only to fsync. Okio's JVM file handles synchronize every operation on the handle, so
     * an fsync through the handle that appends would hold up every writer for its whole duration, and no commit could ever join an
     * fsync that is already running: group commit would degrade to one fsync per commit. An fsync flushes the file's data, whichever
     * descriptor wrote it, so appends and the fsync can proceed at the same time. Opened on first use, so the default durability
     * (which never fsyncs commits) pays nothing.
     *
     * Some file systems allow only one writer per file (Okio's FakeFileSystem is one). If opening the second handle fails, the main
     * handle does the fsync: still correct, it just cannot overlap with appends.
     */
    private var syncHandle: FileHandle? = null
    private var syncThroughMainHandle = false

    fun append(
        payload: ByteArray,
        sync: Boolean,
    ) {
        val rec = Records.frame(payload)
        handle.write(end, rec, 0, rec.size)
        end += rec.size
        if (sync) sync()
    }

    /** Appends an already framed record (`[crc32c:4][length:4][payload]`, see [Records.frame]); no fsync. */
    fun appendFramed(rec: ByteArray) {
        handle.write(end, rec, 0, rec.size)
        end += rec.size
    }

    fun sync() {
        if (!syncThroughMainHandle) {
            var h = syncHandle
            if (h == null) {
                try {
                    h = openSharedReadWrite(fs, path)
                    syncHandle = h
                } catch (e: Exception) {
                    syncThroughMainHandle = true // this file system allows one writer per file
                }
            }
            if (h != null) {
                h.flush()
                return
            }
        }
        handle.flush()
    }

    fun close() {
        try {
            syncHandle?.close()
        } finally {
            handle.close()
        }
    }

    companion object {
        fun replay(
            fs: FileSystem,
            path: Path,
            apply: (ByteArray) -> Unit,
        ) {
            Records.parse(
                readSharedBytes(fs, path)
                    ?: throw IOException("the write-ahead log disappeared before it could be replayed: $path"),
                apply,
            )
        }
    }
}
