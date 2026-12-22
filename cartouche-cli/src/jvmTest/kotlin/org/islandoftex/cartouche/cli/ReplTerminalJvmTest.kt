// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cli

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReplTerminalJvmTest {
    @Test
    fun `raw mode saves and restores stty state`() {
        val commands = mutableListOf<String>()
        val terminal =
            JvmReplTerminal(
                stty = { command ->
                    commands += command
                    when (command) {
                        "-g" -> "saved-state"
                        "raw -echo" -> ""
                        else -> null
                    }
                },
            )

        val state = assertNotNull(terminal.enableRawMode())
        assertEquals("saved-state", state.handle)
        assertEquals(listOf("-g", "raw -echo"), commands)

        terminal.restore(state)
        assertEquals(listOf("-g", "raw -echo", "saved-state"), commands)

        terminal.restore(ReplRawState(42))
        assertEquals(listOf("-g", "raw -echo", "saved-state"), commands)
    }

    @Test
    fun `raw mode reports unavailable states`() {
        val emptySaved = JvmReplTerminal(stty = { command -> if (command == "-g") "" else null })
        assertNull(emptySaved.enableRawMode())

        val missingSaved = JvmReplTerminal(stty = { null })
        assertNull(missingSaved.enableRawMode())

        val rawFailure =
            JvmReplTerminal(
                stty = { command ->
                    when (command) {
                        "-g" -> "saved"
                        else -> null
                    }
                },
            )
        assertNull(rawFailure.enableRawMode())
    }

    @Test
    fun `terminal reads bytes and maps end and failure`() {
        assertEquals(200, JvmReplTerminal(input = { 200 }).readByte())
        assertEquals(REPL_READ_EOF, JvmReplTerminal(input = { -1 }).readByte())
        assertEquals(
            REPL_READ_FAILURE,
            JvmReplTerminal(input = { throw IOException("closed") }).readByte(),
        )
    }

    @Test
    fun `terminal writes bytes and ignores write failures`() {
        val written = ByteArrayOutputStream()
        val terminal = JvmReplTerminal(writeBytes = { bytes -> written.write(bytes) })
        terminal.write("hello".encodeToByteArray())
        assertEquals("hello", written.toString())

        val failing = JvmReplTerminal(writeBytes = { throw IOException("closed") })
        failing.write("ignored".encodeToByteArray())
    }

    @Test
    fun `terminal width parses stty width output`() {
        var response: String? = "24 120"
        val terminal = JvmReplTerminal(stty = { response })

        assertEquals(120, terminal.width())
        response = "24"
        assertEquals(80, terminal.width())
        response = "24 unknown"
        assertEquals(80, terminal.width())
        response = "24 0"
        assertEquals(80, terminal.width())
        response = "24 -3"
        assertEquals(80, terminal.width())
        response = null
        assertEquals(80, terminal.width())
    }

    @Test
    fun `stty runner handles success nonzero exit timeout and exceptions`() {
        val success =
            runJvmStty("size") { command ->
                assertEquals("stty size < /dev/tty 2>/dev/null", command)
                FakeSttyProcess("24 80\n", exitCode = 0)
            }
        assertEquals("24 80", success)

        val failed =
            runJvmStty("bad") { FakeSttyProcess("", exitCode = 1) }
        assertNull(failed)

        var hung: FakeSttyProcess? = null
        val timedOut =
            runJvmStty("hang") {
                FakeSttyProcess("", exitCode = 0, timeout = true).also { process -> hung = process }
            }
        assertNull(timedOut)
        assertTrue(hung?.destroyed == true)

        assertNull(runJvmStty("x") { throw IOException("missing shell") })
        assertNull(runJvmStty("x") { throw InterruptedException("interrupted") })
        assertTrue(Thread.interrupted())
    }

    @Test
    fun `terminal selection follows interactivity`() {
        val terminal = JvmReplTerminal(stty = { null })
        assertNull(selectJvmReplTerminal(false, terminal))
        assertNotNull(selectJvmReplTerminal(true, terminal))
        assertTrue(platformReplTerminal() == null || platformReplTerminal() is ReplTerminal)
    }

    private class FakeSttyProcess(
        private val output: String,
        private val exitCode: Int,
        private val timeout: Boolean = false,
    ) : Process() {
        var destroyed: Boolean = false
            private set

        override fun getOutputStream(): OutputStream = ByteArrayOutputStream()

        override fun getInputStream(): InputStream = ByteArrayInputStream(output.encodeToByteArray())

        override fun getErrorStream(): InputStream = ByteArrayInputStream(ByteArray(0))

        override fun waitFor(): Int = exitCode

        override fun waitFor(
            timeout: Long,
            unit: TimeUnit,
        ): Boolean = !this.timeout

        override fun exitValue(): Int = exitCode

        override fun destroy() = Unit

        override fun destroyForcibly(): Process {
            destroyed = true
            return this
        }
    }
}
