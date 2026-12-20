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

class EngineOutputParserContextTest {
    @Test
    fun `protocol frames with a ConTeXt status prefix are parsed`() {
        val protocol = EngineProtocolSession("context-prefix")
        val result =
            parse(
                query = Query.Meaning(ControlSequence("section")),
                protocol = protocol,
                output =
                    listOf(
                        "just a message  > " + protocol.meaningBegin,
                        "just a message  > " + protocol.meaningPayload + "macro:->body",
                        "just a message  > " + protocol.meaningEnd,
                        "just a message  > " + protocol.done,
                    ),
            )

        assertEquals("macro:->body", result.meaning)
        assertFalse(result.answerAbsent)
        assertNull(result.malformed)
    }

    @Test
    fun `ConTeXt format provenance frames report the format log path`() {
        val protocol = EngineProtocolSession("context-format-log")
        val result =
            parse(
                query = Query.Source(ControlSequence("section")),
                protocol = protocol,
                output =
                    listOf(
                        protocol.meaningBegin,
                        protocol.meaningPayload + "macro:->body",
                        protocol.meaningEnd,
                        protocol.formatLogBegin,
                        protocol.formatLogPayload + "/cache/cont-en.log",
                        protocol.formatLogEnd,
                        protocol.done,
                    ),
            )

        assertEquals("/cache/cont-en.log", result.formatLogPath)
        assertFalse(result.answerAbsent)
        assertNull(result.malformed)
    }

    @Test
    fun `ConTeXt open-source lines report loaded files in order`() {
        val protocol = EngineProtocolSession("context-open-source")
        val result =
            parse(
                query = Query.Source(ControlSequence("section")),
                protocol = protocol,
                output =
                    listOf(
                        "open source     > level 1, order 1, name '/tex/base.mkxl'",
                        "open source     > level 2, order 2, name 'module.mkxl'",
                        "open source     > level 2, order 2, name 'module.mkxl'",
                        "just a message  > open source     > level 3, order 3, name 'not-a-log-line.tex'",
                        protocol.meaningBegin,
                        protocol.meaningPayload + "macro:->body",
                        protocol.meaningEnd,
                        protocol.done,
                    ),
            )

        assertEquals(
            listOf("/tex/base.mkxl", "module.mkxl"),
            result.loadedSourceFiles,
        )
        assertFalse(result.answerAbsent)
        assertNull(result.malformed)
    }

    @Test
    fun `definition catalog names canonicalize one generated backslash prefix`() {
        val protocol = EngineProtocolSession("catalog-backslash")
        val result =
            EngineOutputParser.parse(
                query = Query.DefinitionCatalog(),
                result =
                    ProcessResult(
                        exitCode = 0,
                        standardOutput =
                            listOf(
                                protocol.catalogBegin,
                                protocol.catalogNamePayload + "\\section",
                                protocol.catalogMeaningPayload + "macro:->body",
                                protocol.catalogEnd,
                                protocol.done,
                            ).joinToString("\n"),
                        standardError = "",
                    ),
                protocol = protocol,
                expectedAssetMarkers = emptyList(),
                expectedCatalogMeanings = listOf("section"),
            )

        assertEquals(mapOf("section" to "macro:->body"), result.catalogMeanings)
        assertFalse(result.answerAbsent)
        assertNull(result.malformed)
    }

    @Test
    fun `prefixed definition catalog frames are parsed`() {
        val protocol = EngineProtocolSession("context-catalog")
        val result =
            parseCatalog(
                protocol = protocol,
                output =
                    listOf(
                        "just a message  > " + protocol.catalogBegin,
                        "just a message  > " + protocol.catalogNamePayload + "\\section",
                        "just a message  > " + protocol.catalogMeaningPayload + "macro:->body",
                        "just a message  > " + protocol.catalogEnd,
                        "just a message  > " + protocol.done,
                    ),
                expectedNames = listOf("section"),
            )

        assertEquals(mapOf("section" to "macro:->body"), result.catalogMeanings)
        assertFalse(result.answerAbsent)
        assertNull(result.malformed)
    }

    @Test
    fun `catalog frame count mismatches are malformed`() {
        val protocol = EngineProtocolSession("catalog-count")
        val result =
            parseCatalog(
                protocol = protocol,
                output =
                    listOf(
                        protocol.catalogBegin,
                        protocol.catalogNamePayload + "section",
                        protocol.catalogMeaningPayload + "macro:->body",
                        protocol.done,
                    ),
                expectedNames = listOf("section"),
            )

        assertContains(result.malformed.orEmpty(), "expected number of frames")
    }

