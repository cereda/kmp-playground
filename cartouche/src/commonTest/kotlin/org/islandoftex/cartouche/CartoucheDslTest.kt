// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

class CartoucheDslTest {
    @Test
    fun `the LaTeX DSL collects configuration and queries`() {
        val runner = dslRunner()
        val report =
            cartouche(runner = runner) {
                latex(engine = TeXEngine.LUA, development = true) {
                    documentClass("article", "11pt", "a4paper")
                    usePackage("amsmath")
                    usePackage("xparse", "quiet")
                    environment("itemize")
                    before("\\before")
                    after("\\after")
                    otherCode("\\other")
                    preamble()
                    beforeClass()
                    meaning("section")
                    value(ControlSequence("textwidth"))
                    origin("section")
                    source("section")
                }
            }

        assertEquals(TeXTarget.LaTeX(TeXEngine.LUA, development = true), report.session.target)
        assertEquals(4, report.results.size)
        val base =
            listOf(
                "--tex=lualatex-dev",
                "--class=[11pt,a4paper]{article}",
                "--package={amsmath}",
                "--package=[quiet]{xparse}",
                "--environment=itemize",
                "--before=\\before",
                "--after=\\after",
                "--otherdefs=\\other",
                "--preamble",
                "--beforeclass",
            )
        assertEquals(
            listOf(
                base + listOf("--", "section"),
                base + listOf("--value", "--", "textwidth"),
                base + listOf("--Find", "--", "section"),
                base + listOf("--source", "--", "section"),
            ),
            runner.commands.map { it.arguments },
        )
    }

    @Test
    fun `the LaTeX DSL exposes every configuration and query helper`() {
        val runner = dslRunner()
        val report =
            cartouche(runner = runner) {
                latex {
                    texOption("-recorder")
                    temporaryDirectory("/tmp/cartouche")
                    inspect("section")
                    inspect(ControlSequence("chapter"))
                    meaning("section")
                    meaning(ControlSequence("chapter"))
                    value("textwidth")
                    value(ControlSequence("textheight"))
                    origin("section")
                    origin(ControlSequence("chapter"))
                    source("section")
                    source(ControlSequence("chapter"))
                    environmentEndpoints("itemize")
                    pgfKey("/tikz/draw")
                    pgfKey("/tikz/draw", PGFKeyMode.EXACT)
                    definitions()
                    definitions(
                        scope = DefinitionCatalogScope.SESSION,
                        visibility = DefinitionVisibility.COMPLETE,
                        detail = DefinitionCatalogDetail.FULL,
                        ignoredCommands = setOf(ControlSequence("ignored")),
                        ignoredPatterns = listOf("private.*"),
                    )
                    componentMetadata("amsmath", ComponentKind.PACKAGE)
                }
            }

        assertEquals(listOf("-recorder"), report.session.texOptions)
        assertEquals("/tmp/cartouche", report.session.temporaryDirectory)
        assertEquals(latexQueries(), report.results.map { it.query })
    }

    @Test
    fun `the plain DSL exposes every plain-valid configuration and query helper`() {
        val runner = dslRunner()
        val report =
            cartouche(runner = runner) {
                plainTeX {
                    input("answers.tex")
                    environment("itemize")
                    before("\\before")
                    after("\\after")
                    otherCode("\\other")
                    texOption("-recorder")
                    temporaryDirectory("/tmp/cartouche")
                    inspect("section")
                    inspect(ControlSequence("chapter"))
                    meaning("section")
                    meaning(ControlSequence("chapter"))
                    value("hsize")
                    value(ControlSequence("vsize"))
                    origin("section")
                    origin(ControlSequence("chapter"))
                    source("section")
                    source(ControlSequence("chapter"))
                    environmentEndpoints("itemize")
                    definitions()
                    definitions(
                        scope = DefinitionCatalogScope.SELECTED_COMPONENTS,
                        visibility = DefinitionVisibility.COMPLETE,
                        detail = DefinitionCatalogDetail.NAMES,
                        ignoredCommands = setOf(ControlSequence("ignored")),
                        ignoredPatterns = listOf("private.*"),
                    )
                }
            }

        assertEquals(listOf(InputDependency("answers.tex")), report.session.dependencies)
        assertEquals(
            listOf(
                InspectionContext.Environment("itemize"),
                InspectionContext.Before("\\before"),
                InspectionContext.After("\\after"),
                InspectionContext.OtherCode("\\other"),
            ),
            report.session.contexts,
        )
        assertEquals(listOf("-recorder"), report.session.texOptions)
        assertEquals("/tmp/cartouche", report.session.temporaryDirectory)
        assertEquals(plainQueries(), report.results.map { it.query })
    }

