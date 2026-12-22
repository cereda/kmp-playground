// SPDX-License-Identifier: BSD-3-Clause
@file:Suppress("LargeClass", "TooManyFunctions")

package org.islandoftex.cartouche.cli

import com.github.ajalt.mordant.rendering.AnsiLevel
import com.github.ajalt.mordant.terminal.TerminalRecorder
import org.islandoftex.cartouche.ComponentKind
import org.islandoftex.cartouche.ControlSequence
import org.islandoftex.cartouche.DefinitionCatalogDetail
import org.islandoftex.cartouche.DefinitionCatalogScope
import org.islandoftex.cartouche.DefinitionOrigin
import org.islandoftex.cartouche.DefinitionVisibility
import org.islandoftex.cartouche.DocumentClass
import org.islandoftex.cartouche.FactResult
import org.islandoftex.cartouche.InspectionDiagnostic
import org.islandoftex.cartouche.InspectionFailureKind
import org.islandoftex.cartouche.InspectionSession
import org.islandoftex.cartouche.PGFKeyMode
import org.islandoftex.cartouche.PackageDependency
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.QueryResult
import org.islandoftex.cartouche.SourceExcerpt
import org.islandoftex.cartouche.SourceLocation
import org.islandoftex.cartouche.TeXTarget
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MordantRichPresentationTest {
    @Test
    fun `auto unicode renders the arrow only for the meaning separator`() {
        val result =
            QueryResult.Meaning(
                Query.Meaning(ControlSequence("foo")),
                "macro:->foo and a -> b",
            )

        val rendered =
            presentation(interactiveRecorder())
                .renderResults(listOf(result), options(color = ColorPolicy.NEVER))

        assertContains(rendered, "meaning: \\foo → macro:->foo and a -> b")
        assertFalse(rendered.contains("meaning: \\foo ->"))
    }

    @Test
    fun `unicode auto degrades arrow and panels in a pipe`() {
        val result = QueryResult.Meaning(Query.Meaning(ControlSequence("foo")), "bar")
        val rendered =
            presentation(pipeRecorder())
                .renderResults(listOf(result), options(color = ColorPolicy.NEVER))

        assertEquals("meaning: \\foo -> bar", rendered)

        val panel =
            presentation(pipeRecorder())
                .renderPanel("Version", listOf("version" to "0.9.0"), options(color = ColorPolicy.NEVER))
        assertEquals("version: 0.9.0", panel)
    }

    @Test
    fun `unicode auto degrades for TERM dumb and an encoding without glyphs`() {
        val result = QueryResult.Meaning(Query.Meaning(ControlSequence("foo")), "bar")

        val dumb =
            presentation(interactiveRecorder(), mapOf("TERM" to "dumb"))
                .renderResults(listOf(result), options(color = ColorPolicy.NEVER))
        assertEquals("meaning: \\foo -> bar", dumb)

        val ascii =
            presentation(interactiveRecorder(), outputEncoding = AsciiTerminalEncoding)
                .renderResults(listOf(result), options(color = ColorPolicy.NEVER))
        assertEquals("meaning: \\foo -> bar", ascii)

        val adapted =
            presentation(
                interactiveRecorder(),
                outputEncoding = AsciiTerminalEncoding,
                streamsAdapted = true,
            ).renderResults(listOf(result), options(color = ColorPolicy.NEVER))
        assertContains(adapted, "→")
    }

    @Test
    fun `unicode always and never override automatic detection`() {
        val result = QueryResult.Meaning(Query.Meaning(ControlSequence("foo")), "bar")

        val forced =
            presentation(pipeRecorder())
                .renderResults(
                    listOf(result),
                    options(color = ColorPolicy.NEVER, unicode = UnicodePolicy.ALWAYS),
                )
        assertEquals("meaning: \\foo → bar", forced)

        val disabled =
            presentation(interactiveRecorder())
                .renderResults(
                    listOf(result),
                    options(color = ColorPolicy.NEVER, unicode = UnicodePolicy.NEVER),
                )
        assertEquals("meaning: \\foo -> bar", disabled)
    }

    @Test
    fun `version and capabilities panels use rounded borders with ASCII fallback`() {
        val rows = listOf("version" to "0.9.0", "backend" to "texdef", "available" to "true")

        val unicode =
            presentation(interactiveRecorder())
                .renderPanel("Version", rows, options(color = ColorPolicy.NEVER))
        assertTrue(unicode.startsWith("╭─ Version "))
        assertContains(unicode, "│ version")
        assertContains(unicode, "│ backend")
        assertTrue(unicode.endsWith("╯"))

        val ascii =
            presentation(interactiveRecorder())
                .renderPanel(
                    "Version",
                    rows,
                    options(color = ColorPolicy.NEVER, unicode = UnicodePolicy.NEVER),
                )
        assertTrue(ascii.startsWith("+- Version "))
        assertContains(ascii, "| version")
        assertTrue(ascii.endsWith("+"))
        assertFalse(ascii.contains("╭"))
        assertFalse(ascii.contains("│"))
    }

    @Test
    fun `colored panels style labels and borders while preserving stripped content`() {
        val rows = listOf("version" to "0.9.0", "backend" to "texdef")
        val rendered =
            presentation(interactiveRecorder())
                .renderPanel("Version", rows, options(color = ColorPolicy.ALWAYS))

        assertContains(rendered, ESCAPE)
        val stripped = stripAnsi(rendered)
        assertContains(stripped, "Version")
        assertContains(stripped, "version")
        assertContains(stripped, "0.9.0")
        assertContains(stripped, "texdef")
    }

    @Test
    fun `metadata renders as a titled panel for packages and classes`() {
        val origin = DefinitionOrigin("amsmath.sty", "/tex/amsmath.sty")
        val packageResult =
            QueryResult.ComponentMetadata(
                query = Query.ComponentMetadata("amsmath", ComponentKind.PACKAGE),
                version = "3.5",
                date = "2025-01-01",
                description = "AMS math facilities",
                file = origin,
            )
        val packagePanel =
            presentation(interactiveRecorder())
                .renderResults(listOf(packageResult), options(color = ColorPolicy.NEVER))
        assertTrue(packagePanel.startsWith("╭─ Package metadata: amsmath "))
        assertContains(packagePanel, "╰")
        assertContains(packagePanel, "version")
        assertContains(packagePanel, "3.5")
        assertContains(packagePanel, "file")
        assertContains(packagePanel, "/tex/amsmath.sty")

        val classResult =
            QueryResult.ComponentMetadata(
                query = Query.ComponentMetadata("article", ComponentKind.CLASS),
                version = null,
                date = null,
                description = null,
                file = null,
            )
        val classPanel =
            presentation(interactiveRecorder())
                .renderResults(listOf(classResult), options(color = ColorPolicy.NEVER))
        assertTrue(classPanel.startsWith("╭─ Class metadata: article "))
        assertContains(classPanel, "<unknown>")
        assertFalse(classPanel.contains(ESCAPE))

        val productResult =
            QueryResult.ComponentMetadata(
                query = Query.ComponentMetadata("myproduct", ComponentKind.PRODUCT),
                version = null,
                date = null,
                description = null,
                file = null,
            )
        val productPanel =
            presentation(interactiveRecorder())
                .renderResults(listOf(productResult), options(color = ColorPolicy.NEVER))
        assertTrue(productPanel.startsWith("╭─ Product metadata: myproduct "))

        val componentResult =
            QueryResult.ComponentMetadata(
                query = Query.ComponentMetadata("mycomponent", ComponentKind.COMPONENT),
                version = null,
                date = null,
                description = null,
                file = null,
            )
        val componentPanel =
            presentation(interactiveRecorder())
                .renderResults(listOf(componentResult), options(color = ColorPolicy.NEVER))
        assertTrue(componentPanel.startsWith("╭─ Component metadata: mycomponent "))
    }

    @Test
    fun `inspect panel renders status glyphs quote bar and partial title marker`() {
        val result =
            QueryResult.Inspect(
                query = Query.Inspect(ControlSequence("section")),
                meaning = FactResult.Success("meaning"),
                value = FactResult.Unsupported("value unavailable"),
                origin =
                    FactResult.Failure(
                        InspectionDiagnostic(InspectionFailureKind.NOT_FOUND, "origin absent", null),
                    ),
                source =
                    FactResult.Success(
                        SourceExcerpt(
                            "\\def\\section{}",
                            SourceLocation("/tex/base.ltx", 123),
                        ),
                    ),
            )
        val rendered =
            presentation(interactiveRecorder())
                .renderResults(listOf(result), options(color = ColorPolicy.NEVER))

        assertTrue(rendered.startsWith("╭─ ✗ Inspect: \\section "))
        assertContains(rendered, "✓ meaning")
        assertContains(rendered, "◌ value")
        assertContains(rendered, "✗ origin")
        assertContains(rendered, "✓ source")
        assertContains(rendered, "/tex/base.ltx:123")
        assertContains(rendered, "│ \\def\\section{}")
        assertContains(rendered, "unsupported (value unavailable)")
        assertContains(rendered, "failure (not-found): origin absent")

        val partial =
            QueryResult.Inspect(
                query = Query.Inspect(ControlSequence("section")),
                meaning = FactResult.Success("meaning"),
                value = FactResult.Unsupported("value unavailable"),
                origin = FactResult.Success(DefinitionOrigin("base.ltx", "/tex/base.ltx")),
                source = FactResult.Success(SourceExcerpt("source")),
            )
        val partialRendered =
            presentation(interactiveRecorder())
                .renderResults(listOf(partial), options(color = ColorPolicy.NEVER))
        assertTrue(partialRendered.startsWith("╭─ ⚠ Inspect: \\section "))
        assertContains(partialRendered, "◌ value")
    }

    @Test
    fun `inspect renders not-applicable facts without partial or failure tinting`() {
        val result =
            QueryResult.Inspect(
                query = Query.Inspect(ControlSequence("par")),
                meaning = FactResult.Success("macro:->\\par"),
                value = FactResult.NotApplicable("control sequence does not define a value."),
                origin = FactResult.NotApplicable("origin does not apply."),
                source = FactResult.NotApplicable("source does not apply."),
            )
        val rendered =
            presentation(interactiveRecorder())
                .renderResults(listOf(result), options(color = ColorPolicy.NEVER))

        assertTrue(rendered.startsWith("╭─ Inspect: \\par "))
        assertContains(rendered, "∅ value")
        assertContains(rendered, "∅ origin")
        assertContains(rendered, "∅ source")
        assertContains(rendered, "not applicable (control sequence does not define a value.)")
        assertContains(rendered, "not applicable (origin does not apply.)")
        assertContains(rendered, "not applicable (source does not apply.)")
        assertFalse(rendered.contains("⚠"))
        assertFalse(rendered.contains("✗"))

        val ascii =
            presentation(interactiveRecorder())
                .renderResults(
                    listOf(result),
                    options(color = ColorPolicy.NEVER, unicode = UnicodePolicy.NEVER),
                )
        assertTrue(ascii.startsWith("+- Inspect: \\par "))
        assertContains(ascii, "- value")
        assertContains(ascii, "- origin")
        assertContains(ascii, "- source")
    }

    @Test
    fun `source context marks the defining line and surrounding bounds`() {
        val reader =
            SourceContextReader { location, excerpt ->
                assertEquals(SourceLocation("/tex/latex.ltx", 5), location)
                assertEquals("\\def\\foo{bar}", excerpt)
                SourceContext(
                    before =
                        listOf(
                            SourceContextLine(3, "before two"),
                            SourceContextLine(4, "before one"),
                        ),
                    after =
                        listOf(
                            SourceContextLine(6, "after one"),
                            SourceContextLine(7, "after two"),
                            SourceContextLine(8, "after three"),
                        ),
                    ellipsisBefore = true,
                    ellipsisAfter = true,
                )
            }
        val result =
            QueryResult.Source(
                Query.Source(ControlSequence("foo")),
                SourceExcerpt("\\def\\foo{bar}", SourceLocation("/tex/latex.ltx", 5)),
            )
        val rendered =
            presentation(interactiveRecorder(), sourceContextReader = reader)
                .renderResults(listOf(result), options(color = ColorPolicy.NEVER))

        assertContains(rendered, "/tex/latex.ltx:5")
        assertContains(rendered, "  3 │ before two")
        assertContains(rendered, "  4 │ before one")
        assertContains(rendered, "▸ 5 │ \\def\\foo{bar}")
        assertContains(rendered, "  6 │ after one")
        assertContains(rendered, "  7 │ after two")
        assertContains(rendered, "  8 │ after three")
        assertEquals(2, rendered.lines().count { line -> line.contains("│ ...") })
        assertFalse(rendered.contains("before three"))

        val inspect =
            QueryResult.Inspect(
                query = Query.Inspect(ControlSequence("foo")),
                meaning = FactResult.Success("meaning"),
                value = FactResult.Success("value"),
                origin = FactResult.Success(DefinitionOrigin("latex.ltx", "/tex/latex.ltx")),
                source =
                    FactResult.Success(
                        SourceExcerpt("\\def\\foo{bar}", SourceLocation("/tex/latex.ltx", 5)),
                    ),
            )
        val inspected =
            presentation(interactiveRecorder(), sourceContextReader = reader)
                .renderResults(listOf(inspect), options(color = ColorPolicy.NEVER))
        assertContains(inspected, "▸ 5 │ \\def\\foo{bar}")
        assertContains(inspected, "  3 │ before two")
    }

    @Test
    fun `source context uses the ASCII marker and border in ASCII mode`() {
        val reader =
            SourceContextReader { _, _ ->
                SourceContext(
                    before = listOf(SourceContextLine(4, "before")),
                    after = listOf(SourceContextLine(6, "after")),
                    ellipsisBefore = false,
                    ellipsisAfter = false,
                )
            }
        val result =
            QueryResult.Source(
                Query.Source(ControlSequence("foo")),
                SourceExcerpt("\\def\\foo{bar}", SourceLocation("/tex/latex.ltx", 5)),
            )
        val rendered =
            presentation(interactiveRecorder(), sourceContextReader = reader)
                .renderResults(
                    listOf(result),
                    options(color = ColorPolicy.NEVER, unicode = UnicodePolicy.NEVER),
                )

        assertContains(rendered, "> 5 | \\def\\foo{bar}")
        assertContains(rendered, "  4 | before")
        assertContains(rendered, "  6 | after")
        assertFalse(rendered.contains("▸"))
        assertFalse(rendered.contains("│"))
    }

    @Test
    fun `long source context lines preserve the gutter on continuation lines`() {
        val longLine =
            "\\everypar{\\@nodocument} %% To get an error if text appears before the \\document"
        val reader =
            SourceContextReader { location, excerpt ->
                assertEquals(SourceLocation("/tex/latex.ltx", 9564), location)
                assertEquals(longLine, excerpt)
                SourceContext(
                    before = listOf(SourceContextLine(9563, "\\cs_set_eq:NN \\endgraf \\para_end:")),
                    after = listOf(SourceContextLine(9565, "\\msg_new:nnnn { hooks } { para-mode }")),
                    ellipsisBefore = false,
                    ellipsisAfter = false,
                )
            }
        val excerpt = SourceExcerpt(longLine, SourceLocation("/tex/latex.ltx", 9564))
        val inspect =
            QueryResult.Inspect(
                query = Query.Inspect(ControlSequence("par")),
                meaning = FactResult.Success("meaning"),
                value = FactResult.Success("value"),
                origin = FactResult.Success(DefinitionOrigin("latex.ltx", "/tex/latex.ltx")),
                source = FactResult.Success(excerpt),
            )

        val inspected =
            presentation(interactiveRecorder(width = 100), sourceContextReader = reader)
                .renderResults(listOf(inspect), options(color = ColorPolicy.NEVER))
        val inspectLines = inspected.lines()
        assertTrue(inspectLines.all { line -> TerminalText.visibleWidth(line) <= 100 }, "lines=$inspected")
        assertTrue(inspectLines.any { line -> line.contains("▸ 9564 │ \\everypar") }, "lines=$inspected")
        assertTrue(inspectLines.any { line -> line.contains("│ document") }, "lines=$inspected")

        val source = QueryResult.Source(Query.Source(ControlSequence("par")), excerpt)
        val standalone =
            presentation(interactiveRecorder(width = 80), sourceContextReader = reader)
                .renderResults(listOf(source), options(color = ColorPolicy.NEVER))
        val sourceLines = standalone.lines()
        assertTrue(sourceLines.all { line -> TerminalText.visibleWidth(line) <= 80 }, "lines=$standalone")
        assertTrue(sourceLines.any { line -> line.contains("▸ 9564 │ \\everypar") }, "lines=$standalone")
        assertTrue(sourceLines.any { line -> line.contains("│ the \\document") }, "lines=$standalone")
    }

    @Test
    fun `definition catalog full details and piped source output ignore interactive context`() {
        val reader =
            SourceContextReader { _, _ ->
                error("context must not be requested")
            }
        val catalog =
            QueryResult.DefinitionCatalog(
                query = Query.DefinitionCatalog(detail = DefinitionCatalogDetail.FULL),
                files =
                    listOf(
                        QueryResult.DefinitionFile(
                            DefinitionOrigin("latex.ltx", "/tex/latex.ltx"),
                            listOf(
                                QueryResult.DefinitionEntry(
                                    ControlSequence("foo"),
                                    "macro:->bar",
                                    SourceExcerpt(
                                        "\\def\\foo{bar}",
                                        SourceLocation("/tex/latex.ltx", 5),
                                    ),
                                ),
                            ),
                        ),
                    ),
            )
        val renderedCatalog =
            presentation(interactiveRecorder(), sourceContextReader = reader)
                .renderResults(listOf(catalog), options(color = ColorPolicy.NEVER))
        assertContains(renderedCatalog, "/tex/latex.ltx:5")
        assertContains(renderedCatalog, "\\def\\foo{bar}")
        assertFalse(renderedCatalog.contains("before two"))

        val source =
            QueryResult.Source(
                Query.Source(ControlSequence("foo")),
                SourceExcerpt("\\def\\foo{bar}", SourceLocation("/tex/latex.ltx", 5)),
            )
        val piped =
            presentation(pipeRecorder(), sourceContextReader = reader)
                .renderResults(listOf(source), options(color = ColorPolicy.NEVER))
        assertEquals(
            "source (/tex/latex.ltx:5):\n\\def\\foo{bar}",
            piped,
        )
    }

    @Test
    fun `inspector path wrapping prefers separators and keeps file line together`() {
        val result =
            QueryResult.Origin(
                Query.Origin(ControlSequence("section")),
                DefinitionOrigin("article.cls", "/base/article.cls:302"),
            )
        val rendered =
            presentation(interactiveRecorder(width = 25))
                .renderResults(
                    listOf(result),
                    options(color = ColorPolicy.NEVER, wrapMarker = false),
                )
        val lines = rendered.lines()
        assertEquals(2, lines.size, "lines=$lines")
        assertTrue(lines.all { line -> TerminalText.visibleWidth(line) <= 25 }, "lines=$lines")
        assertEquals("origin: /base/", lines.first())
        assertEquals("        article.cls:302", lines.last())
    }

    @Test
    @Suppress("LongMethod")
    fun `rich panels cover unsupported source facts and failure endpoint variants`() {
        val inspect =
            QueryResult.Inspect(
                query = Query.Inspect(ControlSequence("section")),
                meaning = FactResult.Success("meaning"),
                value = FactResult.Success("value"),
                origin =
                    FactResult.Failure(
                        InspectionDiagnostic(InspectionFailureKind.NOT_FOUND, "origin absent", null),
                    ),
                source = FactResult.Unsupported("source unavailable"),
            )
        val inspected =
            presentation(interactiveRecorder())
                .renderResults(listOf(inspect), options(color = ColorPolicy.NEVER))
        assertContains(inspected, "◌ source")
        assertContains(inspected, "unsupported (source unavailable)")

        val inspectWithoutLocation =
            QueryResult.Inspect(
                query = Query.Inspect(ControlSequence("section")),
                meaning = FactResult.Success("meaning"),
                value = FactResult.Success("value"),
                origin = FactResult.Success(DefinitionOrigin("file.tex", "/file.tex")),
                source = FactResult.Success(SourceExcerpt("\\def\\section{}")),
            )
        val withoutLocation =
            presentation(interactiveRecorder())
                .renderResults(listOf(inspectWithoutLocation), options(color = ColorPolicy.NEVER))
        assertContains(withoutLocation, "│ \\def\\section{}")

        val environment =
            QueryResult.EnvironmentEndpoints(
                query = Query.EnvironmentEndpoints("quote"),
                begin =
                    QueryResult.EnvironmentEndpoint(
                        ControlSequence("quote"),
                        meaning = FactResult.Success("begin"),
                        origin =
                            FactResult.Failure(
                                InspectionDiagnostic(InspectionFailureKind.NOT_FOUND, "origin absent", null),
                            ),
                        source = FactResult.Success(SourceExcerpt("begin")),
                    ),
                end =
                    QueryResult.EnvironmentEndpoint(
                        ControlSequence("endquote"),
                        meaning = FactResult.Success("end"),
                        origin = FactResult.Success(DefinitionOrigin("file.tex", "/file.tex")),
                        source =
                            FactResult.Failure(
                                InspectionDiagnostic(InspectionFailureKind.NOT_FOUND, "source absent", null),
                            ),
                    ),
            )
        val renderedEnvironment =
            presentation(interactiveRecorder())
                .renderResults(listOf(environment), options(color = ColorPolicy.NEVER))
        assertContains(renderedEnvironment, "✗ Begin: \\quote")
        assertContains(renderedEnvironment, "✗ End: \\endquote")

        val pgf =
            QueryResult.PGFKey(
                query = Query.PGFKey("/key", PGFKeyMode.EXACT),
                handler = ControlSequence("handler"),
                meaning = FactResult.Success("meaning"),
                origin =
                    FactResult.Failure(
                        InspectionDiagnostic(InspectionFailureKind.NOT_FOUND, "origin absent", null),
                    ),
                source =
                    FactResult.Failure(
                        InspectionDiagnostic(InspectionFailureKind.NOT_FOUND, "source absent", null),
                    ),
            )
        val renderedPgf =
            presentation(interactiveRecorder())
                .renderResults(listOf(pgf), options(color = ColorPolicy.NEVER))
        assertContains(renderedPgf, "✗ PGF: /key")
    }

    @Test
    fun `empty definition file tables render headers and rules`() {
        val result =
            QueryResult.DefinitionCatalog(
                query =
                    Query.DefinitionCatalog(
                        detail = DefinitionCatalogDetail.FULL,
                    ),
                files =
                    listOf(
                        QueryResult.DefinitionFile(
                            DefinitionOrigin("empty.sty", "/tmp/empty.sty"),
                            emptyList(),
                        ),
                    ),
            )
        val rendered =
            presentation(interactiveRecorder())
                .renderResults(listOf(result), options(color = ColorPolicy.NEVER))
        assertContains(rendered, "file: /tmp/empty.sty")
        assertContains(rendered, "Control sequence")
        assertContains(rendered, "Meaning")
        assertContains(rendered, "Source")
        assertContains(rendered, "─")
    }

    @Test
    fun `definition tables cover names detail and mixed line heights`() {
        val definitions =
            listOf(
                QueryResult.DefinitionEntry(ControlSequence("alpha"), null, null),
                QueryResult.DefinitionEntry(
                    ControlSequence("beta"),
                    "long meaning",
                    SourceExcerpt("first line\nsecond line\nthird line"),
                ),
            )
        val result =
            QueryResult.DefinitionCatalog(
                query = Query.DefinitionCatalog(detail = DefinitionCatalogDetail.FULL),
                files =
                    listOf(
                        QueryResult.DefinitionFile(
                            DefinitionOrigin("mixed.sty", "/tmp/mixed.sty"),
                            definitions,
                        ),
                    ),
            )
        val full =
            presentation(interactiveRecorder(width = 60))
                .renderResults(listOf(result), options(color = ColorPolicy.NEVER))
        assertContains(full, "<unknown>")
        assertContains(full, "third line")

        val names =
            QueryResult.DefinitionCatalog(
                query = Query.DefinitionCatalog(detail = DefinitionCatalogDetail.NAMES),
                files =
                    listOf(
                        QueryResult.DefinitionFile(
                            DefinitionOrigin("names.sty", "/tmp/names.sty"),
                            definitions,
                        ),
                    ),
            )
        val renderedNames =
            presentation(interactiveRecorder(width = 60))
                .renderResults(listOf(names), options(color = ColorPolicy.NEVER))
        assertContains(renderedNames, "alpha")
        assertFalse(renderedNames.contains("Meaning"))
    }

    @Test
    fun `inspect ASCII fallback uses plain status and quote glyphs`() {
        val result =
            QueryResult.Inspect(
                query = Query.Inspect(ControlSequence("section")),
                meaning = FactResult.Success("meaning"),
                value = FactResult.Unsupported("value unavailable"),
                origin =
                    FactResult.Failure(
                        InspectionDiagnostic(InspectionFailureKind.NOT_FOUND, "origin absent", null),
                    ),
                source = FactResult.Success(SourceExcerpt("source")),
            )
        val rendered =
            presentation(interactiveRecorder())
                .renderResults(
                    listOf(result),
                    options(color = ColorPolicy.NEVER, unicode = UnicodePolicy.NEVER),
                )

        assertTrue(rendered.startsWith("+- x Inspect: \\section "))
        assertContains(rendered, "+ meaning")
        assertContains(rendered, "- value")
        assertContains(rendered, "x origin")
        assertContains(rendered, "| source")
        assertFalse(rendered.contains("✓"))
        assertFalse(rendered.contains("✗"))
        assertFalse(rendered.contains("│"))
    }

    @Test
    fun `source results render as a source panel with location and dim excerpt`() {
        val result =
            QueryResult.Source(
                Query.Source(ControlSequence("section")),
                SourceExcerpt(
                    "\\def\\section#1{...}\n\\def\\section*{...}",
                    SourceLocation("/tex/latex.ltx", 123),
                ),
            )
        val rendered =
            presentation(interactiveRecorder())
                .renderResults(listOf(result), options(color = ColorPolicy.NEVER))

        assertTrue(rendered.startsWith("╭─ Source: \\section "))
        assertContains(rendered, "/tex/latex.ltx:123")
        assertContains(rendered, "\\def\\section#1{...}")
        assertContains(rendered, "\\def\\section*{...}")
        assertFalse(rendered.contains(ESCAPE))

        val withoutLocation =
            QueryResult.Source(
                Query.Source(ControlSequence("section")),
                SourceExcerpt("\\def\\section{}"),
            )
        val renderedWithout =
            presentation(interactiveRecorder())
                .renderResults(listOf(withoutLocation), options(color = ColorPolicy.NEVER))
        assertTrue(renderedWithout.startsWith("╭─ Source: \\section "))
        assertContains(renderedWithout, "\\def\\section{}")
    }

    @Test
    fun `environment endpoints render as two titled panels`() {
        val result =
            QueryResult.EnvironmentEndpoints(
                query = Query.EnvironmentEndpoints("quote"),
                begin =
                    QueryResult.EnvironmentEndpoint(
                        controlSequence = ControlSequence("quote"),
                        meaning = FactResult.Success("begin"),
                        origin = FactResult.Unsupported("no origin"),
                        source = FactResult.Success(SourceExcerpt("src", SourceLocation("/file.tex", 1))),
                    ),
                end =
                    QueryResult.EnvironmentEndpoint(
                        controlSequence = ControlSequence("endquote"),
                        meaning = FactResult.Success("end"),
                        origin = FactResult.Success(DefinitionOrigin("file.tex", "/file.tex")),
                        source = FactResult.Success(SourceExcerpt("end src")),
                    ),
            )
        val rendered =
            presentation(interactiveRecorder())
                .renderResults(listOf(result), options(color = ColorPolicy.NEVER))

        assertContains(rendered, "╭─ ⚠ Begin: \\quote ")
        assertContains(rendered, "╭─ End: \\endquote ")
        assertContains(rendered, "✓ meaning")
        assertContains(rendered, "◌ origin")
        assertContains(rendered, "✓ source")
        assertContains(rendered, "/file.tex:1")
    }

    @Test
    fun `components panels render ordered selection rows interactively`() {
        val rows =
            componentsTextRows(
                InspectionSession(
                    target = TeXTarget.LaTeX(),
                    documentClass = DocumentClass("article", listOf("11pt")),
                    dependencies = listOf(PackageDependency("amsmath", listOf("fleqn"))),
                ),
            )

        val rendered =
            presentation(interactiveRecorder())
                .renderPanel("Components", rows, options(color = ColorPolicy.NEVER))

        assertTrue(rendered.startsWith("╭─ Components "))
        assertContains(rendered, "class-option")
        assertContains(rendered, "package-option")
        assertContains(rendered, "fleqn")
    }

    @Test
    fun `PGF resolve renders a handler and fact panel with source excerpt`() {
        val result =
            QueryResult.PGFKey(
                query = Query.PGFKey("/key", PGFKeyMode.EXACT),
                handler = ControlSequence("handler"),
                meaning = FactResult.Success("meaning"),
                origin = FactResult.Success(DefinitionOrigin("file.tex", "/file.tex")),
                source = FactResult.Success(SourceExcerpt("\\def\\handler{}", SourceLocation("/file.tex", 4))),
            )
        val rendered =
            presentation(interactiveRecorder())
                .renderResults(listOf(result), options(color = ColorPolicy.NEVER))

        assertTrue(rendered.startsWith("╭─ PGF: /key "))
        assertContains(rendered, "handler")
        assertContains(rendered, "\\handler")
        assertContains(rendered, "✓ meaning")
        assertContains(rendered, "✓ origin")
        assertContains(rendered, "✓ source")
        assertContains(rendered, "/file.tex:4")
        assertContains(rendered, "│ \\def\\handler{}")
    }

    @Test
    fun `definition catalogs render ruled multi-column tables without grid lines`() {
        val definitions =
            listOf(
                QueryResult.DefinitionEntry(
                    ControlSequence("alpha"),
                    "meaning",
                    SourceExcerpt("source", SourceLocation("/tex/defs.sty", 5)),
                ),
                QueryResult.DefinitionEntry(ControlSequence("beta"), null, null),
            )
        val origin = DefinitionOrigin("defs.sty", "/tex/defs.sty")
        listOf(
            DefinitionCatalogDetail.NAMES to listOf("Control sequence"),
            DefinitionCatalogDetail.MEANINGS to listOf("Control sequence", "Meaning"),
            DefinitionCatalogDetail.FULL to listOf("Control sequence", "Meaning", "Source"),
        ).forEach { (detail, headers) ->
            val result =
                QueryResult.DefinitionCatalog(
                    query =
                        Query.DefinitionCatalog(
                            scope = DefinitionCatalogScope.SELECTED_COMPONENTS,
                            visibility = DefinitionVisibility.COMPLETE,
                            detail = detail,
                        ),
                    files = listOf(QueryResult.DefinitionFile(origin, definitions)),
                )
            val rendered =
                presentation(interactiveRecorder())
                    .renderResults(listOf(result), options(color = ColorPolicy.NEVER))
            assertContains(rendered, "file:")
            assertContains(rendered, "/tex/defs.sty")
            headers.forEach { header -> assertContains(rendered, header) }
            assertContains(rendered, "\\alpha")
            assertContains(rendered, "\\beta")
            assertContains(rendered, "─")
            assertFalse(rendered.contains("╭"))
            assertFalse(rendered.contains("│"))
            assertFalse(rendered.contains("├"))
            if (detail == DefinitionCatalogDetail.FULL) {
                assertContains(rendered, "defs.sty:5")
                assertContains(rendered, "source")
            }
        }
    }

    @Test
    fun `empty definition catalogs remain a compact line`() {
        val result =
            QueryResult.DefinitionCatalog(
                Query.DefinitionCatalog(),
                emptyList(),
            )
        val rendered =
            presentation(interactiveRecorder())
                .renderResults(listOf(result), options(color = ColorPolicy.NEVER))
        assertContains(rendered, "catalog:")
        assertContains(rendered, "<empty>")
    }

    @Test
    fun `multi-result batches get subtle headings for simple results`() {
        val results =
            listOf(
                QueryResult.Meaning(Query.Meaning(ControlSequence("alpha")), "one"),
                QueryResult.Value(Query.Value(ControlSequence("beta")), "two"),
                QueryResult.Origin(
                    Query.Origin(ControlSequence("gamma")),
                    DefinitionOrigin("file.tex", "/file.tex"),
                ),
            )
        val rendered =
            presentation(interactiveRecorder())
                .renderResults(results, options(color = ColorPolicy.NEVER))

        assertContains(rendered, "\\alpha\nmeaning: \\alpha → one")
        assertContains(rendered, "\\beta\nvalue: two")
        assertContains(rendered, "\\gamma\norigin: /file.tex")
    }

    @Test
    fun `paths become clickable when the terminal supports hyperlinks`() {
        val result =
            QueryResult.Origin(
                Query.Origin(ControlSequence("section")),
                DefinitionOrigin("file.tex", "/tex/file.tex"),
            )
        val linked =
            presentation(interactiveRecorder(hyperlinks = true))
                .renderResults(listOf(result), options(color = ColorPolicy.ALWAYS))
        assertContains(linked, "/tex/file.tex")
        assertContains(linked, "\u001B]8;;")

        val plain =
            presentation(interactiveRecorder(hyperlinks = true))
                .renderResults(
                    listOf(result),
                    options(color = ColorPolicy.NEVER),
                )
        assertEquals("origin: /tex/file.tex", plain)

        val noLink =
            presentation(interactiveRecorder(hyperlinks = false))
                .renderResults(listOf(result), options(color = ColorPolicy.ALWAYS))
        assertFalse(noLink.contains("\u001B]8;;"))
    }

    @Test
    fun `interactive diagnostics render as a compact failure panel`() {
        val diagnostics =
            listOf(
                InspectionDiagnostic(InspectionFailureKind.NOT_FOUND, "absent", null),
                InspectionDiagnostic(InspectionFailureKind.MISSING_ASSET, "missing", null),
            )
        val rendered =
            presentation(interactiveRecorder())
                .renderDiagnostics(diagnostics, options(color = ColorPolicy.NEVER))

        assertTrue(rendered.startsWith("╭─ ✗ Failure "))
        assertContains(rendered, "failure (not-found): absent")
        assertContains(rendered, "failure (missing-asset): missing")
        assertFalse(rendered.contains(ESCAPE))

        val colored =
            presentation(interactiveRecorder())
                .renderDiagnostics(diagnostics, options(color = ColorPolicy.ALWAYS))
        assertContains(colored, ESCAPE)

        val ascii =
            presentation(interactiveRecorder())
                .renderDiagnostics(
                    diagnostics,
                    options(color = ColorPolicy.NEVER, unicode = UnicodePolicy.NEVER),
                )
        assertTrue(ascii.startsWith("+- x Failure "))
    }

    @Test
    fun `non-interactive and JSON diagnostics stay stable`() {
        val diagnostics = listOf(InspectionDiagnostic(InspectionFailureKind.NOT_FOUND, "absent", null))
        val pipe =
            presentation(pipeRecorder())
                .renderDiagnostics(diagnostics, options(color = ColorPolicy.NEVER))
        assertEquals("failure (not-found): absent", pipe)

        val json =
            presentation(interactiveRecorder())
                .renderDiagnostics(diagnostics, options(output = OutputFormat.JSON))
        assertEquals("failure (not-found): absent", json)

        val empty =
            presentation(interactiveRecorder())
                .renderDiagnostics(emptyList(), options())
        assertEquals("", empty)
    }

    @Test
    fun `long panel values wrap within the terminal width`() {
        val rows =
            listOf(
                "description" to
                    "a long description that should wrap cleanly inside the rounded panel " +
                    "instead of running far past the terminal width",
            )
        val rendered =
            presentation(interactiveRecorder(width = 40))
                .renderPanel("Metadata", rows, options(color = ColorPolicy.NEVER))
        val lines = rendered.lines()
        assertTrue(lines.size > 3)
        assertTrue(lines.all { line -> line.length <= 40 }, "lines=$lines")
        assertTrue(lines.first().startsWith("╭─ Metadata "))
        assertTrue(lines.last().endsWith("╯"))
    }

    @Test
    fun `rich JSON mode never emits styling or panels`() {
        val result = QueryResult.Meaning(Query.Meaning(ControlSequence("foo")), "bar")
        val rendered =
            presentation(interactiveRecorder())
                .renderResults(
                    listOf(result),
                    options(output = OutputFormat.JSON, color = ColorPolicy.ALWAYS),
                )
        assertEquals("meaning: \\foo -> bar", rendered)

        val metadata =
            QueryResult.ComponentMetadata(
                Query.ComponentMetadata("amsmath", ComponentKind.PACKAGE),
                "3.5",
                null,
                null,
                null,
            )
        assertEquals(
            "",
            presentation(interactiveRecorder())
                .renderPanel("ignored", emptyList(), options(output = OutputFormat.JSON)),
        )
        val metadataRendered =
            presentation(interactiveRecorder())
                .renderResults(listOf(metadata), options(output = OutputFormat.JSON, color = ColorPolicy.ALWAYS))
        assertContains(metadataRendered, "version: 3.5")
        assertFalse(metadataRendered.contains(ESCAPE))
        assertFalse(metadataRendered.contains("╭"))
    }

    @Test
    fun `successful inspect panels omit partial markers and render every fact state`() {
        val result =
            QueryResult.Inspect(
                query = Query.Inspect(ControlSequence("section")),
                meaning = FactResult.Success("meaning"),
                value = FactResult.Success("value"),
                origin = FactResult.Success(DefinitionOrigin("file.tex", "/tex/file.tex")),
                source = FactResult.Success(SourceExcerpt("source")),
            )
        val rendered =
            presentation(interactiveRecorder())
                .renderResults(listOf(result), options(color = ColorPolicy.NEVER))

        assertTrue(rendered.startsWith("╭─ Inspect: \\section "))
        assertContains(rendered, "✓ meaning")
        assertContains(rendered, "✓ value")
        assertContains(rendered, "✓ origin")
        assertContains(rendered, "✓ source")
        assertFalse(rendered.contains("⚠"))
        assertFalse(rendered.contains("✗"))
    }

    @Test
    @Suppress("LongMethod")
    fun `value failure and source failure result blocks are covered`() {
        val results =
            listOf(
                QueryResult.Value(Query.Value(ControlSequence("foo")), "value"),
                QueryResult.Failure(
                    Query.Meaning(ControlSequence("bar")),
                    InspectionDiagnostic(InspectionFailureKind.NOT_FOUND, "absent", null),
                ),
            )
        val rendered =
            presentation(interactiveRecorder())
                .renderResults(results, options(color = ColorPolicy.NEVER))
        assertContains(rendered, "value: value")
        assertContains(rendered, "failure (not-found): absent")

        val failingInspect =
            QueryResult.Inspect(
                query = Query.Inspect(ControlSequence("section")),
                meaning = FactResult.Success("meaning"),
                value =
                    FactResult.Failure(
                        InspectionDiagnostic(InspectionFailureKind.TOOL_ERROR, "broken", null),
                    ),
                origin =
                    FactResult.Failure(
                        InspectionDiagnostic(InspectionFailureKind.NOT_FOUND, "origin absent", null),
                    ),
                source =
                    FactResult.Failure(
                        InspectionDiagnostic(InspectionFailureKind.NOT_FOUND, "source absent", null),
                    ),
            )
        val inspect =
            presentation(interactiveRecorder())
                .renderResults(listOf(failingInspect), options(color = ColorPolicy.NEVER))
        assertContains(inspect, "✗ value")
        assertContains(inspect, "✗ origin")
        assertContains(inspect, "✗ source")

        val failedEnvironment =
            QueryResult.EnvironmentEndpoints(
                query = Query.EnvironmentEndpoints("quote"),
                begin =
                    QueryResult.EnvironmentEndpoint(
                        ControlSequence("quote"),
                        FactResult.Failure(
                            InspectionDiagnostic(InspectionFailureKind.TOOL_ERROR, "bad", null),
                        ),
                        FactResult.Success(DefinitionOrigin("file.tex", "/file.tex")),
                        FactResult.Success(SourceExcerpt("src")),
                    ),
                end =
                    QueryResult.EnvironmentEndpoint(
                        ControlSequence("endquote"),
                        FactResult.Success("end"),
                        FactResult.Success(DefinitionOrigin("file.tex", "/file.tex")),
                        FactResult.Success(SourceExcerpt("end")),
                    ),
            )
        val environment =
            presentation(interactiveRecorder())
                .renderResults(listOf(failedEnvironment), options(color = ColorPolicy.NEVER))
        assertContains(environment, "╭─ ✗ Begin: \\quote ")
        assertContains(environment, "✗ meaning")
    }

    @Test
    fun `PGF partial and failure facts tint the panel and title`() {
        val unsupported =
            QueryResult.PGFKey(
                query = Query.PGFKey("/key", PGFKeyMode.COMMON),
                handler = ControlSequence("handler"),
                meaning = FactResult.Unsupported("no meaning"),
                origin = FactResult.Success(DefinitionOrigin("file.tex", "/file.tex")),
                source = FactResult.Success(SourceExcerpt("source")),
            )
        val partial =
            presentation(interactiveRecorder())
                .renderResults(listOf(unsupported), options(color = ColorPolicy.NEVER))
        assertTrue(partial.startsWith("╭─ ⚠ PGF: /key "))
        assertContains(partial, "◌ meaning")
        assertContains(partial, "✓ source")

        val failed =
            QueryResult.PGFKey(
                query = Query.PGFKey("/key", PGFKeyMode.EXACT),
                handler = ControlSequence("handler"),
                meaning =
                    FactResult.Failure(
                        InspectionDiagnostic(InspectionFailureKind.TOOL_ERROR, "bad", null),
                    ),
                origin = FactResult.Unsupported("no origin"),
                source =
                    FactResult.Failure(
                        InspectionDiagnostic(InspectionFailureKind.NOT_FOUND, "absent", null),
                    ),
            )
        val renderedFailure =
            presentation(interactiveRecorder())
                .renderResults(listOf(failed), options(color = ColorPolicy.NEVER))
        assertTrue(renderedFailure.startsWith("╭─ ✗ PGF: /key "))
        assertContains(renderedFailure, "✗ meaning")
        assertContains(renderedFailure, "◌ origin")
        assertContains(renderedFailure, "✗ source")
    }

    @Test
    fun `source hyperlinks combine dim styling with clickable file locations`() {
        val result =
            QueryResult.Source(
                Query.Source(ControlSequence("section")),
                SourceExcerpt("\\def\\section{}", SourceLocation("/tex/file.tex", 12)),
            )
        val linked =
            presentation(interactiveRecorder(hyperlinks = true))
                .renderResults(listOf(result), options(color = ColorPolicy.ALWAYS))
        assertContains(linked, "/tex/file.tex:12")
        assertContains(linked, "\u001B]8;;")
        assertContains(linked, "\u001B[2m")

        val plain =
            presentation(interactiveRecorder())
                .renderResults(listOf(result), options(color = ColorPolicy.ALWAYS))
        assertContains(plain, "/tex/file.tex:12")
        assertFalse(plain.contains("\u001B]8;;"))
    }

    @Test
    fun `catalog full source without a location still renders the excerpt`() {
        val result =
            QueryResult.DefinitionCatalog(
                query = Query.DefinitionCatalog(detail = DefinitionCatalogDetail.FULL),
                files =
                    listOf(
                        QueryResult.DefinitionFile(
                            DefinitionOrigin("defs.sty", "/tex/defs.sty"),
                            listOf(
                                QueryResult.DefinitionEntry(
                                    ControlSequence("alpha"),
                                    "meaning",
                                    SourceExcerpt("source text"),
                                ),
                            ),
                        ),
                    ),
            )
        val rendered =
            presentation(interactiveRecorder())
                .renderResults(listOf(result), options(color = ColorPolicy.NEVER))
        assertContains(rendered, "source text")
        assertContains(rendered, "\\alpha")
    }

    @Test
    @Suppress("LongMethod")
    fun `golden snapshots cover decorated ASCII pipe and JSON modes`() {
        val rows = listOf("version" to "0.9.0", "backend" to "texdef", "available" to "true")
        val presentation = presentation(interactiveRecorder())
        val decorated = presentation.renderPanel("Version", rows, options(color = ColorPolicy.NEVER))
        assertEquals(
            """
            ╭─ Version ─────────╮
            │ version    0.9.0  │
            │ backend    texdef │
            │ available  true   │
            ╰───────────────────╯
            """.trimIndent(),
            decorated,
        )

        val ascii =
            presentation.renderPanel(
                "Version",
                rows,
                options(color = ColorPolicy.NEVER, unicode = UnicodePolicy.NEVER),
            )
        assertEquals(
            """
            +- Version ---------+
            | version    0.9.0  |
            | backend    texdef |
            | available  true   |
            +-------------------+
            """.trimIndent(),
            ascii,
        )

        val inspect =
            QueryResult.Inspect(
                query = Query.Inspect(ControlSequence("section")),
                meaning = FactResult.Success("meaning"),
                value = FactResult.Unsupported("value unavailable"),
                origin =
                    FactResult.Failure(
                        InspectionDiagnostic(InspectionFailureKind.NOT_FOUND, "origin absent", null),
                    ),
                source =
                    FactResult.Success(
                        SourceExcerpt("\\def\\section{}", SourceLocation("/tex/base.ltx", 123)),
                    ),
            )
        assertEquals(
            """
            ╭─ ✗ Inspect: \section ─────────────────────────╮
            │ ✓ meaning  meaning                            │
            │ ◌ value    unsupported (value unavailable)    │
            │ ✗ origin   failure (not-found): origin absent │
            │ ✓ source   /tex/base.ltx:123                  │
            │            │ \def\section{}                   │
            ╰───────────────────────────────────────────────╯
            """.trimIndent(),
            presentation.renderResults(listOf(inspect), options(color = ColorPolicy.NEVER)),
        )

        val meaning = QueryResult.Meaning(Query.Meaning(ControlSequence("foo")), "macro:->foo")
        val pipe = presentation(pipeRecorder())
        assertEquals(
            "meaning: \\foo -> macro:->foo",
            pipe.renderResults(listOf(meaning), options(color = ColorPolicy.NEVER)),
        )
        assertEquals(
            "meaning: \\foo -> macro:->foo",
            presentation.renderResults(
                listOf(meaning),
                options(output = OutputFormat.JSON, color = ColorPolicy.ALWAYS),
            ),
        )
        assertEquals(
            """{"schemaVersion":1,"status":"success"}""",
            presentation.renderText(
                """{"schemaVersion":1,"status":"success"}""",
                options(output = OutputFormat.JSON, color = ColorPolicy.ALWAYS),
            ),
        )
    }

    @Test
    fun `interactive simple results wrap with hanging indentation by default`() {
        val payload = (1..8).joinToString(" ") { index -> "segment$index" }
        val meaning =
            QueryResult.Meaning(
                Query.Meaning(ControlSequence("foo")),
                payload,
            )
        val renderedMeaning =
            presentation(interactiveRecorder(width = 40))
                .renderResults(listOf(meaning), options(color = ColorPolicy.NEVER, unicode = UnicodePolicy.ALWAYS))
        val meaningLines = renderedMeaning.lines()
        assertTrue(meaningLines.size > 1)
        assertTrue(meaningLines.all { line -> line.length <= 40 }, "lines=$meaningLines")
        assertTrue(meaningLines.drop(1).all { line -> line.startsWith(" ".repeat(16)) }, "lines=$meaningLines")
        assertTrue(meaningLines.dropLast(1).all { line -> line.endsWith("↵") }, "lines=$meaningLines")
        assertTrue(!meaningLines.last().endsWith("↵"), "lines=$meaningLines")
        assertContains(renderedMeaning, "segment8")

        val value = QueryResult.Value(Query.Value(ControlSequence("hsize")), payload)
        val renderedValue =
            presentation(interactiveRecorder(width = 40))
                .renderResults(listOf(value), options(color = ColorPolicy.NEVER, unicode = UnicodePolicy.ALWAYS))
        val valueLines = renderedValue.lines()
        assertTrue(valueLines.size > 1)
        assertTrue(valueLines.drop(1).all { line -> line.startsWith(" ".repeat(7)) }, "lines=$valueLines")
        assertTrue(valueLines.dropLast(1).all { line -> line.endsWith("↵") }, "lines=$valueLines")
        assertContains(renderedValue, "segment8")

        val origin =
            QueryResult.Origin(
                Query.Origin(ControlSequence("section")),
                DefinitionOrigin("article.cls", "/tex/latex/base/".repeat(4) + "article.cls"),
            )
        val renderedOrigin =
            presentation(interactiveRecorder(width = 40))
                .renderResults(listOf(origin), options(color = ColorPolicy.NEVER, unicode = UnicodePolicy.ALWAYS))
        val originLines = renderedOrigin.lines()
        assertTrue(originLines.size > 1)
        assertTrue(originLines.drop(1).all { line -> line.startsWith(" ".repeat(8)) }, "lines=$originLines")
        assertTrue(originLines.dropLast(1).all { line -> line.endsWith("↵") }, "lines=$originLines")
        assertContains(renderedOrigin, "article.cls")
    }

    @Test
    fun `wrap marker policy and unicode fallback control continuation markers`() {
        val payload = (1..8).joinToString(" ") { index -> "segment$index" }
        val meaning = QueryResult.Meaning(Query.Meaning(ControlSequence("foo")), payload)

        val hidden =
            presentation(interactiveRecorder(width = 40))
                .renderResults(
                    listOf(meaning),
                    options(
                        color = ColorPolicy.NEVER,
                        unicode = UnicodePolicy.ALWAYS,
                        wrapMarker = false,
                    ),
                )
        val hiddenLines = hidden.lines()
        assertTrue(hiddenLines.size > 1)
        assertTrue(hiddenLines.none { line -> line.contains("↵") || line.contains("...") }, "lines=$hiddenLines")

        val ascii =
            presentation(interactiveRecorder(width = 40))
                .renderResults(
                    listOf(meaning),
                    options(color = ColorPolicy.NEVER, unicode = UnicodePolicy.NEVER),
                )
        val asciiLines = ascii.lines()
        assertTrue(asciiLines.dropLast(1).all { line -> line.endsWith("...") }, "lines=$asciiLines")

        val colored =
            presentation(interactiveRecorder(width = 40))
                .renderResults(
                    listOf(meaning),
                    options(color = ColorPolicy.ALWAYS, unicode = UnicodePolicy.ALWAYS),
                )
        assertTrue(colored.contains("\u001B["), "rendered=$colored")
        assertTrue(coloredLinesWithoutAnsiEndWithMarker(colored), "rendered=$colored")
    }

    private fun coloredLinesWithoutAnsiEndWithMarker(rendered: String): Boolean {
        val lines = rendered.lines()
        return lines.dropLast(1).all { line -> stripAnsi(line).endsWith("↵") }
    }

    @Test
    fun `wrap never keeps simple results on one line`() {
        val payload = (1..8).joinToString(" ") { index -> "segment$index" }
        val meaning = QueryResult.Meaning(Query.Meaning(ControlSequence("foo")), payload)
        val rendered =
            presentation(interactiveRecorder(width = 40))
                .renderResults(listOf(meaning), options(color = ColorPolicy.NEVER, wrap = WrapPolicy.NEVER))

        assertEquals("meaning: \\foo → $payload", stripAnsi(rendered))
        assertEquals(1, rendered.lines().size)
    }

    @Test
    fun `meaning and value payloads keep plain text when colour is enabled`() {
        val meaning =
            QueryResult.Meaning(
                Query.Meaning(ControlSequence("par")),
                "\\protected\\long macro:->\\par",
            )
        val rendered =
            presentation(interactiveRecorder())
                .renderResults(listOf(meaning), options(color = ColorPolicy.ALWAYS))
        assertFalse(rendered.contains("\u001B[2m"))
        assertEquals("meaning: \\par → \\protected\\long macro:->\\par", stripAnsi(rendered))

        val value = QueryResult.Value(Query.Value(ControlSequence("hsize")), "345.0pt")
        val renderedValue =
            presentation(interactiveRecorder())
                .renderResults(listOf(value), options(color = ColorPolicy.ALWAYS))
        assertFalse(renderedValue.contains("\u001B[2m"))
        assertEquals("value: 345.0pt", stripAnsi(renderedValue))
    }

    @Test
    fun `inspect wraps long facts inside the width cap and preserves continuation indentation`() {
        val meaning = "macro:->" + (1..14).joinToString(" ") { token -> "token$token" }
        val result =
            QueryResult.Inspect(
                query = Query.Inspect(ControlSequence("section")),
                meaning = FactResult.Success(meaning),
                value = FactResult.Success("value"),
                origin =
                    FactResult.Success(
                        DefinitionOrigin(
                            "article.cls",
                            "/home/texlive/2026/texmf-dist/tex/latex/base/" +
                                "nested/".repeat(6) +
                                "article.cls",
                        ),
                    ),
                source =
                    FactResult.Success(
                        SourceExcerpt(
                            "\\newcommand\\section{\\@startsection {section}}",
                            SourceLocation("article.cls", 302),
                        ),
                    ),
            )
        val rendered =
            presentation(interactiveRecorder(width = 140))
                .renderResults(listOf(result), options(color = ColorPolicy.NEVER))
        val lines = rendered.lines()
        assertTrue(lines.all { line -> line.length <= 100 }, "lines=$lines")
        assertContains(rendered, "token14")
        assertTrue(lines.any { line -> line.startsWith("│            token") }, "lines=$lines")
        assertTrue(
            lines.any { line -> line.startsWith("│ " + " ".repeat(11)) && line.contains("article.cls") },
            "lines=$lines",
        )
    }

    @Test
    fun `definition catalog tables keep full cells within the width limit`() {
        val definitions =
            listOf(
                QueryResult.DefinitionEntry(
                    ControlSequence("section"),
                    "macro:->\\@startsection {section} with several words to wrap cleanly",
                    SourceExcerpt(
                        "\\newcommand\\section{}",
                        SourceLocation("/home/tex/latex/base/article.cls", 302),
                    ),
                ),
                QueryResult.DefinitionEntry(
                    ControlSequence("subsection"),
                    "macro:->\\@startsection {subsection}",
                    SourceExcerpt("\\def\\subsection{}", SourceLocation("/tex/article.cls", 310)),
                ),
            )
        val result =
            QueryResult.DefinitionCatalog(
                query = Query.DefinitionCatalog(detail = DefinitionCatalogDetail.FULL),
                files =
                    listOf(
                        QueryResult.DefinitionFile(
                            DefinitionOrigin("article.cls", "/home/tex/latex/base/article.cls"),
                            definitions,
                        ),
                    ),
            )
        val rendered =
            presentation(interactiveRecorder(width = 100))
                .renderResults(listOf(result), options(color = ColorPolicy.NEVER))
        val lines = rendered.lines()
        assertTrue(lines.all { line -> line.length <= 100 }, "lines=$lines")
        assertContains(rendered, "Control sequence")
        assertContains(rendered, "Meaning")
        assertContains(rendered, "Source")
        assertContains(rendered, "\\section")
        assertContains(rendered, "\\subsection")
        assertContains(rendered, "/home/tex/latex/base/article.cls:302")
        assertContains(rendered, "\\newcommand\\section{}")
        assertContains(rendered, "wrap")
        assertContains(rendered, "─")

        val colored =
            presentation(interactiveRecorder(width = 100))
                .renderResults(listOf(result), options(color = ColorPolicy.ALWAYS))
        assertTrue(colored.lines().all { line -> TerminalText.visibleWidth(line) <= 100 })
    }

    private fun presentation(
        recorder: TerminalRecorder,
        environment: Map<String, String> = emptyMap(),
        outputEncoding: TerminalEncoding = Utf8TerminalEncoding,
        streamsAdapted: Boolean = false,
        sourceContextReader: SourceContextReader = SourceContextReader { _, _ -> null },
    ): MordantCliPresentation =
        MordantCliPresentation(
            environment = MapCliEnvironment(environment),
            terminalInterface = recorder,
            animationDelayMillis = 5,
            initialDelayMillis = 5,
            outputEncoding = outputEncoding,
            streamsAdapted = streamsAdapted,
            sourceContextReader = sourceContextReader,
        )

    @Suppress("LongParameterList")
    private fun options(
        output: OutputFormat = OutputFormat.TEXT,
        color: ColorPolicy = ColorPolicy.AUTO,
        unicode: UnicodePolicy = UnicodePolicy.AUTO,
        wrap: WrapPolicy = WrapPolicy.AUTO,
        wrapMarker: Boolean = true,
    ): ResolvedGlobalOptions =
        ResolvedGlobalOptions(
            backend = BackendChoice.TEXDEF,
            output = output,
            color = color,
            unicode = unicode,
            wrap = wrap,
            wrapMarker = wrapMarker,
            jobs = 1,
        )

    private fun interactiveRecorder(
        width: Int = 80,
        hyperlinks: Boolean = false,
    ): TerminalRecorder =
        TerminalRecorder(
            ansiLevel = AnsiLevel.TRUECOLOR,
            width = width,
            height = 24,
            hyperlinks = hyperlinks,
            outputInteractive = true,
            inputInteractive = true,
            supportsAnsiCursor = false,
        )

    private fun pipeRecorder(): TerminalRecorder =
        TerminalRecorder(
            ansiLevel = AnsiLevel.NONE,
            width = 80,
            height = 24,
            hyperlinks = false,
            outputInteractive = false,
            inputInteractive = false,
            supportsAnsiCursor = false,
        )

    private fun stripAnsi(text: String): String = ANSI_STRIP.replace(text, "")

    private companion object {
        const val ESCAPE: String = "\u001B["
        val ANSI_STRIP = Regex("\u001B\\[[0-9;]*m")
    }
}
