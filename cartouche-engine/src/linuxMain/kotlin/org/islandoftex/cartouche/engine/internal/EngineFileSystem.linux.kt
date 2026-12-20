// SPDX-License-Identifier: BSD-3-Clause
@file:OptIn(ExperimentalForeignApi::class)

package org.islandoftex.cartouche.engine.internal

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import platform.posix.stat

/** Reads a Linux POSIX file mode. */
internal actual fun posixFileMode(path: String): Long? =
    memScoped {
        val information = alloc<stat>()
        if (stat(path, information.ptr) != 0) {
            null
        } else {
            information.st_mode.toLong()
        }
    }
