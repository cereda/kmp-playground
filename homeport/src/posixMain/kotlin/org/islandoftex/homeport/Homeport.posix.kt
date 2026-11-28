// SPDX-License-Identifier: BSD-3-Clause
@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package org.islandoftex.homeport

import kotlinx.cinterop.toKString
import platform.posix.getenv

/**
 * The POSIX environment's own reading: the variables the C library
 * hands over (the bytes are the locale's own, and the native's own
 * decoding reads them as UTF-8).
 */
internal actual fun systemEnvironment(): EnvironmentReader = EnvironmentReader { name -> getenv(name)?.toKString() }

/**
 * The POSIX separator: the slash, the unix-likes' own.
 */
internal actual fun platformSeparator(): String = "/"
