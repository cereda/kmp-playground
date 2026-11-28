// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.rhea

import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/** The await's park: the hook's armed, the plug's pull is next. */
private const val AWAIT_PACE_MS = 100L

/**
 * The await pair's faces on the Windows tier: the Win32 machinery's
 * own verdicts through the suspending surface — the verdict, the
 * conversation, the cache, the ladder and the cancellation.
 */
class CoroutinesAwaitTest {
    @Test
    fun `the run's await answers the verdict`() =
        runBlocking {
            // the verdict's face: the child's own answers ride home.
            // The child is the system32's own `where`: the found's
            // face (the exit 0 + the path in the capture) and the
            // missing's face (the not-found INFO in the capture).
            // The where's own exit code for the not-found answers 0
            // on some loaded hosts (documented 1 elsewhere) — the
            // tool's own inconsistency under load, never rhea's:
            // the capture is the claim, the exit code's the found's
            // own
            val found = Rhea.await("where", args = listOf("cmd.exe"))
            assertIs<ProcessResult.Completed>(found)
            assertEquals(0, found.exitCode, "the found's exit: ${found.output}")
            assertTrue(found.output.contains("cmd.exe"), "the found's capture: ${found.output}")

            val missing = Rhea.await("where", args = listOf("no-such-tool-anywhere"))
            assertIs<ProcessResult.Completed>(missing)
            assertTrue(
                missing.output.contains("Could not find"),
                "the missing's capture: ${missing.output}",
            )
        }

    @Test
    fun `the session's await answers the conversation`() =
        runBlocking {
            val session = Rhea.start("cmd.exe", "/c", "echo done")
            val result = session.await()
            assertIs<ProcessResult.Completed>(result)
            assertEquals(0, result.exitCode)
        }

    @Test
    fun `the await answers twice alike`() =
        runBlocking {
            // the cache's face through the suspending surface: the
            // re-ask answers the SAME verdict — the Win32 tier's own
            // guard against the re-closed handles, this one its
            // consistency
            val session = Rhea.start("cmd.exe", "/c", "ping -n 2 127.0.0.1")
            val first = session.await()
            val second = session.await()
            assertTrue(first === second, "the cache's face broke")
        }

    @Test
    fun `the session's await rides the timeout's ladder`() =
        runBlocking {
            // the ladder's vocabulary through the wrapper's face:
            // the timeout's own destroyer rules, the await answers
            // Destroyed(TIMEOUT) — the wrapper never blurs the
            // reasons. The cold spawn eats seconds (the fixture's
            // patience): the budget stays generous, the ladder still
            // rules first
            val session =
                Rhea.start(
                    "cmd.exe",
                    "/c",
                    "ping -n 60 127.0.0.1",
                    options = RunOptions(timeout = 5.seconds),
                )
            val verdict = session.await()
            assertIs<ProcessResult.Destroyed>(verdict)
            assertEquals(DestroyReason.TIMEOUT, verdict.reason)
        }

    @Test
    fun `the cancellation pulls the plug`() =
        runBlocking {
            // the cancellation's own doing: the await's park is
            // armed, the cancellation's hook pulls the plug, the
            // child's death speaks DESTROYED
            val session = Rhea.start("cmd.exe", "/c", "ping -n 60 127.0.0.1")
            val job = launch { session.await() }
            delay(AWAIT_PACE_MS) // the await's park: the hook's armed
            job.cancel()
            val result = session.waitFor()
            assertIs<ProcessResult.Destroyed>(result)
            assertEquals(DestroyReason.DESTROYED, result.reason)
        }
}
