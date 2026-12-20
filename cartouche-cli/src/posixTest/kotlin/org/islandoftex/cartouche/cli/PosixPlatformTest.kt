// SPDX-License-Identifier: BSD-3-Clause
@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package org.islandoftex.cartouche.cli

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.set
import platform.posix.fclose
import platform.posix.fopen
import platform.posix.fwrite
import platform.posix.getpid
import platform.posix.remove
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class PosixPlatformTest {
    @Test
    fun `posix request file system reads bytes and reports failures`() {
        val path = temporaryPath("request")
        try {
            writeBytes(path, "{\"schemaVersion\":1}".encodeToByteArray())
            val loaded = PosixRequestFileSystem.readFile(path)
            assertTrue(loaded is RequestFileRead.Bytes)
            assertContentEquals("{\"schemaVersion\":1}".encodeToByteArray(), loaded.value)

            val missing = PosixRequestFileSystem.readFile("$path.missing")
            assertTrue(missing is RequestFileRead.Failed)
            assertEquals(RequestReadFailure.UNREADABLE, missing.reason)

            val invalid = PosixRequestFileSystem.readFile("bad\u0000path")
            assertTrue(invalid is RequestFileRead.Failed)
            assertEquals(RequestReadFailure.INVALID_PATH, invalid.reason)

            val directory = PosixRequestFileSystem.readFile("/")
            assertTrue(directory is RequestFileRead.Failed)
        } finally {
            remove(path)
        }
    }

    @Test
    fun `posix request loader enforces strict UTF-8 on files`() {
        val path = temporaryPath("malformed")
        try {
            writeBytes(path, byteArrayOf(0xC3.toByte(), 0x28.toByte()))
            val loader = HostRequestLoader(PosixRequestFileSystem)
            val malformed = assertFailsWith<CliFailureException> { loader.load(path) }
            assertEquals(ExitCode.USAGE, malformed.exitCode)

            writeBytes(path, "{\"schemaVersion\":1}".encodeToByteArray())
            assertEquals("{\"schemaVersion\":1}", loader.load(path))
        } finally {
            remove(path)
        }
    }

    @Test
    fun `posix editor launcher waits for status and reports missing editors`() {
        val launcher = PosixEditorLauncher()
        val missing =
            assertFailsWith<CliFailureException> {
                launcher.launch("/definitely/missing-editor", emptyList())
            }
        assertEquals(ExitCode.MISSING_ASSET, missing.exitCode)

        val pathMissing =
            assertFailsWith<CliFailureException> {
                launcher.launch("cartouche-definitely-missing-editor", emptyList())
            }
        assertEquals(ExitCode.MISSING_ASSET, pathMissing.exitCode)

        assertEquals(0, launcher.launch("/bin/sh", listOf("-c", "exit 0")))
        assertEquals(EXPECTED_EXIT_STATUS, launcher.launch("/bin/sh", listOf("-c", "exit $EXPECTED_EXIT_STATUS")))
        assertEquals(0, launcher.launch("sh", listOf("-c", "exit 0")))
    }

    private fun temporaryPath(suffix: String): String = "/tmp/cartouche-cli-posix-test-${getpid()}-$suffix"

    private companion object {
        const val EXPECTED_EXIT_STATUS = 7
    }

    private fun writeBytes(
        path: String,
        bytes: ByteArray,
    ) {
        val file = fopen(path, "wb") ?: error("Could not create $path")
        try {
            if (bytes.isNotEmpty()) {
                memScoped {
                    val buffer = allocArray<ByteVar>(bytes.size)
                    bytes.forEachIndexed { index, value -> buffer[index] = value }
                    fwrite(buffer, 1uL, bytes.size.toULong(), file)
                }
            }
        } finally {
            fclose(file)
        }
    }
}
