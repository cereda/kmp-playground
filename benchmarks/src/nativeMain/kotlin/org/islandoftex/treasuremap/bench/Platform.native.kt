// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap.bench

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import okio.FileSystem
import okio.Path
import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.Platform

actual fun systemFileSystem(): FileSystem = FileSystem.SYSTEM

actual fun systemTempDir(): Path = FileSystem.SYSTEM_TEMPORARY_DIRECTORY

actual fun usedMemoryBytes(): Long = -1L

@OptIn(ExperimentalNativeApi::class)
actual fun platformName(): String = "Native ${Platform.osFamily}/${Platform.cpuArchitecture}"

actual fun <T> runBlockingPlatform(block: suspend CoroutineScope.() -> T): T = runBlocking { block() }