    @Test
    fun `the plain DSL accepts its own operations`() {
        val runner = dslRunner()
        val report =
            cartouche(runner = runner) {
                plainTeX {
                    input("answers.tex")
                    environment("itemize")
                    before("\\before")
                    after("\\after")
                    otherCode("\\other")
                    meaning(ControlSequence("section"))
                    value(ControlSequence("hsize"))
                }
            }

        assertEquals(TeXTarget.Plain(), report.session.target)
        assertEquals(2, report.results.size)
        assertEquals(
            listOf(
                "--tex=pdftex",
                "--package=answers.tex",
                "--environment=itemize",
                "--before=\\before",
                "--after=\\after",
                "--otherdefs=\\other",
                "--",
                "section",
            ),
            runner.commands[0].arguments,
        )
        assertEquals(
            listOf(
                "--tex=pdftex",
                "--package=answers.tex",
                "--environment=itemize",
                "--before=\\before",
                "--after=\\after",
                "--otherdefs=\\other",
                "--value",
                "--",
                "hsize",
            ),
            runner.commands[1].arguments,
        )
    }

    @Test
    fun `the default backend rejects the ConTeXt DSL target`() {
        val runner = dslRunner()

        val failure =
            assertFailsWith<InvalidRequestException> {
                cartouche(runner = runner) {
                    context {
                        meaning("section")
                    }
                }
            }

        assertTrue(failure.message.orEmpty().contains("texdef"))
        assertTrue(failure.message.orEmpty().contains("ConTeXt"))
        assertTrue(runner.commands.isEmpty())
    }

    @Test
    fun `the DSL requires exactly one target`() {
        val missing = dslRunner()
        assertFailsWith<InvalidRequestException> {
            cartouche(runner = missing) {}
        }
        assertTrue(missing.commands.isEmpty())

        val multiple = dslRunner()
        assertFailsWith<InvalidRequestException> {
            cartouche(runner = multiple) {
                plainTeX {}
                latex {}
            }
        }
        assertTrue(multiple.commands.isEmpty())
    }

    @Test
    fun `the LaTeX DSL accepts only one document class`() {
        val runner = dslRunner()

        assertFailsWith<InvalidRequestException> {
            cartouche(runner = runner) {
                latex {
                    documentClass("article")
                    documentClass("book")
                }
            }
        }
        assertTrue(runner.commands.isEmpty())
    }

    @Test
    fun `an invalid control sequence is rejected before execution`() {
        val runner = dslRunner()

        assertFailsWith<IllegalArgumentException> {
            cartouche(runner = runner) {
                plainTeX {
                    meaning("two words")
                }
            }
        }
        assertTrue(runner.commands.isEmpty())
    }

    @Test
    fun `the DSL executes only after its outer block returns`() {
        var outerBlockReturned = false
        val runner =
            FakeProcessRunner {
                check(outerBlockReturned) { "the DSL ran too early" }
                success("\\section:\nmacro:->section")
            }

        cartouche(runner = runner) {
            plainTeX {
                meaning("section")
            }
            outerBlockReturned = true
        }

        assertTrue(outerBlockReturned)
        assertEquals(1, runner.commands.size)
    }

