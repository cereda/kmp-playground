// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.rhea

import java.io.File
import java.util.concurrent.CountDownLatch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * The tiers' portable smoke: the working directory, the environment,
 * the sink's attributions, the pumped stdin, and the timeout's
 * destroy escalation — the faces the consumers asked for, carried
 * by the tier's own child.
 */
class RheaTiersPortableSmokeTest {
    @Test
    fun `the working directory is the child's pwd`() {
        // the platform's own temporary directory: the host's /tmp is
        // the POSIX hosts' spelling, the Windows' own is its own.
        // The canonical spelling is the one handed to the child, so
        // the two sides speak the same string (the Windows' short
        // names and its case folding included)
        val directory = File(System.getProperty("java.io.tmpdir")).canonicalPath
        val result =
            runChild(
                "pwd",
                options = RunOptions(directory = directory),
            )
        assertIs<ProcessResult.Completed>(result)
        // the physical canon: the child's getcwd resolves symlinks
        // (the macOS /tmp -> /private/tmp's face)
        assertEquals(directory, result.output.trimEnd())
    }

    @Test
    fun `the environment overrides ride the inherited one`() {
        val result =
            runChild(
                "env",
                "RHEA_PROBE",
                options = RunOptions(environment = mapOf("RHEA_PROBE" to "injected")),
            )
        assertIs<ProcessResult.Completed>(result)
        assertEquals("injected", result.output.trimEnd())
    }

    @Test
    fun `the sink hears the lines with their attributions`() {
        val heard = mutableListOf<Pair<String, Stream>>()
        val result =
            runChild(
                "both",
                "answered",
                "complained",
                options = RunOptions(sink = { line, stream -> heard.add(line to stream) }),
            )
        assertIs<ProcessResult.Completed>(result)
        // the attribution's the contract: the cross-stream arrival
        // order is the drains' whim (the MERGED capture's job to
        // settle), so the expectation speaks the set
        assertEquals(
            setOf("answered" to Stream.OUT, "complained" to Stream.ERR),
            heard.toSet(),
        )
    }

    @Test
    fun `the merged capture's sink speaks unknown`() {
        val heard = mutableListOf<Stream>()
        runChild(
            "out",
            "hello",
            options =
                RunOptions(
                    capture = CaptureMode.MERGED,
                    sink = { _, stream -> heard.add(stream) },
                ),
        )
        assertEquals(listOf(Stream.UNKNOWN), heard)
    }

    @Test
    fun `the pumped stdin feeds the child`() {
        val result =
            runChild(
                "cat",
                options = RunOptions(stdin = Stdin.From("fed by rhea\n".encodeToByteArray())),
            )
        assertIs<ProcessResult.Completed>(result)
        assertEquals("fed by rhea", result.output)
    }

    @Test
    fun `the timeout destroys the child and speaks Destroyed`() {
        val result =
            runChild(
                "sleep",
                "30000",
                options = RunOptions(timeout = 500.milliseconds),
            )
        assertIs<ProcessResult.Destroyed>(result)
        assertEquals(DestroyReason.TIMEOUT, result.reason)
    }

    @Test
    fun `the destroyed child's partial capture survives`() {
        // the evidence's own face: the child's story lands (the
        // sink's ear hears the line), and only then does the
        // boundary pull the plug — the capture so far survives the
        // kill. The child's own JVM start is no race here: the
        // proof waits for the story, not for a clock.
        val arrived = CountDownLatch(1)
        val session =
            startChild(
                "say",
                "the story",
                "30000",
                options =
                    RunOptions(
                        sink = { line, _ -> if (line.contains("the story")) arrived.countDown() },
                    ),
            )
        assertTrue(awaitEvidence(arrived), "the story never arrived")
        session.destroy()
        val result = session.waitFor()
        assertIs<ProcessResult.Destroyed>(result)
        assertTrue(result.output.contains("the story"))
    }

    @Test
    fun `a refused directory is the boundary's failure`() {
        // the JVM's face: the builder refuses the spawn itself —
        // the exception's the answer
        assertFailsWith<ProcessException> {
            runChild(
                "out",
                "never",
                options = RunOptions(directory = "/no/such/directory/anywhere"),
            )
        }
    }

    @Test
    fun `the fast child outruns the watchdog and speaks Completed`() {
        val result =
            runChild(
                "out",
                "quick",
                options = RunOptions(timeout = 5.seconds),
            )
        // the watchdog's patient face: the timeout's a ceiling, not
        // a verdict — the child that finishes inside it is never
        // touched
        assertIs<ProcessResult.Completed>(result)
        assertEquals("quick", result.output)
    }

    @Test
    fun `the grace's expiry speaks the forcible kill`() {
        val result =
            runStubborn(
                options = RunOptions(timeout = 300.milliseconds),
            )
        // the escalation ladder's last rung: the child that outlives
        // the graceful kill meets the forceful one — nothing was
        // ever said
        assertIs<ProcessResult.Destroyed>(result)
        assertEquals(DestroyReason.TIMEOUT, result.reason)
        assertTrue(result.output.isEmpty())
    }

    @Test
    fun `the merged capture without a sink answers the combined`() {
        val result =
            runChild(
                "out",
                "merged",
                options = RunOptions(capture = CaptureMode.MERGED),
            )
        assertIs<ProcessResult.Completed>(result)
        assertEquals("merged", result.output)
    }

    @Test
    fun `the console face hands the streams to the parent and captures nothing`() {
        // the builder's INHERIT redirects: the streams ride the
        // parent's own handles, the capture side answers nothing
        val result =
            runChild(
                "out",
                "visible",
                options = RunOptions(capture = CaptureMode.NONE),
            )
        assertIs<ProcessResult.Completed>(result)
        assertEquals(0, result.exitCode)
        assertEquals("", result.output)
        assertNull(result.stdout)
        assertNull(result.stderr)
    }

    @Test
    fun `the console face accepts a pumped stdin beside the raw streams`() {
        val result =
            runChild(
                "cat",
                options =
                    RunOptions(
                        capture = CaptureMode.NONE,
                        stdin = Stdin.From("mixed\n".encodeToByteArray()),
                    ),
            )
        assertIs<ProcessResult.Completed>(result)
        assertEquals(0, result.exitCode)
        assertEquals("", result.output)
    }

    @Test
    fun `the byte sink hears the newline-less prompt while the child lives`() {
        // the byte face's law: the prompt rides no newline, so the
        // line split never speaks it while the child runs; the raw
        // chunks answer the moment the child's write lands
        val arrived = CountDownLatch(1)
        val heard = StringBuilder()
        val session =
            startChild(
                "prompt",
                "question> ",
                options =
                    RunOptions(
                        byteSink = { chunk, _ ->
                            synchronized(heard) {
                                heard.append(chunk.decodeToString())
                                if (heard.contains("question> ")) arrived.countDown()
                            }
                        },
                    ),
            )
        assertTrue(awaitEvidence(arrived), "the prompt never arrived")
        session.destroy()
        assertIs<ProcessResult.Destroyed>(session.waitFor())
    }

    @Test
    fun `the byte sink's attribution is the pipe's own`() {
        val attributed = mutableSetOf<Stream>()
        runChild(
            "out",
            "one",
            options =
                RunOptions(
                    byteSink = { _, stream -> attributed.add(stream) },
                ),
        )
        assertEquals(setOf(Stream.OUT), attributed)
    }
}
