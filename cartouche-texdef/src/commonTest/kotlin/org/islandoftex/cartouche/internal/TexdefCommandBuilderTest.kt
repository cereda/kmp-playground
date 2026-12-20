// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.internal

import org.islandoftex.cartouche.ComponentKind
import org.islandoftex.cartouche.ControlSequence
import org.islandoftex.cartouche.DefinitionCatalogDetail
import org.islandoftex.cartouche.DefinitionCatalogScope
import org.islandoftex.cartouche.DefinitionVisibility
import org.islandoftex.cartouche.DocumentClass
import org.islandoftex.cartouche.InputDependency
import org.islandoftex.cartouche.InspectionContext
import org.islandoftex.cartouche.InspectionSession
import org.islandoftex.cartouche.InvalidRequestException
import org.islandoftex.cartouche.PGFKeyMode
import org.islandoftex.cartouche.PackageDependency
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.TeXDependency
import org.islandoftex.cartouche.TeXEngine
import org.islandoftex.cartouche.TeXTarget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class TexdefCommandBuilderTest {
    @Test
    fun `plain commands name the format and carry ordered dependencies`() {
        val session =
            session(
                target = TeXTarget.Plain(),
                dependencies =
                    listOf(
                        InputDependency("answers.tex"),
                        InputDependency("more.tex"),
                    ),
            )

        val command =
            TexdefCommandBuilder.build(
                session,
                Query.Meaning(ControlSequence("section")),
            )

        assertEquals(
            listOf(
                "--tex=pdftex",
                "--package=answers.tex",
                "--package=more.tex",
                "--",
                "section",
            ),
            command.arguments,
        )
    }

    @Test
    fun `commands for LaTeX carry the class and package options`() {
        val session =
            session(
                target = TeXTarget.LaTeX(),
                documentClass = DocumentClass("article", "11pt", "a4paper"),
                dependencies =
                    listOf(
                        PackageDependency("amsmath"),
                        PackageDependency("xparse", "quiet", "log-declarations=false"),
                    ),
            )

        val command =
            TexdefCommandBuilder.build(
                session,
                Query.Meaning(ControlSequence("section")),
            )

        assertEquals(
            listOf(
                "--tex=pdflatex",
                "--class=[11pt,a4paper]{article}",
                "--package={amsmath}",
                "--package=[quiet,log-declarations=false]{xparse}",
                "--",
                "section",
            ),
            command.arguments,
        )
    }

    @Test
    fun `context commands keep the caller's order`() {
        val session =
            contextSession(
                target = TeXTarget.LaTeX(),
                contexts =
                    listOf(
                        InspectionContext.Environment("itemize"),
                        InspectionContext.Before("\\before"),
                        InspectionContext.After("\\after"),
                        InspectionContext.OtherCode("\\other"),
                        InspectionContext.Preamble,
                        InspectionContext.BeforeClass,
                    ),
            )

        val command =
            TexdefCommandBuilder.build(
                session,
                Query.Meaning(ControlSequence("section")),
            )

        assertEquals(
            listOf(
                "--tex=pdflatex",
                "--environment=itemize",
                "--before=\\before",
                "--after=\\after",
                "--otherdefs=\\other",
                "--preamble",
                "--beforeclass",
                "--",
                "section",
            ),
            command.arguments,
        )
    }

    @Test
    fun `query kinds select texdef's own flags`() {
        val session = session(target = TeXTarget.LaTeX())
        val queries =
            mapOf(
                Query.Meaning(ControlSequence("section")) to emptyList(),
                Query.Value(ControlSequence("section")) to listOf("--value"),
                Query.Origin(ControlSequence("section")) to listOf("--Find"),
                Query.Source(ControlSequence("section")) to listOf("--source"),
            )

        queries.forEach { (query, flags) ->
            val command = TexdefCommandBuilder.build(session, query)
            assertEquals(listOf("--tex=pdflatex") + flags + listOf("--", "section"), command.arguments)
        }
    }

    @Test
    fun `catalog and metadata queries select their listing flags`() {
        val session = session(target = TeXTarget.LaTeX())
        val catalog =
            Query.DefinitionCatalog(
                scope = DefinitionCatalogScope.SELECTED_COMPONENTS,
                visibility = DefinitionVisibility.COMPLETE,
                detail = DefinitionCatalogDetail.FULL,
                ignoredCommands = setOf(ControlSequence("ignored")),
                ignoredPatterns = listOf("^private"),
            )
        val metadata = Query.ComponentMetadata("xspace", ComponentKind.PACKAGE)

        assertEquals(
            listOf(
                "--tex=pdflatex",
                "--list-def-all",
                "--ignore-cmds=ignored",
                "--ignore-regex=^private",
            ),
            TexdefCommandBuilder.build(session, catalog).arguments,
        )
        assertEquals(
            listOf("--tex=pdflatex", "--version", "--package=xspace"),
            TexdefCommandBuilder.build(session, metadata).arguments,
        )
    }

    @Test
    fun `catalog visibility and detail select independent texdef modes`() {
        val session = session(target = TeXTarget.LaTeX())
        val expectations =
            mapOf(
                DefinitionCatalogDetail.NAMES to "--list",
                DefinitionCatalogDetail.MEANINGS to "--list-def",
                DefinitionCatalogDetail.FULL to "--list-def",
            )

        expectations.forEach { (detail, userFlag) ->
            val user =
                Query.DefinitionCatalog(
                    visibility = DefinitionVisibility.USER_LEVEL,
                    detail = detail,
                )
            val complete =
                Query.DefinitionCatalog(
                    visibility = DefinitionVisibility.COMPLETE,
                    detail = detail,
                )

            assertEquals(
                listOf("--tex=pdflatex", userFlag),
                TexdefCommandBuilder.build(session, user).arguments,
            )
            assertEquals(
                listOf(
                    "--tex=pdflatex",
                    if (detail == DefinitionCatalogDetail.NAMES) "--list-all" else "--list-def-all",
                ),
                TexdefCommandBuilder.build(session, complete).arguments,
            )
        }
    }

    @Test
    fun `environment and PGF queries select their public modes`() {
        val session = session(target = TeXTarget.LaTeX())

        assertEquals(
            listOf("--tex=pdflatex", "--Environment", "--", "quote"),
            TexdefCommandBuilder
                .build(
                    session,
                    Query.EnvironmentEndpoints("quote"),
                ).arguments,
        )
        assertEquals(
            listOf("--tex=pdflatex", "--pgf-keys", "--", "/tikz/draw"),
            TexdefCommandBuilder
                .build(
                    session,
                    Query.PGFKey("/tikz/draw"),
                ).arguments,
        )
        assertEquals(
            listOf("--tex=pdflatex", "--pgf-Keys", "--", "/.@cmd/tikz/draw"),
            TexdefCommandBuilder
                .build(
                    session,
                    Query.PGFKey("/.@cmd/tikz/draw", PGFKeyMode.EXACT),
                ).arguments,
        )
    }

    @Test
    fun `metadata for an already selected component does not duplicate it`() {
        val session =
            session(
                target = TeXTarget.LaTeX(),
                documentClass = DocumentClass("article"),
            )

        assertEquals(
            listOf("--tex=pdflatex", "--class={article}", "--version"),
            TexdefCommandBuilder
                .build(
                    session,
                    Query.ComponentMetadata("article", ComponentKind.CLASS),
                ).arguments,
        )
    }

    @Test
    fun `metadata selects an unselected class or package`() {
        val session =
            session(
                target = TeXTarget.LaTeX(),
                dependencies = listOf(PackageDependency("amsmath")),
            )

        assertEquals(
            listOf(
                "--tex=pdflatex",
                "--package={amsmath}",
                "--version",
                "--class=book",
            ),
            TexdefCommandBuilder
                .build(
                    session,
                    Query.ComponentMetadata("book", ComponentKind.CLASS),
                ).arguments,
        )
        assertEquals(
            listOf("--tex=pdflatex", "--package={amsmath}", "--version"),
            TexdefCommandBuilder
                .build(
                    session,
                    Query.ComponentMetadata("amsmath", ComponentKind.PACKAGE),
                ).arguments,
        )
    }

    @Test
    fun `an inspect query has no direct texdef listing mode`() {
        val command =
            TexdefCommandBuilder.build(
                session(target = TeXTarget.LaTeX()),
                Query.Inspect(ControlSequence("section")),
            )

        assertEquals(listOf("--tex=pdflatex"), command.arguments)
    }

    @Test
    fun `every plain engine maps to a format name`() {
        val formats =
            listOf(
                TeXEngine.PDF to "pdftex",
                TeXEngine.LUA to "luatex",
                TeXEngine.XE to "xetex",
            )

        formats.forEach { (engine, format) ->
            assertFormat(TeXTarget.Plain(engine), format)
        }
    }

    @Test
    fun `every LaTeX engine and development variant maps to a format name`() {
        val formats =
            listOf(
                TeXEngine.PDF to "pdflatex",
                TeXEngine.LUA to "lualatex",
                TeXEngine.XE to "xelatex",
            )

        formats.forEach { (engine, format) ->
            assertFormat(TeXTarget.LaTeX(engine), format)
            assertFormat(TeXTarget.LaTeX(engine, development = true), "$format-dev")
        }
    }

    @Test
    fun `the ConTeXt format name is mapped for exhaustive command construction`() {
        assertFormat(TeXTarget.Context(), "context")
    }

    @Test
    fun `an option-like control sequence stays positional`() {
        val command =
            TexdefCommandBuilder.build(
                session(target = TeXTarget.LaTeX()),
                Query.Meaning(ControlSequence("-v")),
            )

        assertEquals(listOf("--tex=pdflatex", "--", "-v"), command.arguments)
    }

    @Test
    fun `one exact option is carried`() {
        val command =
            TexdefCommandBuilder.build(
                executionSession(
                    target = TeXTarget.LaTeX(),
                    texOptions = listOf("-recorder"),
                ),
                Query.Meaning(ControlSequence("section")),
            )

        assertEquals(
            listOf(
                "--tex=pdflatex",
                "--texoptions=-recorder",
                "--",
                "section",
            ),
            command.arguments,
        )
    }

    @Test
    fun `temporary directories are rejected by the transitional command builder`() {
        assertFailsWith<InvalidRequestException> {
            TexdefCommandBuilder.build(
                executionSession(
                    target = TeXTarget.LaTeX(),
                    temporaryDirectory = "/tmp/cartouche",
                ),
                Query.Meaning(ControlSequence("section")),
            )
        }
    }

    @Test
    fun `multiple exact options are rejected by the transitional backend`() {
        assertFailsWith<InvalidRequestException> {
            TexdefCommandBuilder.build(
                executionSession(
                    target = TeXTarget.LaTeX(),
                    texOptions = listOf("-recorder", "-file-line-error"),
                ),
                Query.Meaning(ControlSequence("section")),
            )
        }
        assertFailsWith<InvalidRequestException> {
            TexdefCommandBuilder.build(
                executionSession(
                    target = TeXTarget.LaTeX(),
                    texOptions = listOf("one option"),
                ),
                Query.Meaning(ControlSequence("section")),
            )
        }
    }

    @Test
    fun `dependencies cannot cross their target formats`() {
        assertFailsWith<IllegalArgumentException> {
            session(
                target = TeXTarget.Plain(),
                dependencies = listOf(PackageDependency("amsmath")),
            )
        }
        assertFailsWith<IllegalArgumentException> {
            session(
                target = TeXTarget.LaTeX(),
                dependencies = listOf(InputDependency("answers.tex")),
            )
        }
    }

    private fun assertFormat(
        target: TeXTarget,
        format: String,
    ) {
        val command =
            TexdefCommandBuilder.build(
                session(target = target),
                Query.Meaning(ControlSequence("section")),
            )

        assertEquals(listOf("--tex=$format", "--", "section"), command.arguments)
    }

    private fun session(
        target: TeXTarget,
        documentClass: DocumentClass? = null,
        dependencies: List<TeXDependency<*>> = emptyList(),
    ): InspectionSession =
        InspectionSession(
            target = target,
            documentClass = documentClass,
            dependencies = dependencies,
        )

    private fun contextSession(
        target: TeXTarget,
        contexts: List<InspectionContext<*>>,
    ): InspectionSession =
        InspectionSession(
            target = target,
            contexts = contexts,
        )

    private fun executionSession(
        target: TeXTarget,
        texOptions: List<String> = emptyList(),
        temporaryDirectory: String? = null,
    ): InspectionSession =
        InspectionSession(
            target = target,
            texOptions = texOptions,
            temporaryDirectory = temporaryDirectory,
        )
}
