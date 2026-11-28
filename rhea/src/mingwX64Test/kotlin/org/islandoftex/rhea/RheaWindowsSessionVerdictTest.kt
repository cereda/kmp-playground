// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.rhea

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/**
 * The conversation's verdict: the child's own exit number rides the
 * answer. The handle the session kept must be the child's own — the
 * spawn's arena dies with the spawn, and a handle read from the dead
 * arena is a garbage number (the code would speak zero, or the
 * binary would fault on the freed page).
 */
class RheaWindowsSessionVerdictTest {
    // the child's own number: the exit code's face (42 is the
    // number's own — the zero would be the dead arena's answer)
    @Suppress("MagicNumber")
    private val childExit = 42

    @Test
    fun `the session's exit code speaks the child's own number`() {
        val session = Rhea.start("cmd.exe", "/c", "exit $childExit")
        val result = session.waitFor()
        assertIs<ProcessResult.Completed>(result, "the verdict: ${verdictOf(result)}")
        assertEquals(childExit, result.exitCode, "the verdict: ${verdictOf(result)}")
    }
}
