// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine.internal

import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

/** Creates the JVM host-file implementation. */
internal actual fun defaultEngineFileSystem(): EngineFileSystem = JvmEngineFileSystem()

private class JvmEngineFileSystem : EngineFileSystem {
    override fun currentDirectory(): String =
        Path
            .of("")
            .toAbsolutePath()
            .normalize()
            .toString()

    override fun absolutePath(path: String): String =
        Paths
            .get(path)
            .toAbsolutePath()
            .normalize()
            .toString()

    override fun isDirectory(path: String): Boolean = Files.isDirectory(Paths.get(path))

    override fun isReadableFile(path: String): Boolean {
        val file = Paths.get(path)
        return Files.isRegularFile(file) && Files.isReadable(file)
    }

    override fun isWritableDirectory(path: String): Boolean {
        val directory = Paths.get(path)
        return Files.isDirectory(directory) && Files.isWritable(directory)
    }

    override fun findExecutable(
        name: String,
        workingDirectory: String,
    ): String? {
        val candidate = Paths.get(name)
        if (candidate.isAbsolute || name.contains('/') || name.contains('\\')) {
            val path = resolve(workingDirectory, candidate)
            return path.takeIf { Files.isRegularFile(it) && Files.isExecutable(it) }?.toString()
        }
        val pathVariable = System.getenv("PATH").orEmpty()
        val extensions = executableExtensions()
        val pathDirectories = pathVariable.split(java.io.File.pathSeparatorChar).asSequence()
        val directories =
            if (extensions.isEmpty()) {
                pathDirectories
            } else {
                sequenceOf(workingDirectory) + pathDirectories
            }
        return directories
            .flatMap { directory ->
                val base = resolve(workingDirectory, Paths.get(directory).resolve(name))
                if (extensions.isEmpty()) {
                    sequenceOf(base)
                } else {
                    extensions.asSequence().map { extension ->
                        base.resolveSibling(base.fileName.toString() + extension)
                    }
                }
            }.firstOrNull { Files.isRegularFile(it) && Files.isExecutable(it) }
            ?.toString()
    }

    private fun resolve(
        workingDirectory: String,
        path: Path,
    ): Path =
        if (path.isAbsolute) {
            path.normalize()
        } else {
            Paths.get(workingDirectory).resolve(path).normalize()
        }

    override fun isExecutableFile(path: String): Boolean {
        val file = Paths.get(path)
        return Files.isRegularFile(file) && Files.isExecutable(file)
    }

    override fun environmentVariable(name: String): String? = System.getenv(name)

    override fun readText(path: String): String? =
        try {
            Files.readString(Paths.get(path), StandardCharsets.UTF_8)
        } catch (_: IOException) {
            null
        }

    override fun writeText(
        path: String,
        text: String,
    ): Boolean =
        try {
            Files.writeString(
                Paths.get(path),
                text,
                StandardCharsets.UTF_8,
            )
            true
        } catch (_: IOException) {
            false
        }

    override fun delete(path: String): Boolean =
        try {
            Files.deleteIfExists(Paths.get(path))
        } catch (_: IOException) {
            false
        }

    private fun executableExtensions(): List<String> {
        if (!System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)) {
            return emptyList()
        }
        val configured = System.getenv("PATHEXT")
        return (configured ?: ".COM;.EXE;.BAT;.CMD")
            .split(';')
            .filter { it.isNotBlank() }
    }
}