    @Test
    fun `the DSL preserves query order`() {
        val runner =
            FakeProcessRunner { command ->
                val name = command.arguments.last()
                success("\\$name:\nmacro:->$name")
            }
        val report =
            cartouche(runner = runner) {
                plainTeX {
                    meaning("first")
                    meaning("second")
                    meaning("third")
                }
            }

        assertEquals(
            listOf("first", "second", "third"),
            report.results.map { assertIs<QueryResult.Meaning>(it).query.controlSequence.name },
        )
    }

    @Test
    fun `the DSL turns a tool failure into a report value`() {
        val runner =
            FakeProcessRunner {
                success(standardError = "Compile error: broken")
            }
        val report =
            cartouche(runner = runner) {
                plainTeX {
                    meaning("section")
                }
            }

        assertIs<QueryResult.Failure>(report.results.single())
    }

    @Test
    fun `the DSL lets a process-boundary failure escape`() {
        val runner = FakeProcessRunner { throw ProcessException("the boundary broke") }

        assertFailsWith<ProcessException> {
            cartouche(runner = runner) {
                plainTeX {
                    meaning("section")
                }
            }
        }
    }

    private fun latexQueries(): List<Query<*>> =
        listOf(
            Query.Inspect(ControlSequence("section")),
            Query.Inspect(ControlSequence("chapter")),
            Query.Meaning(ControlSequence("section")),
            Query.Meaning(ControlSequence("chapter")),
            Query.Value(ControlSequence("textwidth")),
            Query.Value(ControlSequence("textheight")),
            Query.Origin(ControlSequence("section")),
            Query.Origin(ControlSequence("chapter")),
            Query.Source(ControlSequence("section")),
            Query.Source(ControlSequence("chapter")),
            Query.EnvironmentEndpoints("itemize"),
            Query.PGFKey("/tikz/draw"),
            Query.PGFKey("/tikz/draw", PGFKeyMode.EXACT),
            Query.DefinitionCatalog(),
            Query.DefinitionCatalog(
                scope = DefinitionCatalogScope.SESSION,
                visibility = DefinitionVisibility.COMPLETE,
                detail = DefinitionCatalogDetail.FULL,
                ignoredCommands = setOf(ControlSequence("ignored")),
                ignoredPatterns = listOf("private.*"),
            ),
            Query.ComponentMetadata("amsmath", ComponentKind.PACKAGE),
        )

    private fun plainQueries(): List<Query<*>> =
        listOf(
            Query.Inspect(ControlSequence("section")),
            Query.Inspect(ControlSequence("chapter")),
            Query.Meaning(ControlSequence("section")),
            Query.Meaning(ControlSequence("chapter")),
            Query.Value(ControlSequence("hsize")),
            Query.Value(ControlSequence("vsize")),
            Query.Origin(ControlSequence("section")),
            Query.Origin(ControlSequence("chapter")),
            Query.Source(ControlSequence("section")),
            Query.Source(ControlSequence("chapter")),
            Query.EnvironmentEndpoints("itemize"),
            Query.DefinitionCatalog(),
            Query.DefinitionCatalog(
                scope = DefinitionCatalogScope.SELECTED_COMPONENTS,
                visibility = DefinitionVisibility.COMPLETE,
                detail = DefinitionCatalogDetail.NAMES,
                ignoredCommands = setOf(ControlSequence("ignored")),
                ignoredPatterns = listOf("private.*"),
            ),
        )

    private fun dslRunner(): FakeProcessRunner =
        FakeProcessRunner { command ->
            val name = command.arguments.last()
            when {
                "--value" in command.arguments -> {
                    success("\\the\\$name:\n1pt")
                }

                "--source" in command.arguments -> {
                    success("% article.cls, line 1:\n\\newcommand\\$name{}")
                }

                "--Find" in command.arguments -> {
                    success("\\$name first defined in \"article.cls\".\n")
                }

                else -> {
                    success("\\$name:\nmacro:->$name")
                }
            }
        }
}
