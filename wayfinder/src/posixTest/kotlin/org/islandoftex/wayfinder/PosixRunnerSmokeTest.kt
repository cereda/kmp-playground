// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.wayfinder

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * The POSIX runner's smoke: real processes, real pipes — the words
 * reach the kernel as argv (the multi-space word survives whole),
 * and the missing command speaks the JVM actual's exception.
 */
class PosixRunnerSmokeTest {
    @Test
    fun `a wordy argv survives the exec`() {
        val output =
            DefaultProcessRunner.getCommandOutput(
                listOf("/bin/echo", "one word", "  spaced  "),
            )
        assertEquals(listOf("one word   spaced  "), output)
    }

    @Test
    fun `multi-line output reads to the end`() {
        // the multi-line word needs no flag: the newlines ride the
        // word itself, and every echo prints them as they are — the
        // ancient BSD one included (macOS's echo has no -e, and the
        // flag would ride the answer as a word of its own)
        val output =
            DefaultProcessRunner.getCommandOutput(
                listOf("/bin/echo", "alpha\nbeta\ngamma"),
            )
        assertEquals(listOf("alpha", "beta", "gamma"), output)
    }

    @Test
    fun `a missing command is a boundary failure`() {
        assertFailsWith<ProcessException> {
            DefaultProcessRunner.getCommandOutput(
                listOf("/no/such/command/anywhere"),
            )
        }
    }
}
