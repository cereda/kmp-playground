// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine.internal

import org.islandoftex.cartouche.ControlSequence
import org.islandoftex.cartouche.ProcessResult
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.QueryKind
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EngineOutputParserTest {
    @Test
    fun `a complete meaning frame is parsed`() {
        val protocol = EngineProtocolSession("abc123")
        val result =
            parse(
                query = query(QueryKind.MEANING),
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
        assertNull(result.originFile)
        assertTrue(result.completed)
        assertFalse(result.answerAbsent)
        assertNull(result.compileError)
        assertNull(result.toolError)
        assertNull(result.malformed)
    }

    @Test
    fun `a complete value frame is parsed`() {
        val protocol = EngineProtocolSession("value")
        val result =
            parse(
                query = query(QueryKind.VALUE),
                protocol = protocol,
                output =
                    listOf(
                        protocol.valueBegin,
                        protocol.valuePayload + "345.0pt",
                        protocol.valueEnd,
                        protocol.done,
                    ),
            )

        assertEquals("345.0pt", result.value)
        assertNull(result.meaning)
        assertFalse(result.answerAbsent)
    }

    @Test
    fun `a definition catalog inventory does not require an answer frame`() {
        val protocol = EngineProtocolSession("catalog-inventory")
        val result =
            parse(
                query = query(QueryKind.DEFINITION_CATALOG),
                protocol = protocol,
                output = listOf(protocol.done),
            )

        assertTrue(result.completed)
        assertFalse(result.answerAbsent)
        assertNull(result.malformed)
    }

    @Test
    fun `definition catalog meaning frames are parsed`() {
        val protocol = EngineProtocolSession("catalog-meanings")
        val result =
            parse(
                query = query(QueryKind.DEFINITION_CATALOG),
                protocol = protocol,
                output =
                    listOf(
                        protocol.catalogBegin,
                        protocol.catalogNamePayload + "section",
                        protocol.catalogMeaningPayload + "macro:->body",
                        protocol.catalogEnd,
                        protocol.done,
                    ),
                expectedCatalogMeanings = listOf("section"),
            )

        assertEquals(mapOf("section" to "macro:->body"), result.catalogMeanings)
        assertFalse(result.answerAbsent)
        assertNull(result.malformed)
    }

    @Test
    fun `an answer frame is invalid during a definition catalog inventory`() {
        val protocol = EngineProtocolSession("catalog-unexpected")
        val result =
            parse(
                query = query(QueryKind.DEFINITION_CATALOG),
                protocol = protocol,
                output =
                    listOf(
                        protocol.meaningBegin,
                        protocol.meaningPayload + "body",
                        protocol.meaningEnd,
                        protocol.done,
                    ),
            )

        assertContains(result.malformed.orEmpty(), "unknown protocol frame")
    }

    @Test
    fun `a complete origin frame is parsed`() {
        val protocol = EngineProtocolSession("origin")
        val result =
            parse(
                query = query(QueryKind.ORIGIN),
                protocol = protocol,
                output =
                    listOf(
                        protocol.meaningBegin,
                        protocol.meaningPayload + "macro:->body",
                        protocol.meaningEnd,
                        protocol.originFileBegin,
                        protocol.originFilePayload + "/tex/article.cls",
                        protocol.originFileEnd,
                        protocol.done,
                    ),
            )

        assertEquals("/tex/article.cls", result.originFile)
        assertFalse(result.answerAbsent)
    }

    @Test
    fun `an absent expected answer is reported as absent`() {
        val protocol = EngineProtocolSession("absent")
        val result =
            parse(
                query = query(QueryKind.MEANING),
                protocol = protocol,
                output = listOf(protocol.done),
            )

        assertTrue(result.answerAbsent)
        assertTrue(result.completed)
        assertNull(result.meaning)
        assertNull(result.malformed)
    }

    @Test
    fun `an absent completion marker is malformed output`() {
        val protocol = EngineProtocolSession("incomplete")
        val result =
            parse(
                query = query(QueryKind.MEANING),
                protocol = protocol,
                output =
                    listOf(
                        protocol.meaningBegin,
                        protocol.meaningPayload + "body",
                        protocol.meaningEnd,
                    ),
            )

        assertContains(result.malformed.orEmpty(), "completion marker was absent")
        assertFalse(result.answerAbsent)
    }

    @Test
    fun `a repeated completion marker is malformed output`() {
        val protocol = EngineProtocolSession("repeat")
        val result =
            parse(
                query = query(QueryKind.MEANING),
                protocol = protocol,
                output =
                    listOf(
                        protocol.meaningBegin,
                        protocol.meaningPayload + "body",
                        protocol.meaningEnd,
                        protocol.done,
                        protocol.done,
                    ),
            )

        assertContains(result.malformed.orEmpty(), "completion marker was repeated")
    }

    @Test
    fun `duplicate frame boundaries are malformed output`() {
        val protocol = EngineProtocolSession("duplicate")
        val duplicateBegin =
            parse(
                query = query(QueryKind.MEANING),
                protocol = protocol,
                output =
                    listOf(
                        protocol.meaningBegin,
                        protocol.meaningBegin,
                        protocol.meaningPayload + "body",
                        protocol.meaningEnd,
                        protocol.done,
                    ),
            )
        val duplicatePayload =
            parse(
                query = query(QueryKind.MEANING),
                protocol = protocol,
                output =
                    listOf(
                        protocol.meaningBegin,
                        protocol.meaningPayload + "one",
                        protocol.meaningPayload + "two",
                        protocol.meaningEnd,
                        protocol.done,
                    ),
            )
        val duplicateEnd =
            parse(
                query = query(QueryKind.MEANING),
                protocol = protocol,
                output =
                    listOf(
                        protocol.meaningBegin,
                        protocol.meaningPayload + "body",
                        protocol.meaningEnd,
                        protocol.meaningEnd,
                        protocol.done,
                    ),
            )

        assertContains(duplicateBegin.malformed.orEmpty(), "exactly one begin frame")
        assertContains(duplicatePayload.malformed.orEmpty(), "exactly one payload frame")
        assertContains(duplicateEnd.malformed.orEmpty(), "exactly one end frame")
    }

    @Test
    fun `out of order frames are malformed output`() {
        val protocol = EngineProtocolSession("order")
        val result =
            parse(
                query = query(QueryKind.MEANING),
                protocol = protocol,
                output =
                    listOf(
                        protocol.meaningPayload + "body",
                        protocol.meaningBegin,
                        protocol.meaningEnd,
                        protocol.done,
                    ),
            )

        assertContains(result.malformed.orEmpty(), "frames were out of order")
    }

    @Test
    fun `an end frame before its payload is malformed output`() {
        val protocol = EngineProtocolSession("payload-order")
        val result =
            parse(
                query = query(QueryKind.MEANING),
                protocol = protocol,
                output =
                    listOf(
                        protocol.meaningBegin,
                        protocol.meaningEnd,
                        protocol.meaningPayload + "body",
                        protocol.done,
                    ),
            )

        assertContains(result.malformed.orEmpty(), "frames were out of order")
    }

    @Test
    fun `a continued payload is malformed output`() {
        val protocol = EngineProtocolSession("continued")
        val result =
            parse(
                query = query(QueryKind.MEANING),
                protocol = protocol,
                output =
                    listOf(
                        protocol.meaningBegin,
                        protocol.meaningPayload + "first",
                        "continued",
                        protocol.meaningEnd,
                        protocol.done,
                    ),
            )

        assertContains(result.malformed.orEmpty(), "payload was not a single line")
    }

    @Test
    fun `an empty payload is malformed output`() {
        val protocol = EngineProtocolSession("empty")
        val result =
            parse(
                query = query(QueryKind.MEANING),
                protocol = protocol,
                output =
                    listOf(
                        protocol.meaningBegin,
                        protocol.meaningPayload,
                        protocol.meaningEnd,
                        protocol.done,
                    ),
            )

        assertContains(result.malformed.orEmpty(), "answer was empty")
    }

    @Test
    fun `protocol frames on standard error are ignored`() {
        val protocol = EngineProtocolSession("stderr-frame")
        val result =
            parse(
                query = query(QueryKind.MEANING),
                protocol = protocol,
                output = emptyList(),
                standardError =
                    listOf(
                        protocol.meaningBegin,
                        protocol.meaningPayload + "body",
                        protocol.meaningEnd,
                        protocol.done,
                    ).joinToString("\n"),
            )

        assertNull(result.meaning)
        assertFalse(result.completed)
        assertContains(result.malformed.orEmpty(), "completion marker was absent")
    }

    @Test
    fun `a nonce-bearing diagnostic on standard error is not a protocol frame`() {
        val protocol = EngineProtocolSession("stderr-diagnostic")
        val result =
            parse(
                query = query(QueryKind.MEANING),
                protocol = protocol,
                output =
                    listOf(
                        protocol.meaningBegin,
                        protocol.meaningPayload + "body",
                        protocol.meaningEnd,
                        protocol.done,
                    ),
                standardError = protocol.prefix + "UNKNOWN@@",
            )

        assertEquals("body", result.meaning)
        assertTrue(result.completed)
        assertNull(result.malformed)
    }

    @Test
    fun `an unknown protocol frame is malformed output`() {
        val protocol = EngineProtocolSession("unknown")
        val result =
            parse(
                query = query(QueryKind.MEANING),
                protocol = protocol,
                output =
                    listOf(
                        protocol.meaningBegin,
                        protocol.meaningPayload + "body",
                        protocol.meaningEnd,
                        protocol.prefix + "UNKNOWN@@",
                        protocol.done,
                    ),
            )

        assertContains(result.malformed.orEmpty(), "unknown protocol frame")
    }

    @Test
    fun `a frame for another query kind is malformed output`() {
        val protocol = EngineProtocolSession("query-kind")
        val result =
            parse(
                query = query(QueryKind.MEANING),
                protocol = protocol,
                output =
                    listOf(
                        protocol.meaningBegin,
                        protocol.meaningPayload + "body",
                        protocol.meaningEnd,
                        protocol.valueBegin,
                        protocol.valuePayload + "345.0pt",
                        protocol.valueEnd,
                        protocol.done,
                    ),
            )

        assertContains(result.malformed.orEmpty(), "unknown protocol frame")
    }

    @Test
    fun `an unknown frame cannot hide behind a known marker`() {
        val protocol = EngineProtocolSession("hidden")
        val result =
            parse(
                query = query(QueryKind.MEANING),
                protocol = protocol,
                output =
                    listOf(
                        protocol.meaningBegin,
                        protocol.meaningPayload + "body",
                        protocol.meaningEnd,
                        protocol.prefix + "UNKNOWN@@" + protocol.meaningBegin,
                        protocol.done,
                    ),
            )

        assertContains(result.malformed.orEmpty(), "unknown protocol frame")
    }

    @Test
    fun `expected missing asset markers are collected`() {
        val protocol = EngineProtocolSession("asset")
        val marker = protocol.assetMissing("package", "missing.sty")
        val result =
            parse(
                query = query(QueryKind.MEANING),
                protocol = protocol,
                output = listOf(marker, protocol.done),
                expectedAssetMarkers = listOf(marker),
            )

        assertEquals(listOf(marker), result.missingAssets)
    }

    @Test
    fun `compile error spellings are recognized`() {
        val protocol = EngineProtocolSession("compile")
        val spellings =
            listOf(
                "! Undefined control sequence.",
                "Fatal format file error: missing.fmt",
                "Emergency stop.",
                "/tex/input.tex:12: Missing number.",
                "pdfTeX error: file not found",
                "LuaTeX error: file not found",
                "XeTeX error: file not found",
                "LuaMetaTeX error: file not found",
                "ConTeXt error: file not found",
                "tex error       > tex error on line 12 in file doc.tex: Undefined control sequence",
            )

        spellings.forEach { spelling ->
            val result =
                parse(
                    query = query(QueryKind.MEANING),
                    protocol = protocol,
                    output = listOf(spelling, protocol.done),
                    exitCode = 1,
                )
            assertContains(result.compileError.orEmpty(), spelling)
        }
    }

    @Test
    fun `missing files in compile diagnostics are extracted`() {
        val protocol = EngineProtocolSession("missing-file")
        val result =
            parse(
                query = query(QueryKind.MEANING),
                protocol = protocol,
                output = emptyList(),
                exitCode = 1,
                standardError = "! LaTeX Error: File `missing.sty' not found.",
            )

        assertEquals(listOf("missing.sty"), result.missingFiles)
        assertContains(result.compileError.orEmpty(), "missing.sty")
    }

    @Test
    fun `a compile diagnostic stops at the transcript boundary`() {
        val protocol = EngineProtocolSession("diagnostic")
        val result =
            parse(
                query = query(QueryKind.MEANING),
                protocol = protocol,
                output =
                    listOf(
                        "! First error.",
                        "l.12 \\bad",
                        "Transcript written on stdout.",
                        "ignored",
                    ),
                exitCode = 1,
            )

        assertContains(result.compileError.orEmpty(), "! First error.")
        assertContains(result.compileError.orEmpty(), "l.12")
        assertFalse(result.compileError.orEmpty().contains("ignored"))
    }

    @Test
    fun `a nonzero exit without a compile error is a tool error`() {
        val protocol = EngineProtocolSession("tool")
        val result =
            parse(
                query = query(QueryKind.MEANING),
                protocol = protocol,
                output = listOf("the format was refused"),
                exitCode = 2,
                standardError = "engine diagnostic",
            )

        assertNull(result.compileError)
        assertEquals("engine diagnostic", result.toolError)
        assertEquals(2, result.exitCode)
    }

    @Test
    fun `a tool error falls back to standard output and then to its exit code`() {
        val protocol = EngineProtocolSession("fallback")
        val outputResult =
            parse(
                query = query(QueryKind.MEANING),
                protocol = protocol,
                output = listOf("output diagnostic"),
                exitCode = 3,
            )
        val emptyResult =
            parse(
                query = query(QueryKind.MEANING),
                protocol = protocol,
                output = emptyList(),
                exitCode = 4,
            )

        assertEquals("output diagnostic", outputResult.toolError)
        assertEquals("The TeX engine exited with code 4.", emptyResult.toolError)
    }

    @Test
    fun `successful error-like output is not a compile error`() {
        val protocol = EngineProtocolSession("ordinary-error")
        val result =
            parse(
                query = query(QueryKind.MEANING),
                protocol = protocol,
                output =
                    listOf(
                        "! ordinary output",
                        "note.tex:12: ordinary output",
                        protocol.meaningBegin,
                        protocol.meaningPayload + "body",
                        protocol.meaningEnd,
                        protocol.done,
                    ),
            )

        assertNull(result.compileError)
        assertEquals("body", result.meaning)
    }

    @Test
    fun `an error-only line without a recognized spelling is not a compile error`() {
        val protocol = EngineProtocolSession("ordinary")
        val result =
            parse(
                query = query(QueryKind.MEANING),
                protocol = protocol,
                output = listOf("ordinary TeX output", protocol.done),
            )

        assertNull(result.compileError)
        assertNull(result.toolError)
    }

    @Test
    fun `the parser recognizes every protocol marker`() {
        val protocol = EngineProtocolSession("markers")

        assertEquals("@@CARTOUCHE-PROTOCOL/1:markers:", protocol.prefix)
        assertEquals(protocol.prefix + "MEANING-BEGIN@@", protocol.meaningBegin)
        assertEquals(protocol.prefix + "MEANING-PAYLOAD@@", protocol.meaningPayload)
        assertEquals(protocol.prefix + "MEANING-END@@", protocol.meaningEnd)
        assertEquals(protocol.prefix + "VALUE-BEGIN@@", protocol.valueBegin)
        assertEquals(protocol.prefix + "VALUE-PAYLOAD@@", protocol.valuePayload)
        assertEquals(protocol.prefix + "VALUE-END@@", protocol.valueEnd)
        assertEquals(protocol.prefix + "ORIGIN-FILE-BEGIN@@", protocol.originFileBegin)
        assertEquals(protocol.prefix + "ORIGIN-FILE-PAYLOAD@@", protocol.originFilePayload)
        assertEquals(protocol.prefix + "ORIGIN-FILE-END@@", protocol.originFileEnd)
        assertEquals(protocol.prefix + "DONE@@", protocol.done)
        assertEquals(
            protocol.prefix + "ASSET-MISSING:package:name.sty@@",
            protocol.assetMissing("package", "name.sty"),
        )
    }

    @Suppress("LongParameterList")
    private fun parse(
        query: Query<*>,
        protocol: EngineProtocolSession,
        output: List<String>,
        expectedAssetMarkers: List<String> = emptyList(),
        expectedCatalogMeanings: List<String>? = null,
        exitCode: Int = 0,
        standardError: String = "",
    ): EngineParsedOutput =
        EngineOutputParser.parse(
            query = query,
            result =
                ProcessResult(
                    exitCode = exitCode,
                    standardOutput = output.joinToString("\n"),
                    standardError = standardError,
                ),
            protocol = protocol,
            options =
                EngineParseOptions(
                    expectedAssetMarkers = expectedAssetMarkers,
                    expectedCatalogMeanings = expectedCatalogMeanings,
                ),
        )

    private fun query(kind: QueryKind): Query<*> =
        when (kind) {
            QueryKind.MEANING -> Query.Meaning(ControlSequence("section"))
            QueryKind.VALUE -> Query.Value(ControlSequence("section"))
            QueryKind.ORIGIN -> Query.Origin(ControlSequence("section"))
            QueryKind.SOURCE -> Query.Source(ControlSequence("section"))
            QueryKind.DEFINITION_CATALOG -> Query.DefinitionCatalog()
            else -> error("The parser test does not support query kind $kind.")
        }
}
