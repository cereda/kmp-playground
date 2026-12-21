// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine.internal

/** Masks TeX comments and verbatim regions while retaining source lines. */
internal object EngineSourceMasking {
    /** Returns one masked line for every input line. */
    fun mask(lines: List<String>): List<String> {
        var verbatimEnvironment: String? = null
        return lines.map { line ->
            val inlineMasked =
                if ("\\verb" in line) {
                    INLINE_VERBATIM.replace(line) { match -> " ".repeat(match.value.length) }
                } else {
                    line
                }
            val code = codeBeforeComment(inlineMasked)
            val active = verbatimEnvironment
            if (active != null) {
                if (containsVerbatimEnd(code, active)) {
                    verbatimEnvironment = null
                }
                " ".repeat(line.length)
            } else {
                val begin = if ("\\begin" in code) VERBATIM_BEGIN.find(code) else null
                if (begin == null) {
                    code
                } else {
                    val environment = begin.groupValues[1]
                    if (!containsVerbatimEnd(code, environment, begin.range.last + 1)) {
                        verbatimEnvironment = environment
                    }
                    " ".repeat(line.length)
                }
            }
        }
    }

    private fun containsVerbatimEnd(
        code: String,
        environment: String,
        startIndex: Int = 0,
    ): Boolean {
        var index = startIndex
        while (true) {
            val end = code.indexOf(END_MARKER, index)
            if (end < 0) {
                return false
            }
            if (matchesVerbatimEnd(code, end, environment)) {
                return true
            }
            index = end + END_MARKER.length
        }
    }

    @Suppress("ReturnCount")
    private fun matchesVerbatimEnd(
        code: String,
        end: Int,
        environment: String,
    ): Boolean {
        var cursor = end + END_MARKER.length
        while (cursor < code.length && code[cursor].isWhitespace()) {
            cursor += 1
        }
        if (cursor >= code.length || code[cursor] != '{') {
            return false
        }
        cursor += 1
        if (!code.startsWith(environment, cursor)) {
            return false
        }
        val closing = cursor + environment.length
        return closing < code.length && code[closing] == '}'
    }

    private fun codeBeforeComment(line: String): String {
        var index = 0
        while (index < line.length) {
            if (line[index] == '%') {
                var backslashes = 0
                var previous = index - 1
                while (previous >= 0 && line[previous] == '\\') {
                    backslashes += 1
                    previous -= 1
                }
                if (backslashes % 2 == 0) {
                    return line.substring(0, index).padEnd(line.length, ' ')
                }
            }
            index += 1
        }
        return line
    }
}

private const val END_MARKER = "\\end"
private val VERBATIM_BEGIN =
    Regex(
        "\\\\begin\\s*\\{(verbatim\\*?|Verbatim\\*?|lstlisting|minted|comment)\\}",
    )
private val INLINE_VERBATIM = Regex("\\\\verb\\*?([^A-Za-z]).*?\\1")
