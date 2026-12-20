// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine.internal

/** Masks TeX comments and verbatim regions while retaining source lines. */
internal object EngineSourceMasking {
    /** Returns one masked line for every input line. */
    fun mask(lines: List<String>): List<String> {
        var verbatimEnvironment: String? = null
        return lines.map { line ->
            val code =
                codeBeforeComment(
                    INLINE_VERBATIM.replace(line) { match -> " ".repeat(match.value.length) },
                )
            val active = verbatimEnvironment
            if (active != null) {
                if (containsVerbatimEnd(code, active)) {
                    verbatimEnvironment = null
                }
                " ".repeat(line.length)
            } else {
                val begin = VERBATIM_BEGIN.find(code)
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
        val pattern = Regex("\\\\end\\s*\\{" + Regex.escape(environment) + "\\}")
        return pattern.find(code, startIndex) != null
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

private val VERBATIM_BEGIN =
    Regex(
        "\\\\begin\\s*\\{(verbatim\\*?|Verbatim\\*?|lstlisting|minted|comment)\\}",
    )
private val INLINE_VERBATIM = Regex("\\\\verb\\*?([^A-Za-z]).*?\\1")
