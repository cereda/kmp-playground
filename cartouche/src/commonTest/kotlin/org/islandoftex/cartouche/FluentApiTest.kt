// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class FluentApiTest {
    @Test
    fun `a fluent scope executes one query`() {
        val runner = meaningRunner()

        val result =
            Cartouche(runner)
                .forLaTeX()
                .withClass(DocumentClass("article", "11pt"))
                .withDependency(PackageDependency("amsmath"))
                .execute(Query.Meaning(ControlSequence("section")))

        val meaning = assertIs<QueryResult.Meaning>(result)
        assertEquals("macro:->section", meaning.text)
        assertEquals(
            listOf(
                "--tex=pdflatex",
                "--class=[11pt]{article}",
                "--package={amsmath}",
                "--",
                "section",
            ),
            runner.commands.single().arguments,
        )
    }

    @Test
    fun `plain scope accepts origin and source queries and the transitional backend reports unsupported`() {
        val runner = FakeProcessRunner { success("") }

        val report =
            Cartouche(runner)
                .forPlainTeX()
                .withDependency(InputDependency("answers.tex"))
                .executeAll(
                    listOf(
                        Query.Origin(ControlSequence("noindent")),
                        Query.Source(ControlSequence("noindent")),
                    ),
                )

        val origin = assertIs<QueryResult.Failure>(report.results[0])
        val source = assertIs<QueryResult.Failure>(report.results[1])
        assertEquals(InspectionFailureKind.UNSUPPORTED, origin.diagnostic.kind)
        assertEquals(InspectionFailureKind.UNSUPPORTED, source.diagnostic.kind)
        assertTrue(runner.commands.isEmpty())
    }

    @Test
    fun `scope configuration leaves the original scope unchanged`() {
        val runner = meaningRunner()
        val original = Cartouche(runner).forLaTeX()
        val configured = original.withClass(DocumentClass("article")).withDependency(PackageDependency("amsmath"))

        original.execute(Query.Meaning(ControlSequence("section")))
        configured.execute(Query.Meaning(ControlSequence("section")))

        assertEquals(
            listOf("--tex=pdflatex", "--", "section"),
            runner.commands[0].arguments,
        )
        assertEquals(
            listOf(
                "--tex=pdflatex",
                "--class={article}",
                "--package={amsmath}",
                "--",
                "section",
            ),
            runner.commands[1].arguments,
        )
    }

    @Test
    fun `a batch preserves query order and runs one process per query`() {
        val runner =
            FakeProcessRunner { command ->
                when (command.arguments.last()) {
                    "first" -> success("\\first:\nmacro:->first")
                    "second" -> success("\\second:\nmacro:->second")
                    else -> success("\\missing:\nundefined")
                }
            }
        val queries =
            listOf(
                Query.Meaning(ControlSequence("first")),
                Query.Meaning(ControlSequence("second")),
                Query.Meaning(ControlSequence("first")),
            )

        val report = Cartouche(runner).forPlainTeX().executeAll(queries)

        assertEquals(TeXTarget.Plain(), report.session.target)
        assertEquals(3, report.results.size)
        assertEquals(3, runner.commands.size)
        assertEquals(
            listOf("first", "second", "first"),
            runner.commands.map { it.arguments.last() },
        )
        assertEquals(
            listOf("macro:->first", "macro:->second", "macro:->first"),
            report.results.map { assertIs<QueryResult.Meaning>(it).text },
        )
    }

    @Test
    fun `a tool failure is a value and does not stop its siblings`() {
        val runner =
            FakeProcessRunner { command ->
                if (command.arguments.last() == "broken") {
                    success(standardError = "Compile error: broken")
                } else {
                    success("\\healthy:\nmacro:->healthy")
                }
            }
        val queries =
            listOf(
                Query.Meaning(ControlSequence("broken")),
                Query.Meaning(ControlSequence("healthy")),
            )

        val report = Cartouche(runner).forPlainTeX().executeAll(queries)

        assertEquals(1, report.failures.size)
        assertEquals(
            InspectionFailureKind.COMPILE_ERROR,
            report.failures
                .single()
                .diagnostic.kind,
        )
        assertIs<QueryResult.Meaning>(report.results[1])
    }

    @Test
    fun `a process-boundary failure escapes as an exception`() {
        val runner = FakeProcessRunner { throw ProcessException("the boundary broke") }

        assertFailsWith<ProcessException> {
            Cartouche(runner).forPlainTeX().execute(Query.Meaning(ControlSequence("section")))
        }
    }

    @Test
    fun `plain session validation rejects LaTeX-only queries`() {
        val session = InspectionSession(TeXTarget.Plain())

        assertFailsWith<InvalidRequestException> {
            session.validate(Query.PGFKey("/tikz/draw"))
        }
    }

    @Test
    fun `batch validation rejects every invalid query before a process starts`() {
        val session = InspectionSession(TeXTarget.Plain())
        val queries =
            listOf<Query<*>>(
                Query.Meaning(ControlSequence("section")),
                Query.PGFKey("/tikz/draw"),
            )

        assertFailsWith<InvalidRequestException> {
            queries.forEach(session::validate)
        }
    }

    @Test
    fun `a scope cannot receive two document classes`() {
        val scope = Cartouche(meaningRunner()).forLaTeX().withClass(DocumentClass("article"))

        assertFailsWith<InvalidRequestException> {
            scope.withClass(DocumentClass("book"))
        }
    }

    @Test
    fun `a plain session cannot receive a document class`() {
        assertFailsWith<InvalidRequestException> {
            InspectionSession(
                target = TeXTarget.Plain(),
                documentClass = DocumentClass("article"),
            )
        }
    }

    @Test
    fun `plain inputs and contexts reach the command line`() {
        val runner = meaningRunner()
        val scope =
            Cartouche(runner)
                .forPlainTeX(TeXEngine.LUA)
                .withDependency(InputDependency("answers.tex"))
                .withContext(InspectionContext.Environment("itemize"))
                .withContext(InspectionContext.Before("\\before"))
                .withContext(InspectionContext.After("\\after"))
                .withContext(InspectionContext.OtherCode("\\other"))

        scope.execute(Query.Meaning(ControlSequence("section")))

        assertEquals(
            listOf(
                "--tex=luatex",
                "--package=answers.tex",
                "--environment=itemize",
                "--before=\\before",
                "--after=\\after",
                "--otherdefs=\\other",
                "--",
                "section",
            ),
            runner.commands.single().arguments,
        )
    }

    @Test
    fun `the default backend rejects ConTeXt without invoking texdef`() {
        val runner = meaningRunner()
        val scope = Cartouche(runner).forConTeXt()

        assertEquals(TeXTarget.Context(), scope.target)
        val failure =
            assertFailsWith<InvalidRequestException> {
                scope.execute(Query.Meaning(ControlSequence("section")))
            }
        assertTrue(failure.message.orEmpty().contains("texdef"))
        assertTrue(failure.message.orEmpty().contains("ConTeXt"))
        assertTrue(runner.commands.isEmpty())
    }

    @Test
    fun `the backend version comes from its own stream`() {
        val runner =
            FakeProcessRunner {
                success(standardError = "texdef: Version 1.10 -- 2025/02/17")
            }
        val cartouche = Cartouche(runner)

        assertEquals("texdef: Version 1.10 -- 2025/02/17", cartouche.backendVersion)
        assertTrue(cartouche.isAvailable)
        assertEquals(1, runner.commands.size)
    }

    @Test
    fun `the backend version can come from standard output`() {
        val runner =
            FakeProcessRunner {
                success(standardOutput = "texdef: Version 1.10")
            }

        assertEquals("texdef: Version 1.10", Cartouche(runner).backendVersion)
    }

    @Test
    fun `availability distinguishes an unusable command from a broken boundary`() {
        val unavailable = FakeProcessRunner { throw ProcessUnavailableException("missing") }
        assertFailsWith<ProcessUnavailableException> {
            Cartouche(unavailable).isAvailable
        }

        val broken = FakeProcessRunner { throw ProcessException("the boundary broke") }
        assertFailsWith<ProcessException> {
            Cartouche(broken).isAvailable
        }

        val failed =
            FakeProcessRunner {
                success(standardError = "texdef: version", exitCode = 1)
            }
        assertFalse(Cartouche(failed).isAvailable)

        val blank = FakeProcessRunner { success() }
        val silentCartouche = Cartouche(blank)
        assertEquals("", silentCartouche.backendVersion)
        assertFalse(silentCartouche.isAvailable)
    }

    private fun meaningRunner(): FakeProcessRunner =
        FakeProcessRunner { command ->
            val name = command.arguments.last()
            success("\\$name:\nmacro:->$name")
        }
}
