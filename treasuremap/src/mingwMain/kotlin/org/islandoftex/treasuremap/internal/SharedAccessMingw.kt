// SPDX-License-Identifier: BSD-3-Clause
@file:OptIn(ExperimentalForeignApi::class)

package org.islandoftex.treasuremap.internal

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.cValue
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import okio.FileHandle
import okio.FileSystem
import okio.IOException
import okio.Path
import platform.windows.CloseHandle
import platform.windows.CreateFileW
import platform.windows.ERROR_HANDLE_EOF
import platform.windows.FILE_ATTRIBUTE_NORMAL
import platform.windows.FILE_BEGIN
import platform.windows.FILE_SHARE_DELETE
import platform.windows.FILE_SHARE_READ
import platform.windows.FILE_SHARE_WRITE
import platform.windows.FlushFileBuffers
import platform.windows.GENERIC_READ
import platform.windows.GENERIC_WRITE
import platform.windows.GetFileSizeEx
import platform.windows.GetLastError
import platform.windows.HANDLE
import platform.windows.INVALID_HANDLE_VALUE
import platform.windows.LARGE_INTEGER
import platform.windows.OPEN_ALWAYS
import platform.windows.ReadFile
import platform.windows.SetEndOfFile
import platform.windows.SetFilePointerEx
import platform.windows.WriteFile
import platform.windows._OVERLAPPED

/**
 * The mingw shim: Okio's Windows backend opens handles with `FILE_SHARE_WRITE` only, so a second open of the same
 * file — in any process, or even a second handle in this one — is refused while a handle lives. The full
 * `READ|WRITE|DELETE` sharing here lets the writer and cross-process followers coexist and lets a table a follower
 * still holds be deleted behind it (the open handle keeps serving the unlinked bytes, POSIX-like). The share bits
 * of whoever opens FIRST are the rule for everyone else, so both sides open through this shim. The shape mirrors
 * Okio's own `WindowsFileHandle`. The semantics it implements are USAGE.md's section 21 ("Read-only opens").
 */