    @Test
    fun `catalog repeated names and out-of-order frames are malformed`() {
        val repeated = EngineProtocolSession("catalog-repeat")
        val repeatedResult =
            parseCatalog(
                protocol = repeated,
                output =
                    listOf(
                        repeated.catalogBegin,
                        repeated.catalogNamePayload + "section",
                        repeated.catalogMeaningPayload + "macro:->one",
                        repeated.catalogEnd,
                        repeated.catalogBegin,
                        repeated.catalogNamePayload + "section",
                        repeated.catalogMeaningPayload + "macro:->two",
                        repeated.catalogEnd,
                        repeated.done,
                    ),
                expectedNames = listOf("section", "section"),
            )
        val unordered = EngineProtocolSession("catalog-order")
        val unorderedResult =
            parseCatalog(
                protocol = unordered,
                output =
                    listOf(
                        unordered.catalogBegin,
                        unordered.catalogNamePayload + "section",
                        unordered.catalogEnd,
                        unordered.catalogMeaningPayload + "macro:->body",
                        unordered.done,
                    ),
                expectedNames = listOf("section"),
            )

        assertContains(repeatedResult.malformed.orEmpty(), "repeated a definition name")
        assertContains(unorderedResult.malformed.orEmpty(), "out of order")
    }

    @Test
    fun `catalog payloads must be single non-empty lines`() {
        val protocol = EngineProtocolSession("catalog-payload")
        val empty =
            parseCatalog(
                protocol = protocol,
                output =
                    listOf(
                        protocol.catalogBegin,
                        protocol.catalogNamePayload,
                        protocol.catalogMeaningPayload + "macro:->body",
                        protocol.catalogEnd,
                        protocol.done,
                    ),
                expectedNames = listOf("section"),
            )
        val continued =
            parseCatalog(
                protocol = protocol,
                output =
                    listOf(
                        protocol.catalogBegin,
                        protocol.catalogNamePayload + "section",
                        "continued",
                        protocol.catalogMeaningPayload + "macro:->body",
                        protocol.catalogEnd,
                        protocol.done,
                    ),
                expectedNames = listOf("section"),
            )

        assertContains(empty.malformed.orEmpty(), "payload was empty")
        assertContains(continued.malformed.orEmpty(), "not a single line")
    }

    @Test
    fun `ConTeXt compile diagnostics stop at the mtx-context summary`() {
        val protocol = EngineProtocolSession("context-error")
        val result =
            EngineOutputParser.parse(
                query = Query.Meaning(ControlSequence("section")),
                result =
                    ProcessResult(
                        exitCode = 1,
                        standardOutput =
                            listOf(
                                "tex error       > tex error on line 12 in file doc.tex: " +
                                    "Undefined control sequence",
                                "l.12 \\undefined",
                                "mtx-context     | fatal error: return code: 1",
                                "after-summary",
                            ).joinToString("\n"),
                        standardError = "",
                    ),
                protocol = protocol,
                expectedAssetMarkers = emptyList(),
            )

        assertContains(result.compileError.orEmpty(), "Undefined control sequence")
        assertFalse(result.compileError.orEmpty().contains("mtx-context"))
        assertFalse(result.compileError.orEmpty().contains("after-summary"))
    }

    private fun parseCatalog(
        protocol: EngineProtocolSession,
        output: List<String>,
        expectedNames: List<String>,
    ): EngineParsedOutput =
        EngineOutputParser.parse(
            query = Query.DefinitionCatalog(),
            result =
                ProcessResult(
                    exitCode = 0,
                    standardOutput = output.joinToString("\n"),
                    standardError = "",
                ),
            protocol = protocol,
            expectedAssetMarkers = emptyList(),
            expectedCatalogMeanings = expectedNames,
        )

    private fun parse(
        query: Query<*>,
        protocol: EngineProtocolSession,
        output: List<String>,
    ): EngineParsedOutput =
        EngineOutputParser.parse(
            query = query,
            result =
                ProcessResult(
                    exitCode = 0,
                    standardOutput = output.joinToString("\n"),
                    standardError = "",
                ),
            protocol = protocol,
            expectedAssetMarkers = emptyList(),
        )
}
