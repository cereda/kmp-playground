// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cli

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private fun testTyped(text: String): List<Int> = text.encodeToByteArray().map { byte -> byte.toInt() and 0xFF }

private fun testKeys(vararg values: Int): List<Int> = values.toList()

private fun testEnter(): List<Int> = testKeys(13)

private fun testArrowLeft(): List<Int> = testKeys(27, 91, 68)

class ReplLineEditorControlTest {
    @Test
    fun `kill controls remove text around the cursor`() {
        val terminal =
            FakeReplTerminal(
                testTyped("abc") + testKeys(1, 11) + testEnter() +
                    testTyped("abc") + testArrowLeft() + testKeys(21) + testEnter() +
                    testTyped("hello   ") + testKeys(23) + testEnter() +
                    testKeys(21, 23) + testEnter() +
                    testTyped("a") + testKeys(1, 21) + testEnter(),
            )
        val editor = ReplLineEditor(terminal)

        assertEquals(ReplRead.Line(""), editor.edit("> "))
        assertEquals(ReplRead.Line("c"), editor.edit("> "))
        assertEquals(ReplRead.Line(""), editor.edit("> "))
        assertEquals(ReplRead.Line(""), editor.edit("> "))
        assertEquals(ReplRead.Line("a"), editor.edit("> "))
    }

    @Test
    fun `transpose swaps characters in the middle and at the end`() {
        val terminal =
            FakeReplTerminal(
                testTyped("abc") + testArrowLeft() + testKeys(20) + testEnter() +
                    testTyped("ab") + testKeys(20) + testEnter() +
                    testKeys(20) + testEnter(),
            )
        val editor = ReplLineEditor(terminal)

        assertEquals(ReplRead.Line("acb"), editor.edit("> "))
        assertEquals(ReplRead.Line("ba"), editor.edit("> "))
        assertEquals(ReplRead.Line(""), editor.edit("> "))
    }

    @Test
    fun `ctrl-p and ctrl-n navigate history and stop at boundaries`() {
        val terminal =
            FakeReplTerminal(
                testKeys(27, 91, 65, 27, 91, 66) + testTyped("a") + testEnter() +
                    testTyped("one") + testEnter() +
                    testTyped("two") + testEnter() +
                    testKeys(16, 16, 16, 14, 14, 14) + testEnter(),
            )
        val editor = ReplLineEditor(terminal)

        assertEquals(ReplRead.Line("a"), editor.edit("> "))
        assertEquals(ReplRead.Line("one"), editor.edit("> "))
        assertEquals(ReplRead.Line("two"), editor.edit("> "))
        assertEquals(ReplRead.Line(""), editor.edit("> "))
        assertEquals(listOf("a", "one", "two"), editor.historyEntries())
    }

    @Test
    fun `ctrl-l clears the screen and repaints`() {
        val terminal = FakeReplTerminal(testTyped("x") + testKeys(12) + testEnter())

        assertEquals(ReplRead.Line("x"), ReplLineEditor(terminal).edit("> "))
        assertContains(terminal.written.toString(), "\u001b[H\u001b[2J")
    }

    @Test
    fun `ctrl-d deletes at the cursor and eof ends the line`() {
        val deleting = FakeReplTerminal(testTyped("ab") + testArrowLeft() + testKeys(4) + testEnter())
        assertEquals(ReplRead.Line("a"), ReplLineEditor(deleting).edit("> "))

        val partial = FakeReplTerminal(testTyped("partial"))
        assertEquals(ReplRead.End, ReplLineEditor(partial).edit("> "))
        assertFalse(partial.rawMode)
    }

    @Test
    fun `escape sequences handle cursor keys and unknown forms`() {
        val terminal =
            FakeReplTerminal(
                testKeys(27, 91, 72) +
                    testTyped("a") +
                    testKeys(27, 91, 70) +
                    testTyped("b") +
                    testKeys(27, 91, 55, 126) +
                    testTyped("c") +
                    testKeys(27, 91, 56, 126) +
                    testTyped("d") +
                    testKeys(27, 91, 49, 126) +
                    testTyped("e") +
                    testKeys(27, 91, 52, 126) +
                    testTyped("f") +
                    testKeys(27, 120) +
                    testKeys(27, 91, 90) +
                    testKeys(27, 79, 88) +
                    testKeys(27, 91, 57, 126) +
                    testKeys(27, 91, 49, 59, 53, 67) +
                    testEnter(),
            )

        assertEquals(ReplRead.Line("ecabdf"), ReplLineEditor(terminal).edit("> "))
    }

    @Test
    fun `truncated escape sequences map to end or failure`() {
        assertEquals(ReplRead.End, ReplLineEditor(FakeReplTerminal(testKeys(27))).edit("> "))
        assertEquals(
            ReplRead.Failure,
            ReplLineEditor(FakeReplTerminal(testKeys(27, REPL_READ_FAILURE))).edit("> "),
        )
        assertEquals(ReplRead.End, ReplLineEditor(FakeReplTerminal(testKeys(27, 79))).edit("> "))
        assertEquals(
            ReplRead.Failure,
            ReplLineEditor(FakeReplTerminal(testKeys(27, 79, REPL_READ_FAILURE))).edit("> "),
        )
        assertEquals(ReplRead.End, ReplLineEditor(FakeReplTerminal(testKeys(27, 91))).edit("> "))
        assertEquals(
            ReplRead.Failure,
            ReplLineEditor(FakeReplTerminal(testKeys(27, 91, REPL_READ_FAILURE))).edit("> "),
        )
    }

