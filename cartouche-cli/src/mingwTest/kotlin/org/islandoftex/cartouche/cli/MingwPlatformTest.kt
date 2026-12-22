// SPDX-License-Identifier: BSD-3-Clause
@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package org.islandoftex.cartouche.cli

import com.github.ajalt.mordant.platform.MultiplatformSystem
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

class MingwPlatformTest {
    @Test
    fun `mingw raw mode enables virtual terminal modes while preserving other flags`() {
        val input =
            (
                platform.windows.ENABLE_ECHO_INPUT or
                    platform.windows.ENABLE_LINE_INPUT or
                    platform.windows.ENABLE_PROCESSED_INPUT
            ).toUInt() or PRESERVED_FLAG
        assertEquals(PRESERVED_FLAG or VT_INPUT_FLAG, windowsRawInputMode(input))
        assertEquals(PRESERVED_FLAG or VT_OUTPUT_FLAG, windowsVtOutputMode(PRESERVED_FLAG))
    }

    @Test
    fun `mingw request file system reads bytes and reports failures`() {
        val path = temporaryPath("request")
        try {
            writeBytes(path, "{\"schemaVersion\":1}".encodeToByteArray())
            val loaded = MingwRequestFileSystem.readFile(path)
            assertTrue(loaded is RequestFileRead.Bytes)
            assertContentEquals("{\"schemaVersion\":1}".encodeToByteArray(), loaded.value)

            val missing = MingwRequestFileSystem.readFile("$path.missing")
            assertTrue(missing is RequestFileRead.Failed)
            assertEquals(RequestReadFailure.UNREADABLE, missing.reason)

            val invalid = MingwRequestFileSystem.readFile("bad\u0000path")
            assertTrue(invalid is RequestFileRead.Failed)
            assertEquals(RequestReadFailure.INVALID_PATH, invalid.reason)
        } finally {
            remove(path)
        }
    }

    @Test
    fun `mingw editor launcher waits for status and reports missing editors`() {
        val launcher = MingwEditorLauncher()
        val missing =
            assertFailsWith<CliFailureException> {
                launcher.launch("cartouche-definitely-missing-editor", emptyList())
            }
        assertEquals(ExitCode.MISSING_ASSET, missing.exitCode)

        val shell =
            MultiplatformSystem.readEnvironmentVariable("ComSpec")
                ?: "cmd.exe"
        assertEquals(0, launcher.launch(shell, listOf("/c", "exit 0")))
        assertEquals(EXPECTED_EXIT_STATUS, launcher.launch(shell, listOf("/c", "exit $EXPECTED_EXIT_STATUS")))
    }

    private fun temporaryPath(suffix: String): String {
        val temp =
            MultiplatformSystem.readEnvironmentVariable("TEMP")
                ?: MultiplatformSystem.readEnvironmentVariable("TMP")
                ?: "."
        return "$temp\\cartouche-cli-mingw-test-${getpid()}-$suffix"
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

    private companion object {
        const val EXPECTED_EXIT_STATUS = 7
        const val PRESERVED_FLAG = 0x0008u
        const val VT_INPUT_FLAG = 0x0200u
        const val VT_OUTPUT_FLAG = 0x0004u
    }
}
