// SPDX-License-Identifier: BSD-3-Clause
@file:OptIn(ExperimentalForeignApi::class)

package org.islandoftex.cartouche.engine.internal

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.UIntVar
import kotlinx.cinterop.UShortVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.set
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.windows.CREATE_ALWAYS
import platform.windows.CloseHandle
import platform.windows.CreateFileW
import platform.windows.DeleteFileW
import platform.windows.FILE_ATTRIBUTE_DIRECTORY
import platform.windows.FILE_ATTRIBUTE_NORMAL
import platform.windows.FILE_FLAG_BACKUP_SEMANTICS
import platform.windows.FILE_SHARE_DELETE
import platform.windows.FILE_SHARE_READ
import platform.windows.FILE_SHARE_WRITE
import platform.windows.GENERIC_READ
import platform.windows.GENERIC_WRITE
import platform.windows.GetCurrentDirectoryW
import platform.windows.GetEnvironmentVariableW
import platform.windows.GetFileAttributesW
import platform.windows.GetFullPathNameW
import platform.windows.INVALID_FILE_ATTRIBUTES
import platform.windows.INVALID_HANDLE_VALUE
import platform.windows.OPEN_EXISTING
import platform.windows.ReadFile
import platform.windows.WriteFile

/** Creates the Windows host-file implementation. */
internal actual fun defaultEngineFileSystem(): EngineFileSystem = MingwEngineFileSystem()

private class MingwEngineFileSystem : EngineFileSystem {
    override fun currentDirectory(): String =
        memScoped {
            val buffer = allocArray<UShortVar>(PATH_BUFFER_SIZE)
            val length = GetCurrentDirectoryW(PATH_BUFFER_SIZE.toUInt(), buffer)
            if (length == 0u || length >= PATH_BUFFER_SIZE.toUInt()) {
                ""
            } else {
                wideString(buffer, length.toInt())
            }
        }

    override fun absolutePath(path: String): String = fullPath(path)

    override fun isDirectory(path: String): Boolean {
        val attributes = GetFileAttributesW(path)
        return attributes != INVALID_FILE_ATTRIBUTES &&
            (attributes and FILE_ATTRIBUTE_DIRECTORY.toUInt()) != 0u
    }

    @Suppress("ReturnCount")
    override fun isReadableFile(path: String): Boolean {
        val attributes = GetFileAttributesW(path)
        if (attributes == INVALID_FILE_ATTRIBUTES ||
            (attributes and FILE_ATTRIBUTE_DIRECTORY.toUInt()) != 0u
        ) {
            return false
        }
        val handle =
            CreateFileW(
                path,
                GENERIC_READ,
                FILE_SHARE_READ.toUInt() or FILE_SHARE_WRITE.toUInt() or FILE_SHARE_DELETE.toUInt(),
                null,
                OPEN_EXISTING.toUInt(),
                FILE_ATTRIBUTE_NORMAL.toUInt(),
                null,
            )
        if (handle == null || handle == INVALID_HANDLE_VALUE) {
            return false
        }
        CloseHandle(handle)
        return true
    }

    @Suppress("ReturnCount")
    override fun isWritableDirectory(path: String): Boolean {
        if (!isDirectory(path)) {
            return false
        }
        val handle =
            CreateFileW(
                path,
                GENERIC_READ or GENERIC_WRITE.toUInt(),
                FILE_SHARE_READ.toUInt() or FILE_SHARE_WRITE.toUInt() or FILE_SHARE_DELETE.toUInt(),
                null,
                OPEN_EXISTING.toUInt(),
                FILE_FLAG_BACKUP_SEMANTICS.toUInt(),
                null,
            )
        if (handle == null || handle == INVALID_HANDLE_VALUE) {
            return false
        }
        CloseHandle(handle)
        return true
    }

    override fun isExecutableFile(path: String): Boolean = isRegularFile(path)

    override fun environmentVariable(name: String): String? =
        memScoped {
            val required = GetEnvironmentVariableW(name, null, 0u)
            if (required == 0u) {
                null
            } else {
                val buffer = allocArray<UShortVar>(required.toInt() + 1)
                val length = GetEnvironmentVariableW(name, buffer, required)
                if (length == 0u) {
                    null
                } else {
                    wideString(buffer, length.toInt())
                }
            }
        }

