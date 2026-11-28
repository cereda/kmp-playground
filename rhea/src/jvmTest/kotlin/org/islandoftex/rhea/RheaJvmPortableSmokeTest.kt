// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.rhea

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * The JVM runner's portable smoke: the same faces the shell's smoke
 * speaks, but with the tier's own child — the host's tools never
 * enter the proofs, so every host answers them alike.
 */
class RheaJvmPortableSmokeTest {
    @Test
    fun `a child runs and its verdict carries the exit code`() {
        val result = runChild("out", "hello rhea")
        assertIs<ProcessResult.Completed>(result)
        assertEquals(0, result.exitCode)
        assertEquals("hello rhea", result.output)
    }

    @Test
    fun `the separate capture attributes the streams`() {
        val result =
            runChild(
                "both",
                "answered",
                "complained",
                options = RunOptions(capture = CaptureMode.SEPARATE),
            )
        assertIs<ProcessResult.Completed>(result)
        assertEquals("answered", result.stdout?.trimEnd())
        assertEquals("complained", result.stderr?.trimEnd())
    }

    @Test
    fun `the merged capture keeps the tool's own interleaving`() {
        val result =
            runChild(
                "mixed",
                options = RunOptions(capture = CaptureMode.MERGED),
            )
        assertIs<ProcessResult.Completed>(result)
        assertEquals("one\ntwo\nthree", result.output)
        // the attribution's price: the fields answer null
        assertEquals(null, result.stdout)
        assertEquals(null, result.stderr)
    }

    @Test
    fun `a non-zero exit is an answer, not a failure`() {
        val result = runChild("exit", "3", "the story")
        assertIs<ProcessResult.Completed>(result)
        assertEquals(3, result.exitCode)
        assertTrue(result.output.contains("the story"))
    }

    @Test
    fun `a missing command is the boundary's failure`() {
        val exception =
            assertFailsWith<ProcessException> {
                Rhea.run("/no/such/command/anywhere")
            }
        assertTrue(exception.message!!.contains("could not"))
    }

    @Test
    fun `the closed stdin isolates the child`() {
        // a tool that reads its stdin sees the immediate end of
        // stream: the child answers nothing and exits
        val result =
            runChild(
                "cat",
                options = RunOptions(stdin = Stdin.Closed),
            )
        assertIs<ProcessResult.Completed>(result)
        assertEquals(0, result.exitCode)
        assertEquals("", result.output)
    }

    @Test
    fun `a blank executable is the caller's failure`() {
        assertFailsWith<ProcessException> {
            Rhea.run("  ")
        }
    }
}
