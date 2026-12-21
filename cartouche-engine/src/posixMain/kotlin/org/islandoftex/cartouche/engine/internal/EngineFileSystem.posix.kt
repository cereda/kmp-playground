// SPDX-License-Identifier: BSD-3-Clause
@file:OptIn(ExperimentalForeignApi::class, ExperimentalNativeApi::class)

package org.islandoftex.cartouche.engine.internal

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.set
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import platform.posix.R_OK
import platform.posix.W_OK
import platform.posix.X_OK
import platform.posix.access
import platform.posix.fclose
import platform.posix.fopen
import platform.posix.fread
import platform.posix.fwrite
import platform.posix.getcwd
import platform.posix.getenv
import platform.posix.remove
import kotlin.experimental.ExperimentalNativeApi

/** Creates the native host-file implementation. */
internal actual fun defaultEngineFileSystem(): EngineFileSystem = NativeEngineFileSystem()

/** Reads a POSIX file mode using a width-normalized native representation. */
internal expect fun posixFileMode(path: String): Long?

private class NativeEngineFileSystem : EngineFileSystem {
    override fun currentDirectory(): String =
        memScoped {
            val buffer = allocArray<ByteVar>(PATH_BUFFER_SIZE)
            val result = getcwd(buffer, PATH_BUFFER_SIZE.toULong())
            result?.toKString().orEmpty()
        }

    override fun absolutePath(path: String): String {
        if (path.startsWith('/')) {
            return normalizePosixPath(path)
        }
        return normalizePosixPath(joinEnginePath(currentDirectory(), path))
    }

    override fun isDirectory(path: String): Boolean {
        val mode = posixFileMode(path) ?: return false
        return (mode and POSIX_FILE_TYPE_MASK) == POSIX_DIRECTORY_MODE
    }

    override fun isReadableFile(path: String): Boolean {
        val mode = posixFileMode(path) ?: return false
        return (mode and POSIX_FILE_TYPE_MASK) == POSIX_REGULAR_FILE_MODE &&
            access(path, R_OK) == 0
    }

    override fun isWritableDirectory(path: String): Boolean =
        access(path, W_OK) == 0 &&
            access(path, X_OK) == 0 &&
            isDirectory(path)

    override fun isExecutableFile(path: String): Boolean = access(path, X_OK) == 0 && isReadableFile(path)

    override fun environmentVariable(name: String): String? = getenv(name)?.toKString()

    override fun findExecutable(
        name: String,
        workingDirectory: String,
    ): String? {
        if (name.contains('/')) {
            val path = resolvePosixPath(workingDirectory, name)
            return path.takeIf(::isExecutable)
        }
        return getenv("PATH")
            ?.toKString()
            .orEmpty()
            .split(':')
            .asSequence()
            .map { directory ->
                if (directory.isEmpty()) {
                    workingDirectory
                } else {
                    resolvePosixPath(workingDirectory, directory)
                }
            }.map { directory -> joinEnginePath(directory, name) }
            .firstOrNull(::isExecutable)
    }

    override fun readText(path: String): String? {
        val file = fopen(path, "rb") ?: return null
        try {
            var bytes = ByteArray(READ_BUFFER_SIZE)
            var size = 0
            while (true) {
                if (size == bytes.size) {
                    bytes = bytes.copyOf(bytes.size * 2)
                }
                val count =
                    bytes.usePinned { pinned ->
                        fread(
                            pinned.addressOf(size),
                            1uL,
                            (bytes.size - size).toULong(),
                            file,
                        ).toInt()
                    }
                if (count <= 0) {
                    break
                }
                size += count
            }
            return bytes.decodeToString(0, size)
        } finally {
            fclose(file)
        }
    }

    @Suppress("ReturnCount")
    override fun writeText(
        path: String,
        text: String,
    ): Boolean {
        val file = fopen(path, "wb") ?: return false
        try {
            val bytes = text.encodeToByteArray()
            if (bytes.isEmpty()) {
                return true
            }
            val written =
                bytes.usePinned { pinned ->
                    fwrite(pinned.addressOf(0), 1uL, bytes.size.toULong(), file)
                }
            return written == bytes.size.toULong()
        } finally {
            fclose(file)
        }
    }

    override fun delete(path: String): Boolean = remove(path) == 0

    private fun isExecutable(path: String): Boolean = access(path, X_OK) == 0 && isReadableFile(path)

    private fun resolvePosixPath(
        workingDirectory: String,
        path: String,
    ): String =
        if (path.startsWith('/')) {
            normalizePosixPath(path)
        } else {
            normalizePosixPath(joinEnginePath(workingDirectory, path))
        }

    private fun normalizePosixPath(path: String): String {
        val absolute = path.startsWith('/')
        val segments = mutableListOf<String>()
        path.split('/').forEach { segment ->
            when (segment) {
                "" -> {}

                "." -> {}

                ".." -> {
                    if (segments.isNotEmpty() && segments.last() != "..") {
                        segments.removeAt(segments.lastIndex)
                    } else if (!absolute) {
                        segments += segment
                    }
                }

                else -> {
                    segments += segment
                }
            }
        }
        return "/" + segments.joinToString("/")
    }

    private companion object {
        const val PATH_BUFFER_SIZE = 4096
        const val READ_BUFFER_SIZE = 8192
        const val POSIX_FILE_TYPE_MASK = 0xF000L
        const val POSIX_DIRECTORY_MODE = 0x4000L
        const val POSIX_REGULAR_FILE_MODE = 0x8000L
    }
}
