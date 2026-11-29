// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap

import okio.FileHandle
import okio.FileSystem
import okio.ForwardingFileSystem
import okio.Path

/**
 * A file system whose read-write handles behave like Okio's real JVM handles: every operation on one handle is `@Synchronized`
 * on that handle, so an fsync in progress holds up every other operation on the SAME handle (and only that one). [beforeFlush]
 * runs inside the handle's monitor right before the real fsync, so a test can make an fsync slow, count it, or hold it.
 *
 * A wrapper that did not do this once let a bug through: group commit passed its test and did nothing on a real disk.
 */
internal class JvmLikeHandles(
    delegate: FileSystem,
    private val beforeFlush: (Path) -> Unit = {},
) : ForwardingFileSystem(delegate) {
    override fun openReadWrite(
        file: Path,
        mustCreate: Boolean,
        mustExist: Boolean,
    ): FileHandle {
        val real = super.openReadWrite(file, mustCreate, mustExist)
        return object : FileHandle(true) {
            @Synchronized override fun protectedResize(size: Long) = real.resize(size)

            @Synchronized override fun protectedSize(): Long = real.size()

            @Synchronized override fun protectedRead(
                fileOffset: Long,
                array: ByteArray,
                arrayOffset: Int,
                byteCount: Int,
            ): Int = real.read(fileOffset, array, arrayOffset, byteCount)

            @Synchronized override fun protectedWrite(
                fileOffset: Long,
                array: ByteArray,
                arrayOffset: Int,
                byteCount: Int,
            ) = real.write(fileOffset, array, arrayOffset, byteCount)

            @Synchronized override fun protectedFlush() {
                beforeFlush(file)
                real.flush()
            }

            @Synchronized override fun protectedClose() = real.close()
        }
    }
}
