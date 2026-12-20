// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine.internal

/** The small host-file boundary needed by the TeX-engine backend. */
@Suppress("TooManyFunctions")
internal interface EngineFileSystem {
    /** The process's current working directory. */
    fun currentDirectory(): String

    /** Converts a path to an absolute, normalized path. */
    fun absolutePath(path: String): String

    /** Whether a path names a directory. */
    fun isDirectory(path: String): Boolean

    /** Whether a path names a readable regular file. */
    fun isReadableFile(path: String): Boolean

    /** Whether a path names a writable directory. */
    fun isWritableDirectory(path: String): Boolean

    /** Finds an executable using the host's executable search rules. */
    fun findExecutable(
        name: String,
        workingDirectory: String,
    ): String?

    /** Whether a path names a readable executable file. */
    fun isExecutableFile(path: String): Boolean

    /** Reads one environment variable, or null when it is absent. */
    fun environmentVariable(name: String): String?

    /** Reads a UTF-8 text file. */
    fun readText(path: String): String?

    /** Writes a UTF-8 text file, replacing an existing file. */
    fun writeText(
        path: String,
        text: String,
    ): Boolean

    /** Deletes a file if it exists. */
    fun delete(path: String): Boolean
}

/** Creates the platform's host-file implementation. */
internal expect fun defaultEngineFileSystem(): EngineFileSystem

/** Joins a directory and a child path. */
internal fun joinEnginePath(
    directory: String,
    name: String,
): String {
    val separator = if ('\\' in directory && '/' !in directory) '\\' else '/'
    return directory.trimEnd('/', '\\') + separator + name
}
