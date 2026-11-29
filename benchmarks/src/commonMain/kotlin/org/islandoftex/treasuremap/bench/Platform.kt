// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap.bench

import kotlinx.coroutines.CoroutineScope
import okio.FileSystem
import okio.Path

/** The host file system the databases are measured on (never a fake). */
expect fun systemFileSystem(): FileSystem

/** Where the databases go when `--dir=` is not given. */
expect fun systemTempDir(): Path

/** Heap in use after a GC, or -1 when the platform cannot tell. */
expect fun usedMemoryBytes(): Long

/** One line naming the platform for the run header (runtime version, OS, cores). */
expect fun platformName(): String

/** Blocks the caller until [block] completes; the plain `runBlocking` on every platform this harness targets. */
expect fun <T> runBlockingPlatform(block: suspend CoroutineScope.() -> T): T
