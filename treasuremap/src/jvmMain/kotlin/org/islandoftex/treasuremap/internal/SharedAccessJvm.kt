// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap.internal

import okio.FileHandle
import okio.FileSystem
import okio.Path

/**
 * JVM actual of the shared-access seam: plain Okio opens. The JDK's NIO channels open with full
 * `READ|WRITE|DELETE` sharing, so there is nothing for this actual to add — the sharing the seam promises is
 * the platform's own behavior here (and the single-file container's resize is a channel truncate, without the
 * mingw `SetFilePointer` pitfall).
 */
internal actual fun openSharedReadOnly(
    fs: FileSystem,
    path: Path,
): FileHandle = fs.openReadOnly(path)

internal actual fun openSharedReadWrite(
    fs: FileSystem,
    path: Path,
): FileHandle = fs.openReadWrite(path)

internal actual fun readSharedBytes(
    fs: FileSystem,
    path: Path,
): ByteArray? = if (fs.exists(path)) fs.read(path) { readByteArray() } else null
