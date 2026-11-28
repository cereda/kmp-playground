// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.rhea

import platform.windows.Sleep
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.time.Duration.Companion.seconds

/** The watchdog's patience: the timeout the first child outlives. */
private const val WATCHDOG_PACE_MS = 1500u

/**
 * The watchdog's own face on the Windows tier: the timeout's
 * patience outlives the child's own exit — the watchdog's thread
 * still sleeps when the driver's hand closes the process handle.
 * The stale number's face (a closed handle's value recycled onto
 * the *next* session's live child) would let the watchdog's kill
 * land on an innocent process — the proof spawns the next session
 * inside the patience's window and watches it live.
 */
class RheaWindowsWatchdogTest {
    @Test
    fun `the timeout's watchdog never kills the next session's child`() {
        // the first child answers at once; its timeout's watchdog
        // still sleeps — the driver's hand closes the process
        // handle, and the recycled number's face would land on the
        // next session's child
        val first =
            Rhea.start(
                "cmd.exe",
                "/c",
                "echo done",
                options = RunOptions(timeout = WATCHDOG_PACE_MS.toLong().seconds),
            )
        assertIs<ProcessResult.Completed>(first.waitFor(), "the first child's verdict")

        // the next child, alive inside the patience's window
        val second = Rhea.start("cmd.exe", "/c", "ping -n 10 127.0.0.1")
        Sleep(WATCHDOG_PACE_MS + 500u)

        // the child's own verdict: the destroyer's hand speaks (the
        // stale watchdog's kill would have answered Completed with
        // the kill's own exit code instead)
        second.destroy()
        val verdict = second.waitFor()
        assertIs<ProcessResult.Destroyed>(verdict, "the second child's verdict: ${verdictOf(verdict)}")
    }
}
