// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap.internal

import okio.FileHandle
import okio.FileSystem
import okio.Path

/**
 * wasmJs (Node) actual of the shared-access seam: plain Okio opens. Node's file descriptors are per-process
 * and the wasm target is single-threaded, so the sharing the seam promises is indistinguishable from Okio's
 * own behavior — nothing to add.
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
