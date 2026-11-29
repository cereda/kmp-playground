// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap.bench

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import okio.FileSystem
import okio.Path

actual fun systemFileSystem(): FileSystem = FileSystem.SYSTEM

actual fun systemTempDir(): Path = FileSystem.SYSTEM_TEMPORARY_DIRECTORY

actual fun usedMemoryBytes(): Long {
    val r = Runtime.getRuntime()
    System.gc()
    return r.totalMemory() - r.freeMemory()
}

actual fun platformName(): String =
    "JVM ${System.getProperty(
        "java.version",
    )} on ${System.getProperty(
        "os.name",
    )} (${System.getProperty("os.arch")}), ${Runtime.getRuntime().availableProcessors()} hardware threads"

actual fun <T> runBlockingPlatform(block: suspend CoroutineScope.() -> T): T = runBlocking { block() }