internal class SharedWindowsHandle private constructor(
    private val file: HANDLE?,
    write: Boolean,
) : FileHandle(write) {
    companion object {
        @OptIn(ExperimentalForeignApi::class)
        fun open(
            path: Path,
            write: Boolean,
        ): SharedWindowsHandle {
            val share = (FILE_SHARE_READ or FILE_SHARE_WRITE or FILE_SHARE_DELETE).toUInt()
            val access = if (write) GENERIC_READ or GENERIC_WRITE.toUInt() else GENERIC_READ
            // OPEN_ALWAYS matches Okio's own openReadWrite(mustCreate = false, mustExist = false): the caller decides
            // whether the file may be created (recovery, WAL), and read-only opens are called on existing files.
            val h =
                CreateFileW(
                    path.toString(),
                    access,
                    share,
                    null,
                    OPEN_ALWAYS.toUInt(),
                    FILE_ATTRIBUTE_NORMAL.toUInt(),
                    null,
                )
            if (h == INVALID_HANDLE_VALUE) {
                throw IOException("$path: Windows open failed (error ${GetLastError()})")
            }
            return SharedWindowsHandle(h, write)
        }
    }

    @OptIn(ExperimentalForeignApi::class)
    override fun protectedSize(): Long {
        memScoped {
            val result = alloc<LARGE_INTEGER>()
            if (GetFileSizeEx(file, result.ptr) == 0) {
                throw IOException("size failed on file ${GetLastError()}")
            }
            return (result.HighPart.toLong() shl 32) + (result.LowPart.toLong() and 0xffffffffL)
        }
    }

    @OptIn(ExperimentalForeignApi::class)
    override fun protectedRead(
        fileOffset: Long,
        array: ByteArray,
        arrayOffset: Int,
        byteCount: Int,
    ): Int {
        if (array.isEmpty()) return 0
        val read =
            array.usePinned { pinned ->
                byteCount.let { count ->
                    memScoped {
                        val overlapped = alloc<_OVERLAPPED>()
                        overlapped.Offset = fileOffset.toUInt()
                        overlapped.OffsetHigh = (fileOffset ushr 32).toUInt()
                        val readResult =
                            ReadFile(
                                hFile = file,
                                lpBuffer = pinned.addressOf(arrayOffset),
                                nNumberOfBytesToRead = count.toUInt(),
                                lpNumberOfBytesRead = null,
                                lpOverlapped = overlapped.ptr,
                            )
                        if (readResult == 0 && GetLastError().toInt() != ERROR_HANDLE_EOF) {
                            throw IOException("read failed at $fileOffset (error ${GetLastError()})")
                        }
                        overlapped.InternalHigh.toInt()
                    }
                }
            }
        return if (read == 0) -1 else read // EOF reports as 0 bytes: okio's contract is -1
    }

    @OptIn(ExperimentalForeignApi::class)
    override fun protectedWrite(
        fileOffset: Long,
        array: ByteArray,
        arrayOffset: Int,
        byteCount: Int,
    ) {
        if (array.isEmpty()) return
        array.usePinned { pinned ->
            memScoped {
                val overlapped = alloc<_OVERLAPPED>()
                overlapped.Offset = fileOffset.toUInt()
                overlapped.OffsetHigh = (fileOffset ushr 32).toUInt()
                val writeResult =
                    WriteFile(
                        hFile = file,
                        lpBuffer = pinned.addressOf(arrayOffset),
                        nNumberOfBytesToWrite = byteCount.toUInt(),
                        lpNumberOfBytesWritten = null,
                        lpOverlapped = overlapped.ptr,
                    )
                if (writeResult == 0) throw IOException("write failed at $fileOffset (error ${GetLastError()})")
            }
        }
    }

    @OptIn(ExperimentalForeignApi::class)
    override fun protectedFlush() {
        if (FlushFileBuffers(file) == 0) {
            throw IOException("flush failed (error ${GetLastError()})")
        }
    }

    @OptIn(ExperimentalForeignApi::class)
    override fun protectedResize(size: Long) {
        // SetFilePointerEx, NOT SetFilePointer: the older call reports failure by returning the new position's
        // low DWORD, so a resize to offset 0 returns 0 and looks like a failure (okio's own WindowsFileHandle
        // has exactly this bug in 3.18.2 — a fresh container's resize(0) died with "The operation completed
        // successfully" on real Windows, which is why the container opens through THIS shim). The Ex variant
        // answers with a BOOL and never confuses the two.
        val distance =
            cValue<LARGE_INTEGER> {
                LowPart = size.toUInt()
                HighPart = (size ushr 32).toInt()
            }
        if (SetFilePointerEx(file, distance, null, FILE_BEGIN.toUInt()) == 0) {
            throw IOException("resize failed to $size (error ${GetLastError()})")
        }
        if (SetEndOfFile(file) == 0) {
            throw IOException("resize failed to $size (error ${GetLastError()})")
        }
    }

    @OptIn(ExperimentalForeignApi::class)
    override fun protectedClose() {
        if (CloseHandle(file) == 0) {
            throw IOException("close failed (error ${GetLastError()})")
        }
    }
}

/**
 * The shim applies ONLY to Okio's real system file system: `FileSystem.SYSTEM` on Kotlin/Native is one stable
 * `PosixFileSystem` object, so the identity check decides between it and any other file system — a fake or
 * forwarded one (the common test suites run on `FakeFileSystem`, which keeps its own open-file bookkeeping and
 * refuses the second open by design) must keep its own semantics and its own paths, never a raw `CreateFileW`
 * beside them. This delegation is what keeps the common suites portable on Windows.
 */
internal actual fun openSharedReadOnly(
    fs: FileSystem,
    path: Path,
): FileHandle = if (fs === FileSystem.SYSTEM) SharedWindowsHandle.open(path, write = false) else fs.openReadOnly(path)

/**
 * The write-shaped twin: the writer's manifest and WAL handles carry the full sharing bits for the follower's
 * reads, the second fsync handle, and the container's opens. Same identity check as [openSharedReadOnly].
 */
internal actual fun openSharedReadWrite(
    fs: FileSystem,
    path: Path,
): FileHandle = if (fs === FileSystem.SYSTEM) SharedWindowsHandle.open(path, write = true) else fs.openReadWrite(path)

/**
 * The follower's manifest load and WAL replay read through this so the same sharing rules cover byte reads
 * and table handles; on the system file system the one-shot read goes through a shim handle.
 */
internal actual fun readSharedBytes(
    fs: FileSystem,
    path: Path,
): ByteArray? {
    if (!fs.exists(path)) return null
    if (fs !== FileSystem.SYSTEM) return fs.read(path) { readByteArray() }
    val h = openSharedReadOnly(fs, path)
    try {
        return h.readFully(0, h.size().toInt())
    } finally {
        h.close()
    }
}
