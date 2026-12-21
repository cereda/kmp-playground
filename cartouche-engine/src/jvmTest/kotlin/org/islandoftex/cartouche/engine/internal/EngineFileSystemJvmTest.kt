// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine.internal

import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EngineFileSystemJvmTest {
    @Test
    fun `current and absolute paths are normalized`() {
        val fileSystem = defaultEngineFileSystem()
        val current = fileSystem.currentDirectory()

        assertTrue(Path.of(current).isAbsolute)
        assertEquals(Path.of(current).normalize().toString(), current)
        assertEquals(
            Path
                .of(current)
                .resolve("child")
                .normalize()
                .toString(),
            fileSystem.absolutePath("child"),
        )
        assertEquals(
            Path
                .of("child")
                .toAbsolutePath()
                .normalize()
                .toString(),
            fileSystem.absolutePath("child"),
        )
    }

    @Test
    fun `directories and regular files are distinguished`() {
        val fileSystem = defaultEngineFileSystem()
        val directory = Files.createTempDirectory("cartouche-engine-test")
        val file = Files.writeString(directory.resolve("file.txt"), "content")

        assertTrue(fileSystem.isDirectory(directory.toString()))
        assertTrue(fileSystem.isWritableDirectory(directory.toString()))
        assertTrue(fileSystem.isReadableFile(file.toString()))
        assertFalse(fileSystem.isReadableFile(directory.toString()))
        assertFalse(fileSystem.isWritableDirectory(file.toString()))
        assertFalse(fileSystem.isDirectory(file.toString()))

        Files.delete(file)
        Files.delete(directory)
    }

    @Test
    fun `an executable is found by name and by path`() {
        val fileSystem = defaultEngineFileSystem()
        val directory = Files.createTempDirectory("cartouche-engine-test")
        val executable = directory.resolve("tool.sh")
        Files.writeString(executable, "#!/bin/sh\n", StandardCharsets.UTF_8)
        executable.toFile().setExecutable(true)

        val byPath = fileSystem.findExecutable(executable.toString(), directory.toString())
        val byRelativePath = fileSystem.findExecutable("./tool.sh", directory.toString())
        val bySearchPath = fileSystem.findExecutable("sh", directory.toString())

        assertEquals(executable.toString(), byPath)
        assertEquals(executable.toString(), byRelativePath)
        assertNotNull(bySearchPath)
        assertNull(fileSystem.findExecutable("definitely-not-an-executable", directory.toString()))

        Files.delete(executable)
        Files.delete(directory)
    }

    @Test
    fun `executable extensions on Windows are honored`() {
        val fileSystem = defaultEngineFileSystem()
        val directory = Files.createTempDirectory("cartouche-engine-test")
        val executable = directory.resolve("tool.EXE")
        Files.writeString(executable, "#!/bin/sh\n", StandardCharsets.UTF_8)
        executable.toFile().setExecutable(true)
        val originalName = System.getProperty("os.name")

        try {
            System.setProperty("os.name", "Windows 11")
            assertEquals(executable.toString(), fileSystem.findExecutable("tool", directory.toString()))
        } finally {
            if (originalName == null) {
                System.clearProperty("os.name")
            } else {
                System.setProperty("os.name", originalName)
            }
            Files.delete(executable)
            Files.delete(directory)
        }
    }

    @Test
    fun `explicit executable paths reject regular files and accept backslash names`() {
        val fileSystem = defaultEngineFileSystem()
        val directory = Files.createTempDirectory("cartouche-engine-test")
        val regularFile = directory.resolve("regular.txt")
        Files.writeString(regularFile, "content")
        val backslashName = "tool\\name"
        val executable =
            if (File.separatorChar == '\\') {
                val child = directory.resolve("tool")
                Files.writeString(child, "#!/bin/sh\n", StandardCharsets.UTF_8)
                child.toFile().setExecutable(true)
                child
            } else {
                val child = directory.resolve(backslashName)
                Files.writeString(child, "#!/bin/sh\n", StandardCharsets.UTF_8)
                child.toFile().setExecutable(true)
                child
            }

        assertNull(fileSystem.findExecutable(regularFile.toString(), directory.toString()))
        assertEquals(
            executable.toString(),
            fileSystem.findExecutable(backslashName, directory.toString()),
        )

        Files.delete(executable)
        Files.delete(regularFile)
        Files.delete(directory)
    }

    @Test
    fun `executability and environment variables are exposed`() {
        val fileSystem = defaultEngineFileSystem()
        val directory = Files.createTempDirectory("cartouche-engine-test")
        val regularFile = Files.writeString(directory.resolve("regular.txt"), "content")
        val executable = Files.writeString(directory.resolve("tool.sh"), "#!/bin/sh\n")
        executable.toFile().setExecutable(true)
        val missing = directory.resolve("missing")

        assertTrue(fileSystem.isExecutableFile(executable.toString()))
        assertFalse(fileSystem.isExecutableFile(regularFile.toString()))
        assertFalse(fileSystem.isExecutableFile(directory.toString()))
        assertFalse(fileSystem.isExecutableFile(missing.toString()))
        assertEquals(System.getenv("PATH"), fileSystem.environmentVariable("PATH"))
        assertNull(fileSystem.environmentVariable("CARTOUCHE_MISSING_ENVIRONMENT_VARIABLE"))

        Files.delete(executable)
        Files.delete(regularFile)
        Files.delete(directory)
    }

    @Test
    fun `text can be written read and deleted`() {
        val fileSystem = defaultEngineFileSystem()
        val directory = Files.createTempDirectory("cartouche-engine-test")
        val file = directory.resolve("file.txt")

        assertTrue(fileSystem.writeText(file.toString(), "hello"))
        assertEquals("hello", fileSystem.readText(file.toString()))
        assertTrue(fileSystem.delete(file.toString()))
        assertFalse(fileSystem.delete(file.toString()))
        assertNull(fileSystem.readText(file.toString()))

        Files.delete(directory)
    }

    @Test
    fun `large utf8 text and overwrite truncation round-trip`() {
        val fileSystem = defaultEngineFileSystem()
        val directory = Files.createTempDirectory("cartouche-engine-test")
        val file = directory.resolve("large.txt")
        val content =
            buildString {
                repeat(2_000) { index ->
                    append("\\newcommand{\\entry$index}{value αβγ ✓}\n")
                }
            }

        try {
            assertTrue(fileSystem.writeText(file.toString(), content))
            assertEquals(content, fileSystem.readText(file.toString()))
            assertTrue(fileSystem.writeText(file.toString(), "short"))
            assertEquals("short", fileSystem.readText(file.toString()))
            assertTrue(fileSystem.writeText(file.toString(), ""))
            assertEquals("", fileSystem.readText(file.toString()))
        } finally {
            Files.deleteIfExists(file)
            Files.deleteIfExists(directory)
        }
    }

    @Test
    fun `invalid host file operations fail cleanly`() {
        val fileSystem = defaultEngineFileSystem()
        val directory = Files.createTempDirectory("cartouche-engine-test")
        val missing = directory.resolve("missing/file.txt")

        assertNull(fileSystem.readText(missing.toString()))
        assertFalse(fileSystem.writeText(missing.toString(), "content"))
        assertFalse(fileSystem.delete(missing.toString()))
        assertFalse(fileSystem.isReadableFile(missing.toString()))

        Files.delete(directory)
    }

    @Test
    fun `paths use the host separator`() {
        assertEquals("/work/file", joinEnginePath("/work", "file"))
        assertEquals("/work/file", joinEnginePath("/work/", "file"))
        assertEquals("C:\\work\\file", joinEnginePath("C:\\work", "file"))
        assertEquals("C:\\work/file", joinEnginePath("C:\\work/", "file"))
        assertContains(joinEnginePath("C:\\work", "file"), "\\")
    }
}
