// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine.internal

import platform.posix.getpid
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EngineFileSystemPosixTest {
    @Test
    fun `large utf8 text round-trips through the native file system`() {
        val path = temporaryPath("large")
        val fileSystem = defaultEngineFileSystem()
        try {
            val content =
                buildString {
                    repeat(ENTRY_COUNT) { index ->
                        append("\\newcommand{\\entry$index}{value αβγ ✓}\n")
                    }
                }
            assertTrue(content.encodeToByteArray().size > MINIMUM_FILE_BYTES)
            assertTrue(fileSystem.writeText(path, content))
            assertEquals(content, fileSystem.readText(path))
            assertTrue(fileSystem.writeText(path, "short"))
            assertEquals("short", fileSystem.readText(path))
        } finally {
            fileSystem.delete(path)
        }
    }

    @Test
    fun `empty text and missing paths behave like the host contract`() {
        val path = temporaryPath("empty")
        val missing = temporaryPath("missing-directory") + "/file.txt"
        val fileSystem = defaultEngineFileSystem()
        try {
            assertTrue(fileSystem.writeText(path, ""))
            assertEquals("", fileSystem.readText(path))
            assertNull(fileSystem.readText(missing))
            assertFalse(fileSystem.writeText(missing, "content"))
            assertFalse(fileSystem.delete(missing))
        } finally {
            fileSystem.delete(path)
        }
    }

    private fun temporaryPath(suffix: String): String = "/tmp/cartouche-engine-posix-test-${getpid()}-$suffix"

    private companion object {
        const val ENTRY_COUNT = 2_000
        const val MINIMUM_FILE_BYTES = 65_536
    }
}