    override fun findExecutable(
        name: String,
        workingDirectory: String,
    ): String? {
        if (name.contains('/') || name.contains('\\')) {
            val path =
                if (isAbsolute(name)) {
                    fullPath(name)
                } else {
                    fullPath(joinEnginePath(workingDirectory, name))
                }
            return path.takeIf { isRegularFile(it) }
        }
        val extensions = executableExtensions()
        val candidates = sequenceOf(name) + extensions.asSequence().map { extension -> name + extension }
        val directories =
            sequenceOf(workingDirectory) +
                environmentVariable("PATH")
                    .orEmpty()
                    .split(';')
                    .asSequence()
                    .filter { it.isNotBlank() }
        return directories
            .flatMap { directory -> candidates.map { candidate -> joinEnginePath(directory, candidate) } }
            .map { fullPath(it) }
            .firstOrNull { isRegularFile(it) }
    }

    override fun readText(path: String): String? {
        val handle =
            CreateFileW(
                path,
                GENERIC_READ,
                FILE_SHARE_READ.toUInt() or FILE_SHARE_WRITE.toUInt() or FILE_SHARE_DELETE.toUInt(),
                null,
                OPEN_EXISTING.toUInt(),
                FILE_ATTRIBUTE_NORMAL.toUInt(),
                null,
            )
        if (handle == null || handle == INVALID_HANDLE_VALUE) {
            return null
        }
        try {
            var bytes = ByteArray(READ_BUFFER_SIZE)
            var size = 0
            memScoped {
                val count = alloc<UIntVar>()
                while (true) {
                    if (size == bytes.size) {
                        bytes = bytes.copyOf(bytes.size * 2)
                    }
                    val requested = bytes.size - size
                    val read =
                        bytes.usePinned { pinned ->
                            ReadFile(
                                handle,
                                pinned.addressOf(size),
                                requested.toUInt(),
                                count.ptr,
                                null,
                            )
                        }
                    if (read == 0 || count.value == 0u) {
                        break
                    }
                    size += count.value.toInt()
                }
            }
            return bytes.decodeToString(0, size)
        } finally {
            CloseHandle(handle)
        }
    }

    @Suppress("ReturnCount")
    override fun writeText(
        path: String,
        text: String,
    ): Boolean {
        val handle =
            CreateFileW(
                path,
                GENERIC_WRITE.toUInt(),
                FILE_SHARE_READ.toUInt() or FILE_SHARE_WRITE.toUInt() or FILE_SHARE_DELETE.toUInt(),
                null,
                CREATE_ALWAYS.toUInt(),
                FILE_ATTRIBUTE_NORMAL.toUInt(),
                null,
            )
        if (handle == null || handle == INVALID_HANDLE_VALUE) {
            return false
        }
        val bytes = text.encodeToByteArray()
        try {
            if (bytes.isEmpty()) {
                return true
            }
            memScoped {
                val count = alloc<UIntVar>()
                var written = 0
                while (written < bytes.size) {
                    val requested = bytes.size - written
                    val result =
                        bytes.usePinned { pinned ->
                            WriteFile(
                                handle,
                                pinned.addressOf(written),
                                requested.toUInt(),
                                count.ptr,
                                null,
                            )
                        }
                    if (result == 0 || count.value == 0u) {
                        return false
                    }
                    written += count.value.toInt()
                }
            }
            return true
        } finally {
            CloseHandle(handle)
        }
    }

    override fun delete(path: String): Boolean = DeleteFileW(path) != 0

    private fun isRegularFile(path: String): Boolean {
        val attributes = GetFileAttributesW(path)
        return attributes != INVALID_FILE_ATTRIBUTES &&
            (attributes and FILE_ATTRIBUTE_DIRECTORY.toUInt()) == 0u
    }

    private fun isAbsolute(path: String): Boolean = path.startsWith('\\') || WINDOWS_ABSOLUTE.matches(path)

    private fun fullPath(path: String): String =
        memScoped {
            val required = GetFullPathNameW(path, 0u, null, null)
            if (required == 0u) {
                path
            } else {
                val buffer = allocArray<UShortVar>(required.toInt() + 1)
                val length = GetFullPathNameW(path, required, buffer, null)
                if (length == 0u || length >= required) {
                    path
                } else {
                    wideString(buffer, length.toInt())
                }
            }
        }

    private fun executableExtensions(): List<String> =
        environmentVariable("PATHEXT")
            .orEmpty()
            .split(';')
            .filter { it.isNotBlank() }

    private fun wideString(
        buffer: kotlinx.cinterop.CPointer<UShortVar>,
        length: Int,
    ): String {
        val characters = CharArray(length) { index -> buffer[index].toInt().toChar() }
        return characters.concatToString()
    }

    private companion object {
        const val PATH_BUFFER_SIZE = 32768
        const val READ_BUFFER_SIZE = 8192
        val WINDOWS_ABSOLUTE = Regex("^[A-Za-z]:[\\\\/].*")
    }
}
