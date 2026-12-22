// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cli

/** Opaque raw-terminal state captured for restoration after a REPL edit. */
internal class ReplRawState(
    internal val handle: Any?,
)

/** Terminal capabilities used by the common REPL line editor. */
internal interface ReplTerminal {
    /** Engages raw input mode, or returns null when raw mode is unavailable. */
    fun enableRawMode(): ReplRawState?

    /** Restores the terminal to the state captured by [enableRawMode]. */
    fun restore(state: ReplRawState)

    /** Reads one input byte, or [REPL_READ_EOF]/[REPL_READ_FAILURE]. */
    fun readByte(): Int

    /** Writes raw bytes to the terminal output. */
    fun write(bytes: ByteArray)

    /** Returns the terminal width in columns, or a sensible fallback. */
    fun width(): Int
}

/** Returns the host terminal for the REPL, or null when input is not a tty. */
internal expect fun platformReplTerminal(): ReplTerminal?

private sealed interface ReplKey {
    data object Enter : ReplKey

    data object Backspace : ReplKey

    data object Delete : ReplKey

    data object Left : ReplKey

    data object Right : ReplKey

    data object Home : ReplKey

    data object End : ReplKey

    data object HistoryPrevious : ReplKey

    data object HistoryNext : ReplKey

    data object KillToEnd : ReplKey

    data object KillToBegin : ReplKey

    data object KillWord : ReplKey

    data object Transpose : ReplKey

    data object Clear : ReplKey

    data object Cancel : ReplKey

    data object Tab : ReplKey

    data object Unknown : ReplKey

    data object EndOfInput : ReplKey

    data object InputFailure : ReplKey

    data class Byte(
        val value: Int,
    ) : ReplKey
}

private sealed interface Utf8Feed {
    data object Incomplete : Utf8Feed

    data object Invalid : Utf8Feed

    data class Text(
        val value: String,
    ) : Utf8Feed
}

private class Utf8Decoder {
    private val pending = mutableListOf<Byte>()

    val hasPending: Boolean
        get() = pending.isNotEmpty()

    fun feed(byte: Int): Utf8Feed {
        pending += byte.toByte()
        val expected = expectedLength(pending[0].toInt() and BYTE_MASK)
        return when {
            expected < 0 -> Utf8Feed.Invalid
            pending.size < expected -> Utf8Feed.Incomplete
            else -> decodePending()
        }
    }

    private fun decodePending(): Utf8Feed =
        try {
            val text = pending.toByteArray().decodeToString(throwOnInvalidSequence = true)
            pending.clear()
            Utf8Feed.Text(text)
        } catch (_: CharacterCodingException) {
            pending.clear()
            Utf8Feed.Invalid
        }

    private fun expectedLength(first: Int): Int =
        when (first) {
            in ASCII_MIN..ASCII_MAX -> 1
            in TWO_BYTE_MIN..TWO_BYTE_MAX -> 2
            in THREE_BYTE_MIN..THREE_BYTE_MAX -> THREE_BYTE_LENGTH
            in FOUR_BYTE_MIN..FOUR_BYTE_MAX -> FOUR_BYTE_LENGTH
            else -> INVALID_LENGTH
        }

    private companion object {
        const val BYTE_MASK = 0xFF
        const val ASCII_MIN = 0x00
        const val ASCII_MAX = 0x7F
        const val TWO_BYTE_MIN = 0xC2
        const val TWO_BYTE_MAX = 0xDF
        const val THREE_BYTE_MIN = 0xE0
        const val THREE_BYTE_MAX = 0xEF
        const val FOUR_BYTE_MIN = 0xF0
        const val FOUR_BYTE_MAX = 0xF4
        const val THREE_BYTE_LENGTH = 3
        const val FOUR_BYTE_LENGTH = 4
        const val INVALID_LENGTH = -1
    }
}

