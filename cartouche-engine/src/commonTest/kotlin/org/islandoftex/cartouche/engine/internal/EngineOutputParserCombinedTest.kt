// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine.internal

import org.islandoftex.cartouche.ControlSequence
import org.islandoftex.cartouche.ProcessResult
import org.islandoftex.cartouche.Query
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class EngineOutputParserCombinedTest {
    @Test
    fun `a combined value answer parses meaning and value frames`() {
        val protocol = EngineProtocolSession("combined")
        val result =
            parseValue(
                protocol = protocol,
                output =
                    listOf(
                        protocol.meaningBegin,
                        protocol.meaningPayload + "\\dimen124",
                        protocol.meaningEnd,
                        protocol.valueBegin,
                        protocol.valuePayload + "345.0pt",
                        protocol.valueEnd,
                        protocol.done,
                    ),
            )

        assertEquals("\\dimen124", result.meaning)
        assertEquals("345.0pt", result.value)
        assertFalse(result.answerAbsent)
        assertNull(result.malformed)
    }

    @Test
    fun `a combined value answer may omit the guarded value frame`() {
        val protocol = EngineProtocolSession("combined-no-value")
        val result =
            parseValue(
                protocol = protocol,
                output =
                    listOf(
                        protocol.meaningBegin,
                        protocol.meaningPayload + "macro:->body",
                        protocol.meaningEnd,
                        protocol.done,
                    ),
            )

        assertEquals("macro:->body", result.meaning)
        assertNull(result.value)
        assertFalse(result.answerAbsent)
        assertNull(result.malformed)
    }

    @Test
    fun `a combined value frame without meaning is malformed`() {
        val protocol = EngineProtocolSession("combined-orphan-value")
        val result =
            parseValue(
                protocol = protocol,
                output =
                    listOf(
                        protocol.valueBegin,
                        protocol.valuePayload + "345.0pt",
                        protocol.valueEnd,
                        protocol.done,
                    ),
            )

        assertContains(result.malformed.orEmpty(), "without its meaning")
    }

    private fun parseValue(
        protocol: EngineProtocolSession,
        output: List<String>,
    ): EngineParsedOutput =
        EngineOutputParser.parse(
            query = Query.Value(ControlSequence("section")),
            result =
                ProcessResult(
                    exitCode = 0,
                    standardOutput = output.joinToString("\n"),
                    standardError = "",
                ),
            protocol = protocol,
            options = EngineParseOptions(valueMode = EngineValueMode.COMBINED),
        )
}
