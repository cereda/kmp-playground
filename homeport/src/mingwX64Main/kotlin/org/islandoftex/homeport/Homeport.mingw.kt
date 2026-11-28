// SPDX-License-Identifier: BSD-3-Clause
@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package org.islandoftex.homeport

import kotlinx.cinterop.UShortVar
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.toKStringFromUtf16
import platform.windows.GetEnvironmentVariableW

/**
 * The Win32 environment's own reading: the variables the API hands
 * over, in their own wide spelling (the narrow one would answer
 * the ANSI code page, and a path with an accent would lose it).
 */
internal actual fun systemEnvironment(): EnvironmentReader =
    EnvironmentReader { name ->
        memScoped {
            // the size probe: the API answers the buffer's own size
            // when the buffer cannot hold the answer (the null
            // terminator included)
            val needed = GetEnvironmentVariableW(name, null, 0u)
            if (needed == 0u) {
                null
            } else {
                val buffer = allocArray<UShortVar>(needed.toInt())
                val written = GetEnvironmentVariableW(name, buffer, needed)
                if (written == 0u) null else buffer.toKStringFromUtf16()
            }
        }
    }

/**
 * The Win32 separator: the backslash, the platform's own.
 */
internal actual fun platformSeparator(): String = "\\"

/**
 * The Win32 faces' own face: the roaming and the local variables,
 * with the home's own spellings as the fallback.
 */
internal actual fun readFaces(environment: EnvironmentReader): Faces = windowsFaces(environment)