private class ReplEditState(
    private val terminal: ReplTerminal,
    private val prompt: String,
    private val history: List<String>,
    private val recordHistory: (String) -> Unit,
) {
    private val buffer = StringBuilder()
    private val decoder = Utf8Decoder()
    private var position = 0
    private var historyIndex = history.size
    private var savedLine: String? = null

    val hasPendingBytes: Boolean
        get() = decoder.hasPending

    fun readKey(): ReplKey {
        val value = terminal.readByte()
        if (value < 0) {
            return if (value == REPL_READ_FAILURE) ReplKey.InputFailure else ReplKey.EndOfInput
        }
        return when {
            value == CHAR_ESCAPE -> parseEscape()
            value == CHAR_EOF -> if (buffer.isEmpty()) ReplKey.EndOfInput else ReplKey.Delete
            value in CONTROL_KEYS -> CONTROL_KEYS.getValue(value)
            value in PRINTABLE_MIN..PRINTABLE_MAX || value >= NON_ASCII_MIN -> ReplKey.Byte(value)
            else -> ReplKey.Unknown
        }
    }

    fun feedPrintable(value: Int): Utf8Feed {
        val result = decoder.feed(value)
        if (result is Utf8Feed.Text) {
            insert(result.value)
        }
        return result
    }

    fun apply(key: ReplKey) {
        when (key) {
            ReplKey.Left -> moveLeft()
            ReplKey.Right -> moveRight()
            ReplKey.Home -> position = 0
            ReplKey.End -> position = buffer.length
            ReplKey.Backspace -> backspace()
            ReplKey.Delete -> delete()
            ReplKey.KillToEnd -> buffer.deleteRange(position, buffer.length)
            ReplKey.KillToBegin -> killToBegin()
            ReplKey.KillWord -> killWord()
            ReplKey.Transpose -> transpose()
            ReplKey.Cancel -> cancel()
            else -> applyHistoryOrClear(key)
        }
    }

    fun refresh() {
        val width = terminal.width().coerceAtLeast(MINIMUM_WIDTH)
        val rendered = prompt + buffer
        val beforeCursor = prompt + buffer.substring(0, position)
        val (contentRows, _) = displayPosition(rendered, width)
        val (cursorRows, cursorColumn) = displayPosition(beforeCursor, width)
        val out = StringBuilder()
        if (cursorRows > 0) {
            out.append("\u001b[${cursorRows}A")
        }
        out.append('\r')
        out.append("\u001b[0K")
        repeat(contentRows) {
            out.append("\u001b[B")
            out.append("\u001b[0K")
        }
        out.append('\r')
        out.append(prompt)
        out.append(buffer)
        val up = contentRows - cursorRows
        if (up > 0) {
            out.append("\u001b[${up}A")
        }
        out.append('\r')
        if (cursorColumn > 0) {
            out.append("\u001b[${cursorColumn}C")
        }
        if (cursorRows > 0) {
            out.append("\u001b[${cursorRows}B")
        }
        terminal.write(out.toString().encodeToByteArray())
    }

    private fun displayPosition(
        text: String,
        width: Int,
    ): Pair<Int, Int> {
        var row = 0
        var column = 0
        var index = 0
        while (index < text.length) {
            if (text[index] == '\n') {
                row += 1
                column = 0
                index += 1
                continue
            }
            val end = TerminalWidth.nextBoundary(text, index)
            val clusterWidth = TerminalWidth.clusterWidth(text, index, end)
            if (clusterWidth > 0 && column > 0 && column + clusterWidth > width) {
                row += 1
                column = 0
            }
            column += clusterWidth
            while (column >= width) {
                row += 1
                column -= width
            }
            index = end
        }
        return row to column
    }

    fun commit(): ReplRead.Line {
        val line = buffer.toString()
        if (line.isNotEmpty()) {
            recordHistory(line)
        }
        terminal.write("\r\n".encodeToByteArray())
        return ReplRead.Line(line)
    }

    fun clearScreen() {
        terminal.write("\u001b[H\u001b[2J".encodeToByteArray())
    }

    private fun applyHistoryOrClear(key: ReplKey) {
        when (key) {
            ReplKey.HistoryPrevious -> historyPrevious()
            ReplKey.HistoryNext -> historyNext()
            ReplKey.Clear -> clearScreen()
            else -> Unit
        }
    }

    private fun historyPrevious() {
        if (history.isEmpty() || historyIndex == 0) {
            return
        }
        if (historyIndex == history.size) {
            savedLine = buffer.toString()
        }
        historyIndex -= 1
        replaceBuffer(history[historyIndex])
    }

    private fun historyNext() {
        if (historyIndex >= history.size) {
            return
        }
        historyIndex += 1
        val line =
            if (historyIndex == history.size) {
                savedLine.orEmpty()
            } else {
                history[historyIndex]
            }
        replaceBuffer(line)
    }

    private fun replaceBuffer(value: String) {
        buffer.clear()
        buffer.append(value)
        position = buffer.length
    }

    private fun insert(text: String) {
        buffer.insert(position, text)
        position += text.length
    }

    private fun backspace() {
        if (position <= 0) {
            return
        }
        val start = previousBoundary(position)
        buffer.deleteRange(start, position)
        position = start
    }

    private fun delete() {
        if (position >= buffer.length) {
            return
        }
        val end = nextBoundary(position)
        buffer.deleteRange(position, end)
    }

    private fun moveLeft() {
        if (position > 0) {
            position = previousBoundary(position)
        }
    }

    private fun moveRight() {
        if (position < buffer.length) {
            position = nextBoundary(position)
        }
    }

    private fun previousBoundary(index: Int): Int = TerminalWidth.previousBoundary(buffer, index)

    private fun nextBoundary(index: Int): Int = TerminalWidth.nextBoundary(buffer, index)

    private fun killToBegin() {
        buffer.deleteRange(0, position)
        position = 0
    }

    private fun killWord() {
        val start = previousWord(position)
        buffer.deleteRange(start, position)
        position = start
    }

    private fun transpose() {
        val rightStart =
            when {
                position > 0 && position < buffer.length -> position
                position > 0 && position == buffer.length -> previousBoundary(position)
                else -> return
            }
        val leftStart = previousBoundary(rightStart)
        if (leftStart == rightStart) {
            return
        }
        val rightEnd = nextBoundary(rightStart)
        val left = buffer.substring(leftStart, rightStart)
        val right = buffer.substring(rightStart, rightEnd)
        buffer.deleteRange(leftStart, rightEnd)
        buffer.insert(leftStart, right + left)
        position =
            if (rightEnd > position) {
                leftStart + right.length
            } else {
                rightEnd
            }
    }

    private fun cancel() {
        buffer.clear()
        position = 0
    }

    private fun previousWord(start: Int): Int {
        var cursor = start
        while (cursor > 0) {
            val begin = previousBoundary(cursor)
            if (TerminalWidth.isWordCluster(buffer, begin, cursor)) {
                break
            }
            cursor = begin
        }
        while (cursor > 0) {
            val begin = previousBoundary(cursor)
            if (!TerminalWidth.isWordCluster(buffer, begin, cursor)) {
                break
            }
            cursor = begin
        }
        return cursor
    }

    private fun parseEscape(): ReplKey {
        val first = terminal.readByte()
        if (first < 0) {
            return if (first == REPL_READ_FAILURE) ReplKey.InputFailure else ReplKey.EndOfInput
        }
        return when (first) {
            '['.code -> parseControlSequence()
            'O'.code -> parseSingleShift()
            else -> ReplKey.Unknown
        }
    }

    private fun parseSingleShift(): ReplKey {
        val next = terminal.readByte()
        if (next < 0) {
            return if (next == REPL_READ_FAILURE) ReplKey.InputFailure else ReplKey.EndOfInput
        }
        return when (next) {
            'H'.code -> ReplKey.Home
            'F'.code -> ReplKey.End
            else -> ReplKey.Unknown
        }
    }

    private fun parseControlSequence(): ReplKey {
        val parameters = StringBuilder()
        while (true) {
            val next = terminal.readByte()
            if (next < 0) {
                return if (next == REPL_READ_FAILURE) ReplKey.InputFailure else ReplKey.EndOfInput
            }
            if (next.isControlParameter()) {
                parameters.append(next.toChar())
            } else {
                return controlSequenceKey(next, parameters.toString())
            }
        }
    }

    private fun Int.isControlParameter(): Boolean = this in '0'.code..'9'.code || this == ';'.code

    private fun controlSequenceKey(
        next: Int,
        parameters: String,
    ): ReplKey =
        when (next) {
            'A'.code -> ReplKey.HistoryPrevious
            'B'.code -> ReplKey.HistoryNext
            'C'.code -> ReplKey.Right
            'D'.code -> ReplKey.Left
            'H'.code -> ReplKey.Home
            'F'.code -> ReplKey.End
            '~'.code -> tildeKey(parameters.substringBefore(';'))
            else -> ReplKey.Unknown
        }

    private fun tildeKey(parameters: String): ReplKey =
        when (parameters) {
            "1", "7" -> ReplKey.Home
            "3" -> ReplKey.Delete
            "4", "8" -> ReplKey.End
            else -> ReplKey.Unknown
        }

    private companion object {
        const val MINIMUM_WIDTH = 8
        const val CHAR_CR = 13
        const val CHAR_LF = 10
        const val CHAR_BACKSPACE = 8
        const val CHAR_DELETE_ASCII = 127
        const val CHAR_CANCEL = 3
        const val CHAR_EOF = 4
        const val CHAR_ESCAPE = 27
        const val CHAR_TAB = 9
        const val CHAR_CTRL_A = 1
        const val CHAR_CTRL_B = 2
        const val CHAR_CTRL_E = 5
        const val CHAR_CTRL_F = 6
        const val CHAR_CTRL_K = 11
        const val CHAR_CTRL_L = 12
        const val CHAR_CTRL_N = 14
        const val CHAR_CTRL_P = 16
        const val CHAR_CTRL_T = 20
        const val CHAR_CTRL_U = 21
        const val CHAR_CTRL_W = 23
        const val PRINTABLE_MIN = 0x20
        const val PRINTABLE_MAX = 0x7E
        const val NON_ASCII_MIN = 0x80
        val CONTROL_KEYS =
            mapOf(
                CHAR_CR to ReplKey.Enter,
                CHAR_LF to ReplKey.Enter,
                CHAR_BACKSPACE to ReplKey.Backspace,
                CHAR_DELETE_ASCII to ReplKey.Backspace,
                CHAR_CANCEL to ReplKey.Cancel,
                CHAR_TAB to ReplKey.Tab,
                CHAR_CTRL_A to ReplKey.Home,
                CHAR_CTRL_B to ReplKey.Left,
                CHAR_CTRL_E to ReplKey.End,
                CHAR_CTRL_F to ReplKey.Right,
                CHAR_CTRL_K to ReplKey.KillToEnd,
                CHAR_CTRL_L to ReplKey.Clear,
                CHAR_CTRL_N to ReplKey.HistoryNext,
                CHAR_CTRL_P to ReplKey.HistoryPrevious,
                CHAR_CTRL_T to ReplKey.Transpose,
                CHAR_CTRL_U to ReplKey.KillToBegin,
                CHAR_CTRL_W to ReplKey.KillWord,
            )
    }
}