    @Test
    fun `unicode display widths position the cursor in terminal columns`() {
        val wide = FakeReplTerminal(testTyped("漢") + testEnter(), columns = 10)
        assertEquals(ReplRead.Line("漢"), ReplLineEditor(wide).edit("> "))
        assertContains(wide.written.toString(), "\u001b[4C")

        val combining = FakeReplTerminal(testTyped("e\u0301") + testEnter(), columns = 10)
        assertEquals(ReplRead.Line("e\u0301"), ReplLineEditor(combining).edit("> "))
        assertContains(combining.written.toString(), "\u001b[3C")

        val wrapped = FakeReplTerminal(testTyped("漢字漢") + testEnter(), columns = 8)
        assertEquals(ReplRead.Line("漢字漢"), ReplLineEditor(wrapped).edit("> "))
        assertContains(wrapped.written.toString(), "\u001b[1A")
        assertContains(wrapped.written.toString(), "\u001b[1B")

        val wrappedCursor = FakeReplTerminal(testTyped("漢字漢a") + testEnter(), columns = 8)
        assertEquals(ReplRead.Line("漢字漢a"), ReplLineEditor(wrappedCursor).edit("> "))
        assertContains(wrappedCursor.written.toString(), "\u001b[1A")
        assertContains(wrappedCursor.written.toString(), "\u001b[1C")
        assertContains(wrappedCursor.written.toString(), "\u001b[1B")
    }

    @Test
    fun `wrapped lines repaint and reposition the cursor`() {
        val wrapped =
            FakeReplTerminal(
                testTyped("abcdefghijkl") + testKeys(1, 5) + testEnter(),
                columns = 8,
            )
        assertEquals(ReplRead.Line("abcdefghijkl"), ReplLineEditor(wrapped).edit("> "))
        val output = wrapped.written.toString()
        assertContains(output, "\u001b[1A")
        assertContains(output, "\u001b[1B")
        assertContains(output, "\u001b[0K")

        val exactColumn =
            FakeReplTerminal(
                testTyped("abcdef") + testEnter(),
                columns = 8,
            )
        assertEquals(ReplRead.Line("abcdef"), ReplLineEditor(exactColumn).edit("> "))
    }

    @Test
    fun `utf8 multibyte text edits by character and invalid bytes fail`() {
        val multibyte =
            FakeReplTerminal(
                testTyped("€😀") + testArrowLeft() + testKeys(27, 91, 67) + testEnter(),
            )
        assertEquals(ReplRead.Line("€😀"), ReplLineEditor(multibyte).edit("> "))

        val surrogate =
            FakeReplTerminal(
                testTyped("a😀") + testArrowLeft() + testKeys(127) + testEnter(),
            )
        assertEquals(ReplRead.Line("😀"), ReplLineEditor(surrogate).edit("> "))

        val combining =
            FakeReplTerminal(
                testTyped("e\u0301x") +
                    testArrowLeft() +
                    testKeys(127) +
                    testEnter(),
            )
        assertEquals(ReplRead.Line("x"), ReplLineEditor(combining).edit("> "))

        val transposeEmoji =
            FakeReplTerminal(
                testTyped("a😀") + testKeys(20) + testEnter(),
            )
        assertEquals(ReplRead.Line("😀a"), ReplLineEditor(transposeEmoji).edit("> "))

        val transposeCombining =
            FakeReplTerminal(
                testTyped("e\u0301x") + testKeys(20) + testEnter(),
            )
        assertEquals(ReplRead.Line("xe\u0301"), ReplLineEditor(transposeCombining).edit("> "))

        val killCombining =
            FakeReplTerminal(
                testTyped("cafe\u0301") + testKeys(23) + testEnter(),
            )
        assertEquals(ReplRead.Line(""), ReplLineEditor(killCombining).edit("> "))

        val killAstralWord =
            FakeReplTerminal(
                testTyped("a𐐀") + testKeys(23) + testEnter(),
            )
        assertEquals(ReplRead.Line(""), ReplLineEditor(killAstralWord).edit("> "))

        listOf(
            listOf(0x80),
            listOf(0xFF),
            listOf(0xE0, 0x80, 0x80),
            listOf(0xE2, 0x82, 13),
            listOf(0xC3, 27, 91, 68),
        ).forEach { bytes ->
            val editor = ReplLineEditor(FakeReplTerminal(bytes))
            assertEquals(ReplRead.MalformedUtf8, editor.edit("> "), "bytes=$bytes")
        }
    }

    @Test
    fun `no-op controls keep an empty line unchanged`() {
        val terminal =
            FakeReplTerminal(
                testArrowLeft() + testKeys(27, 91, 67, 127, 7) + testEnter(),
            )

        assertEquals(ReplRead.Line(""), ReplLineEditor(terminal).edit("> "))
    }

    @Test
    fun `zero history limit records nothing`() {
        val editor = ReplLineEditor(FakeReplTerminal(testTyped("abc") + testEnter()), historyLimit = 0)

        assertEquals(ReplRead.Line("abc"), editor.edit("> "))
        assertTrue(editor.historyEntries().isEmpty())
    }

    @Test
    fun `repl input defaults delegate to the plain reader`() {
        val input =
            object : ReplInput {
                override fun readLine(): ReplRead = ReplRead.Line("plain")
            }

        assertFalse(input.interactive)
        assertFalse(input.supportsLineEditing)
        assertEquals(ReplRead.Line("plain"), input.readEditedLine("> "))
        assertEquals(
            ReplRead.Line("plain"),
            LazyReplInput { input }.readEditedLine("> "),
        )
        assertFalse(LazyReplInput { input }.supportsLineEditing)
    }
}
