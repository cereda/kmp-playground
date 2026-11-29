// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap.internal

import okio.FileHandle
import okio.FileSystem
import okio.Path

/**
 * Linux (x64 and arm64) actual of the shared-access seam: the plain Posix Okio backend. Unlink-behind-open
 * makes the sharing the seam promises free — a deleted file's open handles keep serving its bytes — so this
 * actual is exactly Okio's own opens.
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
