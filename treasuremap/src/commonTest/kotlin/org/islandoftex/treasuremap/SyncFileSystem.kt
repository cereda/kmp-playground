// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap

import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import okio.Buffer
import okio.FileHandle
import okio.FileMetadata
import okio.FileSystem
import okio.ForwardingFileSystem
import okio.Path
import okio.Sink
import okio.Source

/**
 * Serializes every operation on [delegate]. Okio's FakeFileSystem keeps its open-file bookkeeping in
 * plain lists, so it is not safe when TreasureMap's flush, compaction and writer threads hit it at once
 * (real file systems are). Only the test infrastructure needs this; TreasureMap itself does not.
 */
class SyncFileSystem(
    delegate: FileSystem,
) : ForwardingFileSystem(delegate) {
    private val lock = SynchronizedObject()

    override fun canonicalize(path: Path): Path = synchronized(lock) { super.canonicalize(path) }

    override fun metadataOrNull(path: Path): FileMetadata? = synchronized(lock) { super.metadataOrNull(path) }

    override fun list(dir: Path): List<Path> = synchronized(lock) { super.list(dir) }

    override fun listOrNull(dir: Path): List<Path>? = synchronized(lock) { super.listOrNull(dir) }

    override fun openReadOnly(file: Path): FileHandle = synchronized(lock) { LockedHandle(super.openReadOnly(file), lock, false) }

    override fun openReadWrite(
        file: Path,
        mustCreate: Boolean,
        mustExist: Boolean,
    ): FileHandle = synchronized(lock) { LockedHandle(super.openReadWrite(file, mustCreate, mustExist), lock, true) }

    override fun source(file: Path): Source = synchronized(lock) { LockedSource(super.source(file), lock) }

    override fun sink(
        file: Path,
        mustCreate: Boolean,
    ): Sink = synchronized(lock) { LockedSink(super.sink(file, mustCreate), lock) }

    override fun appendingSink(
        file: Path,
        mustExist: Boolean,
    ): Sink = synchronized(lock) { LockedSink(super.appendingSink(file, mustExist), lock) }

    override fun createDirectory(
        dir: Path,
        mustCreate: Boolean,
    ) {
        synchronized(lock) { super.createDirectory(dir, mustCreate) }
    }

    override fun atomicMove(
        source: Path,
        target: Path,
    ) {
        synchronized(lock) { super.atomicMove(source, target) }
    }

    override fun delete(
        path: Path,
        mustExist: Boolean,
    ) {
        synchronized(lock) { super.delete(path, mustExist) }
    }

    override fun createSymlink(
        source: Path,
        target: Path,
    ) {
        synchronized(lock) { super.createSymlink(source, target) }
    }
}

private class LockedHandle(
    private val d: FileHandle,
    private val guard: SynchronizedObject,
    rw: Boolean,
) : FileHandle(rw) {
    override fun protectedRead(
        fileOffset: Long,
        array: ByteArray,
        arrayOffset: Int,
        byteCount: Int,
    ): Int = synchronized(guard) { d.read(fileOffset, array, arrayOffset, byteCount) }

    override fun protectedWrite(
        fileOffset: Long,
        array: ByteArray,
        arrayOffset: Int,
        byteCount: Int,
    ) {
        synchronized(guard) { d.write(fileOffset, array, arrayOffset, byteCount) }
    }

    override fun protectedFlush() {
        synchronized(guard) { d.flush() }
    }

    override fun protectedResize(size: Long) {
        synchronized(guard) { d.resize(size) }
    }

    override fun protectedSize(): Long = synchronized(guard) { d.size() }

    override fun protectedClose() {
        synchronized(guard) { d.close() }
    }
}

private class LockedSink(
    s: Sink,
    private val guard: SynchronizedObject,
) : SinkWrapper(s) {
    override fun write(
        source: Buffer,
        byteCount: Long,
    ) {
        synchronized(guard) { super.write(source, byteCount) }
    }

    override fun flush() {
        synchronized(guard) { super.flush() }
    }

    override fun close() {
        synchronized(guard) { super.close() }
    }
}

private class LockedSource(
    s: Source,
    private val guard: SynchronizedObject,
) : SourceWrapper(s) {
    override fun read(
        sink: Buffer,
        byteCount: Long,
    ): Long = synchronized(guard) { super.read(sink, byteCount) }

    override fun close() {
        synchronized(guard) { super.close() }
    }
}
