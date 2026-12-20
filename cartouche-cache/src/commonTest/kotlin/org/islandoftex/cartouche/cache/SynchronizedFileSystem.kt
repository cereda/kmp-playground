// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cache

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okio.Buffer
import okio.FileHandle
import okio.FileMetadata
import okio.FileSystem
import okio.ForwardingFileSystem
import okio.Path
import okio.Sink
import okio.Source
import okio.Timeout

/**
 * Serializes every operation on [delegate]. Okio's FakeFileSystem keeps its open-file bookkeeping in
 * plain lists, so it is not safe when TreasureMap's background work hits it from another thread
 * (real file systems are). Only test infrastructure needs this.
 */
internal class SynchronizedFileSystem(
    delegate: FileSystem,
) : ForwardingFileSystem(delegate) {
    private val guard = Mutex()

    private fun <T> guarded(block: () -> T): T = runBlocking { guard.withLock(action = block) }

    override fun canonicalize(path: Path): Path = guarded { super.canonicalize(path) }

    override fun metadataOrNull(path: Path): FileMetadata? = guarded { super.metadataOrNull(path) }

    override fun list(dir: Path): List<Path> = guarded { super.list(dir) }

    override fun listOrNull(dir: Path): List<Path>? = guarded { super.listOrNull(dir) }

    override fun openReadOnly(file: Path): FileHandle =
        guarded { SynchronizedFileHandle(super.openReadOnly(file), guard, readWrite = false) }

    override fun openReadWrite(
        file: Path,
        mustCreate: Boolean,
        mustExist: Boolean,
    ): FileHandle =
        guarded {
            SynchronizedFileHandle(
                super.openReadWrite(file, mustCreate = mustCreate, mustExist = mustExist),
                guard,
                readWrite = true,
            )
        }

    override fun source(file: Path): Source = guarded { SynchronizedSource(super.source(file), guard) }

    override fun sink(
        file: Path,
        mustCreate: Boolean,
    ): Sink = guarded { SynchronizedSink(super.sink(file, mustCreate = mustCreate), guard) }

    override fun appendingSink(
        file: Path,
        mustExist: Boolean,
    ): Sink = guarded { SynchronizedSink(super.appendingSink(file, mustExist = mustExist), guard) }

    override fun createDirectory(
        dir: Path,
        mustCreate: Boolean,
    ) {
        guarded { super.createDirectory(dir, mustCreate = mustCreate) }
    }

    override fun atomicMove(
        source: Path,
        target: Path,
    ) {
        guarded { super.atomicMove(source, target) }
    }

    override fun delete(
        path: Path,
        mustExist: Boolean,
    ) {
        guarded { super.delete(path, mustExist = mustExist) }
    }

    override fun createSymlink(
        source: Path,
        target: Path,
    ) {
        guarded { super.createSymlink(source, target) }
    }
}

private class SynchronizedFileHandle(
    private val delegate: FileHandle,
    private val guard: Mutex,
    readWrite: Boolean,
) : FileHandle(readWrite) {
    private fun <T> guarded(block: () -> T): T = runBlocking { guard.withLock(action = block) }

    override fun protectedRead(
        fileOffset: Long,
        array: ByteArray,
        arrayOffset: Int,
        byteCount: Int,
    ): Int = guarded { delegate.read(fileOffset, array, arrayOffset, byteCount) }

    override fun protectedWrite(
        fileOffset: Long,
        array: ByteArray,
        arrayOffset: Int,
        byteCount: Int,
    ) {
        guarded { delegate.write(fileOffset, array, arrayOffset, byteCount) }
    }

    override fun protectedFlush() {
        guarded { delegate.flush() }
    }

    override fun protectedResize(size: Long) {
        guarded { delegate.resize(size) }
    }

    override fun protectedSize(): Long = guarded { delegate.size() }

    override fun protectedClose() {
        guarded { delegate.close() }
    }
}

private class SynchronizedSink(
    private val delegate: Sink,
    private val guard: Mutex,
) : Sink {
    private fun <T> guarded(block: () -> T): T = runBlocking { guard.withLock(action = block) }

    override fun write(
        source: Buffer,
        byteCount: Long,
    ) {
        guarded { delegate.write(source, byteCount) }
    }

    override fun flush() {
        guarded { delegate.flush() }
    }

    override fun timeout(): Timeout = guarded { delegate.timeout() }

    override fun close() {
        guarded { delegate.close() }
    }
}

private class SynchronizedSource(
    private val delegate: Source,
    private val guard: Mutex,
) : Source {
    private fun <T> guarded(block: () -> T): T = runBlocking { guard.withLock(action = block) }

    override fun read(
        sink: Buffer,
        byteCount: Long,
    ): Long = guarded { delegate.read(sink, byteCount) }

    override fun timeout(): Timeout = guarded { delegate.timeout() }

    override fun close() {
        guarded { delegate.close() }
    }
}
