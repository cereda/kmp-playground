// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cli

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private fun typed(text: String): List<Int> = text.encodeToByteArray().map { byte -> byte.toInt() and 0xFF }

private fun keys(vararg values: Int): List<Int> = values.toList()

private fun enter(): List<Int> = keys(13)

private fun arrowUp(): List<Int> = keys(27, 91, 65)

private fun arrowDown(): List<Int> = keys(27, 91, 66)

private fun arrowLeft(): List<Int> = keys(27, 91, 68)

private fun arrowRight(): List<Int> = keys(27, 91, 67)

internal class FakeReplTerminal(
    input: List<Int>,
    private val columns: Int = 80,
    private val rawAvailable: Boolean = true,
) : ReplTerminal {
    private val inputBytes = input.iterator()
    val written = StringBuilder()
    var rawMode: Boolean = false
        private set
    var rawEngagements: Int = 0
        private set
    var rawRestores: Int = 0
        private set

    override fun enableRawMode(): ReplRawState? {
        if (!rawAvailable) {
            return null
        }
        rawMode = true
        rawEngagements += 1
        return ReplRawState("fake")
    }

    override fun restore(state: ReplRawState) {
        rawMode = false
        rawRestores += 1
    }

    override fun readByte(): Int =
        if (inputBytes.hasNext()) {
            inputBytes.next()
        } else {
            REPL_READ_EOF
        }

    override fun write(bytes: ByteArray) {
        written.append(bytes.decodeToString())
    }

    override fun width(): Int = columns
}

class ReplLineEditorTest {
    @Test
    fun `typing arrows and enter edit and commit a line`() {
        val terminal =
            FakeReplTerminal(
                typed("helo") + arrowLeft() + typed("l") + arrowLeft() + arrowRight() + enter(),
            )
        val editor = ReplLineEditor(terminal)

        assertEquals(ReplRead.Line("hello"), editor.edit(REPL_PROMPT_TEXT))
        assertContains(terminal.written.toString(), REPL_PROMPT_TEXT)
        assertContains(terminal.written.toString(), "hello")
        assertEquals(1, terminal.rawEngagements)
        assertEquals(1, terminal.rawRestores)
        assertFalse(terminal.rawMode)
    }

    @Test
    fun `backspace delete home and end edit around the cursor`() {
        val terminal =
            FakeReplTerminal(
                typed("abxc") +
                    arrowLeft() +
                    keys(127) +
                    keys(27, 91, 51, 126) +
                    keys(1) +
                    typed("!") +
                    keys(5) +
                    typed("?") +
                    enter(),
            )
        val editor = ReplLineEditor(terminal)

        assertEquals(ReplRead.Line("!ab?"), editor.edit("> "))
    }

    @Test
    fun `single shift home and end sequences move the cursor`() {
        val terminal =
            FakeReplTerminal(
                typed("ab") +
                    keys(27, 79, 72) +
                    typed("x") +
                    keys(27, 79, 70) +
                    typed("y") +
                    enter(),
            )

        assertEquals(ReplRead.Line("xaby"), ReplLineEditor(terminal).edit("> "))
    }

    @Test
    fun `history walks with draft preservation and skips duplicates and blanks`() {
        val terminal =
            FakeReplTerminal(
                typed("first") + enter() +
                    enter() +
                    typed("first") + enter() +
                    typed("second") + enter() +
                    typed("draft") + arrowUp() + arrowUp() + arrowDown() + arrowDown() + enter(),
            )
        val editor = ReplLineEditor(terminal)

        assertEquals(ReplRead.Line("first"), editor.edit("> "))
        assertEquals(ReplRead.Line(""), editor.edit("> "))
        assertEquals(ReplRead.Line("first"), editor.edit("> "))
        assertEquals(ReplRead.Line("second"), editor.edit("> "))
        assertEquals(ReplRead.Line("draft"), editor.edit("> "))
        assertEquals(listOf("first", "second", "draft"), editor.historyEntries())
    }

    @Test
    fun `history keeps the last one hundred entries`() {
        val bytes = mutableListOf<Int>()
        repeat(101) { index ->
            bytes += typed("line${index + 1}")
            bytes += enter()
        }
        val editor = ReplLineEditor(FakeReplTerminal(bytes))

        repeat(101) { editor.edit("> ") }

        val history = editor.historyEntries()
        assertEquals(100, history.size)
        assertEquals("line2", history.first())
        assertEquals("line101", history.last())
    }

    @Test
    fun `tab is ignored because the repl has no completion`() {
        val terminal = FakeReplTerminal(typed("prin") + keys(9) + enter())

        assertEquals(ReplRead.Line("prin"), ReplLineEditor(terminal).edit("> "))
    }

    @Test
    fun `ctrl-c cancels the buffer and ctrl-d ends an empty line`() {
        val terminal =
            FakeReplTerminal(
                typed("oops") + keys(3) + typed("ok") + enter() +
                    keys(4),
            )
        val editor = ReplLineEditor(terminal)

        assertEquals(ReplRead.Line("ok"), editor.edit("> "))
        assertEquals(ReplRead.End, editor.edit("> "))
        assertEquals(listOf("ok"), editor.historyEntries())
    }

    @Test
    fun `utf8 input is edited as characters and malformed bytes are rejected`() {
        val valid = FakeReplTerminal(typed("café") + enter())
        assertEquals(ReplRead.Line("café"), ReplLineEditor(valid).edit("> "))

        val malformed = FakeReplTerminal(listOf(0xC3, 0x28) + enter())
        assertEquals(ReplRead.MalformedUtf8, ReplLineEditor(malformed).edit("> "))
        assertFalse(malformed.rawMode)
    }

    @Test
    fun `raw mode restoration happens on input failure`() {
        val terminal = FakeReplTerminal(listOf(REPL_READ_FAILURE))
        val editor = ReplLineEditor(terminal)

        assertEquals(ReplRead.Failure, editor.edit("> "))
        assertFalse(terminal.rawMode)
        assertEquals(1, terminal.rawRestores)
    }

    @Test
    fun `plain fallback writes the prompt and reads buffered input`() {
        val terminal = FakeReplTerminal(typed("plain\r\n"), rawAvailable = false)
        val editor = ReplLineEditor(terminal)

        assertEquals(ReplRead.Line("plain"), editor.edit("> "))
        assertTrue(terminal.written.toString().startsWith("> "))
        assertEquals(0, terminal.rawEngagements)
    }

    @Test
    fun `repl session uses edited input without invoking the prompt callback`() {
        val prompts = mutableListOf<String>()
        var callbackPrompts = 0
        val input =
            object : ReplInput {
                private val reads = ArrayDeque(listOf("meaning one", "exit"))
                override val interactive: Boolean = true
                override val supportsLineEditing: Boolean = true

                override fun readLine(): ReplRead = error("plain read must not be used")

                override fun readEditedLine(prompt: String): ReplRead {
                    prompts += prompt
                    return ReplRead.Line(reads.removeFirst())
                }
            }
        val executed = mutableListOf<String>()
        val outcome =
            ReplSession(
                input = input,
                prompt = { callbackPrompts += 1 },
                executeLine = { line ->
                    executed += line
                    0
                },
            ).run()

        assertEquals(ReplOutcome.Completed(0), outcome)
        assertEquals(listOf(REPL_PROMPT_TEXT, REPL_PROMPT_TEXT), prompts)
        assertEquals(0, callbackPrompts)
        assertEquals(listOf("meaning one"), executed)
    }
}
