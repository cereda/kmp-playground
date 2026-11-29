// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap.internal

import okio.FileHandle
import okio.FileSystem
import okio.Path

/**
 * A read-only handle on [path] whose sharing does not block other opens. The writer's table handles and the
 * follower's table handles both open through this, so a cross-process follower and a deleting writer coexist
 * (and, on mingw, the writer's own extra read handles rotate). On mingw the handle only goes through the
 * sharing shim when [fs] is the real system file system; any other file system is delegated to unchanged.
 */
internal expect fun openSharedReadOnly(
    fs: FileSystem,
    path: Path,
): FileHandle

/**
 * A read-write handle on [path] whose sharing does not block other opens — the writer's manifest and WAL
 * handles open through this, and on mingw they carry the full sharing bits for the follower's reads (and the
 * second fsync handle). Delegates to [fs] unchanged when it is not the real system file system.
 */
internal expect fun openSharedReadWrite(
    fs: FileSystem,
    path: Path,
): FileHandle

/**
 * Reads [path] in full through one shared handle; null when it does not exist. The follower's manifest load
 * and WAL replay run through this so the same sharing rules apply to byte reads and to table handles — and,
 * on mingw, so a live writer's manifest handle never blocks the follower's read.
 */
internal expect fun readSharedBytes(
    fs: FileSystem,
    path: Path,
): ByteArray?
