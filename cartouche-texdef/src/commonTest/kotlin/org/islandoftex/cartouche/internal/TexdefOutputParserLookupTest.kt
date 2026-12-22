// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.internal

import org.islandoftex.cartouche.ControlSequence
import org.islandoftex.cartouche.InspectionFailureKind
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.QueryResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class TexdefOutputParserLookupTest {
    @Test
    fun `an ordinary meaning is parsed without its header`() {
        val request = request("section", TestKind.MEANING)
        val result =
            parse(
                request,
                standardOutput =
                    "\n\\section:\n" +
                        "macro:->\\@startsection {section}{1}{\\z@ }\n\n",
            )

        val meaning = assertIs<QueryResult.Meaning>(result)
        assertEquals(request, meaning.query)
        assertEquals(
            "macro:->\\@startsection {section}{1}{\\z@ }",
            meaning.text,
        )
    }

    @Test
    fun `a multiline meaning keeps every line and its indentation`() {
        val result =
            parse(
                request("example", TestKind.MEANING),
                standardOutput =
                    "\\example:\n" +
                        "macro:->\\first\n" +
                        "  \\second\n" +
                        "  \\third\n\n",
            )

        val meaning = assertIs<QueryResult.Meaning>(result)
        assertEquals("macro:->\\first\n  \\second\n  \\third", meaning.text)
    }

    @Test
    fun `a protected macro uses texdef's final retry block`() {
        val result =
            parse(
                request("emph", TestKind.MEANING),
                standardOutput =
                    "\n\\emph:\n" +
                        "macro:->\\protect \\emph  \n\n\n" +
                        "\\emph :\n" +
                        "\\long macro:#1->\\ifmmode \\em #1\\else \\hmode@bgroup \\fi \n\n",
            )

        val meaning = assertIs<QueryResult.Meaning>(result)
        assertEquals(
            "\\long macro:#1->\\ifmmode \\em #1\\else \\hmode@bgroup \\fi",
            meaning.text,
        )
    }

    @Test
    fun `a preamble retry keeps only its final definition`() {
        val result =
            parse(
                request("document", TestKind.MEANING),
                standardOutput =
                    "\n\\document:\n" +
                        "macro:->\\@latex@error {Can be used only in preamble}\\@eha \n\n\n" +
                        "(in preamble)\n" +
                        "\\document:\n" +
                        "macro:->\\UseOneTimeHook {begindocument}\n\n",
            )

        val meaning = assertIs<QueryResult.Meaning>(result)
        assertEquals("macro:->\\UseOneTimeHook {begindocument}", meaning.text)
    }

    @Test
    fun `an undefined command is a successful meaning`() {
        val result =
            parse(
                request("missing", TestKind.MEANING),
                standardOutput = "\\missing:\nundefined\n\n",
            )

        val meaning = assertIs<QueryResult.Meaning>(result)
        assertEquals("undefined", meaning.text)
    }

    @Test
    fun `a missing meaning header is a not-found failure`() {
        val result =
            parse(
                request("missing", TestKind.MEANING),
                standardOutput = "an unrelated answer",
            )

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.NOT_FOUND, failure.diagnostic.kind)
        assertTrue(failure.diagnostic.message.contains("meaning"))
    }

    @Test
    fun `an empty meaning is malformed output`() {
        val result =
            parse(
                request("empty", TestKind.MEANING),
                standardOutput = "\\empty:\n   \n\n",
            )

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.MALFORMED_OUTPUT, failure.diagnostic.kind)
    }

    @Test
    fun `an empty value is malformed output`() {
        val result =
            parse(
                request("textwidth", TestKind.VALUE),
                standardOutput = "\\the\\textwidth:\n   \n\n",
            )

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.MALFORMED_OUTPUT, failure.diagnostic.kind)
    }

    @Test
    fun `an ordinary value is parsed without its header`() {
        val result =
            parse(
                request("textwidth", TestKind.VALUE),
                standardOutput = "\\the\\textwidth:\n345.0pt\n\n",
            )

        val value = assertIs<QueryResult.Value>(result)
        assertEquals("345.0pt", value.text)
    }

    @Test
    fun `a command without a value keeps texdef's diagnostic`() {
        val diagnostic =
            "\n\\the\\par:\n" +
                "Error: Given command sequence does not contain a value.\n\n"
        val result =
            parse(
                request("par", TestKind.VALUE),
                standardError = diagnostic,
            )

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.NOT_FOUND, failure.diagnostic.kind)
        assertEquals(diagnostic.trim(), failure.diagnostic.message)
        assertEquals(0, failure.diagnostic.exitCode)
    }

    @Test
    fun `a missing value header is a not-found failure`() {
        val result =
            parse(
                request("textwidth", TestKind.VALUE),
                standardOutput = "\\textwidth:\nnot a value header\n",
            )

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.NOT_FOUND, failure.diagnostic.kind)
        assertTrue(failure.diagnostic.message.contains("value"))
    }

    @Test
    fun `an undefined value is not a successful value`() {
        val result =
            parse(
                request("missing", TestKind.VALUE),
                standardOutput = "\\the\\missing:\nundefined\n\n",
            )

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.NOT_FOUND, failure.diagnostic.kind)
    }

    @Test
    fun `a compile error wins even when texdef exits successfully`() {
        val diagnostic =
            "\n:\nCompile error: LaTeX Error: File `missing.sty' not found.\n\n"
        val result =
            parse(
                request("section", TestKind.MEANING),
                standardError = diagnostic,
                exitCode = 0,
            )

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.COMPILE_ERROR, failure.diagnostic.kind)
        assertEquals(diagnostic.trim(), failure.diagnostic.message)
        assertEquals(0, failure.diagnostic.exitCode)
    }

    @Test
    fun `a non-zero exit is a tool failure`() {
        val result =
            parse(
                request("section", TestKind.MEANING),
                standardError = "texdef refused the option",
                exitCode = 255,
            )

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.TOOL_ERROR, failure.diagnostic.kind)
        assertEquals("texdef refused the option", failure.diagnostic.message)
        assertEquals(255, failure.diagnostic.exitCode)
    }

    @Test
    fun `a non-zero exit without streams keeps its exit code`() {
        val result =
            parse(
                request("section", TestKind.MEANING),
                exitCode = 7,
            )

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.TOOL_ERROR, failure.diagnostic.kind)
        assertEquals("texdef exited with code 7.", failure.diagnostic.message)
        assertEquals(7, failure.diagnostic.exitCode)
    }

    @Test
    fun `a non-zero exit can report its standard output`() {
        val result =
            parse(
                request("section", TestKind.MEANING),
                standardOutput = "the tool's answer",
                exitCode = 2,
            )

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals("the tool's answer", failure.diagnostic.message)
    }

    @Test
    fun `another stderr error is a tool failure`() {
        val result =
            parse(
                request("section", TestKind.MEANING),
                standardError = "Error: the tool could not parse its input.",
            )

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.TOOL_ERROR, failure.diagnostic.kind)
        assertTrue(failure.diagnostic.message.contains("could not parse"))
    }

    @Test
    fun `an origin keeps the path without texdef's punctuation`() {
        val result =
            parse(
                request("section", TestKind.ORIGIN),
                standardOutput =
                    "\\section first defined in \"/tex/base/article.cls\".\n\n" +
                        "\\section:\nmacro\n\n",
            )

        val origin = assertIs<QueryResult.Origin>(result)
        assertEquals("/tex/base/article.cls", origin.origin.path)
        assertEquals("article.cls", origin.origin.fileName)
    }

    @Test
    fun `a windows origin keeps its drive and file name`() {
        val result =
            parse(
                request("section", TestKind.ORIGIN),
                standardOutput =
                    "\\section first defined in \"C:\\TeX\\base\\article.cls\".\n",
            )

        val origin = assertIs<QueryResult.Origin>(result)
        assertEquals("C:\\TeX\\base\\article.cls", origin.origin.path)
        assertEquals("article.cls", origin.origin.fileName)
    }

    @Test
    fun `an empty origin is malformed output`() {
        val result =
            parse(
                request("section", TestKind.ORIGIN),
                standardOutput = "\\section first defined in \"\".\n",
            )

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.MALFORMED_OUTPUT, failure.diagnostic.kind)
    }

    @Test
    fun `a missing origin is a not-found failure`() {
        val result =
            parse(
                request("section", TestKind.ORIGIN),
                standardOutput = "\\section:\nmacro\n",
            )

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.NOT_FOUND, failure.diagnostic.kind)
    }

    @Test
    fun `a source excerpt keeps its file line and text`() {
        val result =
            parse(
                request("section", TestKind.SOURCE),
                standardOutput =
                    "% /tex/base/article.cls, line 302:\n" +
                        "\\newcommand\\section{\\@startsection}\n" +
                        "  {continued}\n\n",
            )

        val source = assertIs<QueryResult.Source>(result)
        assertEquals("/tex/base/article.cls", source.excerpt.location?.file)
        assertEquals(302, source.excerpt.location?.line)
        assertEquals(
            "\\newcommand\\section{\\@startsection}\n  {continued}",
            source.excerpt.text,
        )
    }

    @Test
    fun `an undefined source is a not-found failure`() {
        val result =
            parse(
                request("missing", TestKind.SOURCE),
                standardOutput = "\\missing:\nundefined\n\n",
            )

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.NOT_FOUND, failure.diagnostic.kind)
    }

    @Test
    fun `a source reported as absent is a not-found failure`() {
        val result =
            parse(
                request("missing", TestKind.SOURCE),
                standardOutput = "The source could not be found.\n",
            )

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.NOT_FOUND, failure.diagnostic.kind)
    }

    @Test
    fun `a headerless source answer that repeats a macro meaning is not found`() {
        val result =
            parse(
                request("par", TestKind.SOURCE),
                standardOutput =
                    "\\par:\n" +
                        "\\protected\\long macro:->\\scan_stop: \\mode_if_horizontal:TF " +
                        "{\\tex_par:D}\n\n",
            )

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.NOT_FOUND, failure.diagnostic.kind)
        assertTrue(failure.diagnostic.message.contains("did not report source"))
    }

    @Test
    fun `a headerless source answer that repeats a primitive name is not found`() {
        val result =
            parse(
                request("par", TestKind.SOURCE),
                standardOutput = "\\par:\n\\par\n\n",
            )

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.NOT_FOUND, failure.diagnostic.kind)
    }

    @Test
    fun `source output without metadata is malformed`() {
        val result =
            parse(
                request("section", TestKind.SOURCE),
                standardOutput = "an unrelated answer\n",
            )

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.MALFORMED_OUTPUT, failure.diagnostic.kind)
    }

    @Test
    fun `an overflowing source line is malformed rather than exceptional`() {
        val result =
            parse(
                request("section", TestKind.SOURCE),
                standardOutput =
                    "% article.cls, line 999999999999999999999999:\n" +
                        "\\newcommand\\section{}\n",
            )

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.MALFORMED_OUTPUT, failure.diagnostic.kind)
    }

    @Test
    fun `a zero source line is malformed`() {
        val result =
            parse(
                request("section", TestKind.SOURCE),
                standardOutput = "% article.cls, line 0:\n\\newcommand\\section{}\n",
            )

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.MALFORMED_OUTPUT, failure.diagnostic.kind)
    }

    @Test
    fun `an empty source excerpt is malformed`() {
        val result =
            parse(
                request("section", TestKind.SOURCE),
                standardOutput = "% article.cls, line 302:\n   \n",
            )

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.MALFORMED_OUTPUT, failure.diagnostic.kind)
    }
}