/** In-memory REPL line editing with bounded, draft-preserving history. */
internal class ReplLineEditor(
    private val terminal: ReplTerminal,
    private val historyLimit: Int = DEFAULT_HISTORY_LIMIT,
) {
    private val history = mutableListOf<String>()

    /** Returns a snapshot of recorded history entries. */
    internal fun historyEntries(): List<String> = history.toList()

    /** Edits one line and returns its final read outcome. */
    fun edit(prompt: String): ReplRead {
        val rawState = terminal.enableRawMode() ?: return plainEdit(prompt)
        try {
            return editRaw(prompt)
        } finally {
            terminal.restore(rawState)
        }
    }

    private fun editRaw(prompt: String): ReplRead {
        val state =
            ReplEditState(
                terminal = terminal,
                prompt = prompt,
                history = history,
                recordHistory = ::record,
            )
        state.refresh()
        while (true) {
            val result = handleKey(state)
            if (result != null) {
                return result
            }
        }
    }

    private fun handleKey(state: ReplEditState): ReplRead? {
        val key = state.readKey()
        return when {
            key is ReplKey.Byte -> handleByte(state, key.value)
            state.hasPendingBytes -> ReplRead.MalformedUtf8
            else -> handleNonByte(state, key)
        }
    }

    private fun handleByte(
        state: ReplEditState,
        value: Int,
    ): ReplRead? =
        when (state.feedPrintable(value)) {
            Utf8Feed.Incomplete -> {
                null
            }

            Utf8Feed.Invalid -> {
                ReplRead.MalformedUtf8
            }

            is Utf8Feed.Text -> {
                state.refresh()
                null
            }
        }

    private fun handleNonByte(
        state: ReplEditState,
        key: ReplKey,
    ): ReplRead? =
        when (key) {
            ReplKey.Enter -> {
                state.commit()
            }

            ReplKey.EndOfInput -> {
                ReplRead.End
            }

            ReplKey.InputFailure -> {
                ReplRead.Failure
            }

            else -> {
                state.apply(key)
                state.refresh()
                null
            }
        }

    private fun plainEdit(prompt: String): ReplRead {
        terminal.write(prompt.encodeToByteArray())
        return BufferedLineReplInput { terminal.readByte() }.readLine()
    }

    private fun record(line: String) {
        val recordable =
            line.isNotEmpty() &&
                historyLimit > 0 &&
                (history.isEmpty() || history.last() != line)
        if (!recordable) {
            return
        }
        while (history.size >= historyLimit) {
            history.removeAt(0)
        }
        history.add(line)
    }

    private companion object {
        const val DEFAULT_HISTORY_LIMIT = 100
    }
}
