// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.wayfinder

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * The Win32 runner's smoke: a real CreateProcessW child, the pipe
 * read to EOF, and the missing command's failure surfacing as the
 * boundary's exception. `hostname` is the one exe every Windows
 * box ships.
 */
class WindowsRunnerSmokeTest {
    @Test
    fun `a child runs and its output reads whole`() {
        val output =
            DefaultProcessRunner.getCommandOutput(
                listOf("cmd.exe", "/c", "echo hello wayfinder"),
            )
        assertTrue(output.first().contains("hello"), "the echo's answer: $output")
    }

    @Test
    fun `a wordy argv quotes through`() {
        val output =
            DefaultProcessRunner.getCommandOutput(
                listOf("cmd.exe", "/c", "echo", "one word"),
            )
        assertTrue(output.first().contains("one word"), "the echo's answer: $output")
    }

    @Test
    fun `a missing command is a boundary failure`() {
        assertFailsWith<ProcessException> {
            DefaultProcessRunner.getCommandOutput(
                listOf("C:/no/such/command/anywhere.exe"),
            )
        }
    }

    @Test
    fun `the machine name answers in one line`() {
        val output = DefaultProcessRunner.getCommandOutput(listOf("hostname"))
        assertEquals(1, output.size)
        assertTrue(output.first().isNotBlank())
    }
}
