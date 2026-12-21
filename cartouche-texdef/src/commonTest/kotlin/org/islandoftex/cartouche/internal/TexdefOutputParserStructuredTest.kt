// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.internal

import org.islandoftex.cartouche.ComponentKind
import org.islandoftex.cartouche.ControlSequence
import org.islandoftex.cartouche.DefinitionCatalogDetail
import org.islandoftex.cartouche.DefinitionCatalogScope
import org.islandoftex.cartouche.DefinitionVisibility
import org.islandoftex.cartouche.FactResult
import org.islandoftex.cartouche.InspectionFailureKind
import org.islandoftex.cartouche.InspectionSession
import org.islandoftex.cartouche.PGFKeyMode
import org.islandoftex.cartouche.PackageDependency
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.QueryResult
import org.islandoftex.cartouche.TeXTarget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class TexdefOutputParserStructuredTest {
    @Test
    fun `environment endpoints keep both meanings`() {
        val query = Query.EnvironmentEndpoints("quote")
        val result =
            parse(
                query,
                standardOutput =
                    "\\quote:\nmacro:->\\list{}{}\n\n" +
                        "\\endquote:\n\\long macro:->\\endlist\n\n",
            )

        val endpoints = assertIs<QueryResult.EnvironmentEndpoints>(result)
        assertEquals("quote", endpoints.begin.controlSequence.name)
        assertEquals("endquote", endpoints.end.controlSequence.name)
        assertEquals(
            "macro:->\\list{}{}",
            assertIs<FactResult.Success<String>>(endpoints.begin.meaning).value,
        )
        assertEquals(
            "\\long macro:->\\endlist",
            assertIs<FactResult.Success<String>>(endpoints.end.meaning).value,
        )
    }

    @Test
    fun `an undefined environment endpoint is not found`() {
        val result =
            parse(
                Query.EnvironmentEndpoints("missing"),
                standardOutput =
                    "\\missing:\nundefined\n\n" +
                        "\\endmissing:\nundefined\n\n",
            )

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.NOT_FOUND, failure.diagnostic.kind)
    }

    @Test
    fun `common and exact PGF modes expose their handler names`() {
        val common =
            assertIs<QueryResult.PGFKey>(
                parse(
                    Query.PGFKey("tikz/draw"),
                    standardOutput = "\\pgfk@tikz/draw/.@cmd:\nmacro:->handler\n\n",
                ),
            )
        val exact =
            assertIs<QueryResult.PGFKey>(
                parse(
                    Query.PGFKey("tikz/draw/.@cmd", PGFKeyMode.EXACT),
                    standardOutput = "\\pgfk@tikz/draw/.@cmd:\nmacro:->handler\n\n",
                ),
            )

        assertEquals("pgfk@tikz/draw/.@cmd", common.handler.name)
        assertEquals("pgfk@tikz/draw/.@cmd", exact.handler.name)
    }

    @Test
    fun `an unusable PGF key path is not found`() {
        val result =
            parse(
                Query.PGFKey("draw color"),
                standardOutput = "\\pgfk@draw color/.@cmd:\nmacro:->handler\n\n",
            )

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.NOT_FOUND, failure.diagnostic.kind)
    }

    @Test
    fun `an undefined PGF handler is not found`() {
        val result =
            parse(
                Query.PGFKey("missing"),
                standardOutput = "\\pgfk@missing/.@cmd:\nundefined\n\n",
            )

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.NOT_FOUND, failure.diagnostic.kind)
    }

    @Test
    fun `an invalid origin path is malformed output`() {
        val result =
            parse(
                request("section", TestKind.ORIGIN),
                standardOutput = "\\section first defined in \"/\".\n",
            )

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.MALFORMED_OUTPUT, failure.diagnostic.kind)
    }

    @Test
    fun `an incomplete origin marker is malformed output`() {
        val result =
            parse(
                request("section", TestKind.ORIGIN),
                standardOutput = "\\section first defined in \"/tex/base/latex.ltx\"\n",
            )

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.MALFORMED_OUTPUT, failure.diagnostic.kind)
    }

    @Test
    fun `unportable definition names are skipped while portable entries remain`() {
        val result =
            parse(
                Query.DefinitionCatalog(detail = DefinitionCatalogDetail.MEANINGS),
                standardOutput =
                    "Defined by file 'amsmath.sty':\n" +
                        "\\\\acute: \\relax\n" +
                        "\\invalid name: macro:->meaning\n" +
                        "\\acute: macro:->\\protect \\acute  \n" +
                        "\\section: macro:->\\@startsection \n",
            )

        val catalog = assertIs<QueryResult.DefinitionCatalog>(result)
        val definitions = catalog.files.single().definitions
        assertEquals(listOf("acute", "section"), definitions.map { it.controlSequence.name })
        val acute = definitions.single { definition -> definition.controlSequence.name == "acute" }
        assertEquals("macro:->\\protect \\acute", acute.meaning?.trim())
    }

    @Test
    fun `an invalid definition catalog path is malformed output`() {
        val result =
            parse(
                Query.DefinitionCatalog(),
                standardOutput =
                    "Defined by file '/':\n" +
                        "\\visible: macro:->meaning\n",
            )

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.MALFORMED_OUTPUT, failure.diagnostic.kind)
    }

    @Test
    fun `a definition catalog keeps files meanings and visibility`() {
        val query =
            Query.DefinitionCatalog(
                scope = DefinitionCatalogScope.SELECTED_COMPONENTS,
                visibility = DefinitionVisibility.USER_LEVEL,
                detail = DefinitionCatalogDetail.MEANINGS,
                ignoredCommands = setOf(ControlSequence("ignored")),
                ignoredPatterns = listOf("^private"),
            )
        val result =
            parse(
                query,
                standardOutput =
                    "Defined by file 'xspace.sty':\n" +
                        "\\visible: macro:->meaning\n" +
                        "\\@internal: macro:->internal\n" +
                        "\\ignored: macro:->ignored\n" +
                        "\\privateThing: macro:->private\n",
            )

        val catalog = assertIs<QueryResult.DefinitionCatalog>(result)
        val definitions = catalog.files.single().definitions
        assertEquals(listOf("visible"), definitions.map { it.controlSequence.name })
        assertEquals("macro:->meaning", definitions.single().meaning)
    }

    @Test
    fun `component metadata is parsed from a provides declaration`() {
        val query = Query.ComponentMetadata("xspace", ComponentKind.PACKAGE)
        val result =
            parse(
                query,
                standardOutput =
                    "Package: xspace 2021/10/13 v1.3.0 " +
                        "Provides LaTeX package xspace\n",
            )

        val metadata = assertIs<QueryResult.ComponentMetadata>(result)
        assertEquals("1.3.0", metadata.version)
        assertEquals("2021/10/13", metadata.date)
        assertEquals("LaTeX package xspace", metadata.description)
        assertEquals(null, metadata.file)
    }

    @Test
    fun `component metadata accepts labeled output and a file path`() {
        val query = Query.ComponentMetadata("article", ComponentKind.CLASS)
        val result =
            parse(
                query,
                standardOutput =
                    "Document Class: article\n" +
                        "Version: 1.4l\n" +
                        "Date: 2025/01/01\n" +
                        "Description: Standard LaTeX document class\n" +
                        "File: /tex/base/article.cls\n",
            )

        val metadata = assertIs<QueryResult.ComponentMetadata>(result)
        assertEquals("1.4l", metadata.version)
        assertEquals("2025/01/01", metadata.date)
        assertEquals("Standard LaTeX document class", metadata.description)
        assertEquals("/tex/base/article.cls", metadata.file?.path)
        assertEquals("article.cls", metadata.file?.fileName)
    }

    @Test
    fun `missing component metadata is not found`() {
        val result =
            parse(
                Query.ComponentMetadata("missing", ComponentKind.PACKAGE),
                standardOutput = "Package: other 2020/01/01 v1.0 Other package\n",
            )

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.NOT_FOUND, failure.diagnostic.kind)
    }

    @Test
    fun `a zero-exit missing package is classified before the compile error`() {
        val session =
            InspectionSession(
                target = TeXTarget.LaTeX(),
                dependencies = listOf(PackageDependency("missing")),
            )

        val result =
            parse(
                Query.Meaning(ControlSequence("section")),
                standardError =
                    ":\nCompile error: LaTeX Error: File `missing.sty' not found.",
                session = session,
            )

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.MISSING_ASSET, failure.diagnostic.kind)
    }

    @Test
    fun `component metadata parses a package filename answer`() {
        val result =
            parse(
                Query.ComponentMetadata("xspace", ComponentKind.PACKAGE),
                standardOutput =
                    "xspace.sty: 2021/10/13 v1.3.0 LaTeX package xspace\n",
            )

        val metadata = assertIs<QueryResult.ComponentMetadata>(result)
        assertEquals("1.3.0", metadata.version)
        assertEquals("2021/10/13", metadata.date)
        assertEquals("LaTeX package xspace", metadata.description)
        assertEquals("xspace.sty", metadata.file?.fileName)
    }

    @Test
    fun `component metadata parses a class filename answer`() {
        val result =
            parse(
                Query.ComponentMetadata("article", ComponentKind.CLASS),
                standardOutput =
                    "article.cls: 2025/01/01 v1.4l Standard LaTeX document class\n",
            )

        val metadata = assertIs<QueryResult.ComponentMetadata>(result)
        assertEquals("1.4l", metadata.version)
        assertEquals("2025/01/01", metadata.date)
        assertEquals("Standard LaTeX document class", metadata.description)
        assertEquals("article.cls", metadata.file?.fileName)
    }

    @Test
    fun `component metadata parses a braced filename answer`() {
        val result =
            parse(
                Query.ComponentMetadata("xspace", ComponentKind.PACKAGE),
                standardOutput = "{xspace}.sty: 2021/10/13 v1.3.0 Package xspace\n",
            )

        val metadata = assertIs<QueryResult.ComponentMetadata>(result)
        assertEquals("1.3.0", metadata.version)
        assertEquals("Package xspace", metadata.description)
    }

    @Test
    fun `a package metadata query rejects a class-only answer`() {
        val result =
            parse(
                Query.ComponentMetadata("shared", ComponentKind.PACKAGE),
                standardOutput = "Document Class: shared 2021/01/01 v2.0 Class metadata\n",
            )

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.NOT_FOUND, failure.diagnostic.kind)
    }

    @Test
    fun `a class metadata query rejects a package-only answer`() {
        val result =
            parse(
                Query.ComponentMetadata("shared", ComponentKind.CLASS),
                standardOutput = "Package: shared 2020/01/01 v1.0 Package metadata\n",
            )

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.NOT_FOUND, failure.diagnostic.kind)
    }

    @Test
    fun `component metadata requires an exact component name`() {
        val result =
            parse(
                Query.ComponentMetadata("foo", ComponentKind.PACKAGE),
                standardOutput =
                    "Package: foobar 2020/01/01 v1.0 Other package\n",
            )

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.NOT_FOUND, failure.diagnostic.kind)
    }

    @Test
    fun `component metadata selects a same-named component by kind`() {
        val output =
            "Package: shared 2020/01/01 v1.0\n" +
                "Description: Package metadata\n" +
                "Document Class: shared 2021/01/01 v2.0\n" +
                "Description: Class metadata\n"

        val packageMetadata =
            assertIs<QueryResult.ComponentMetadata>(
                parse(
                    Query.ComponentMetadata("shared", ComponentKind.PACKAGE),
                    standardOutput = output,
                ),
            )
        val classMetadata =
            assertIs<QueryResult.ComponentMetadata>(
                parse(
                    Query.ComponentMetadata("shared", ComponentKind.CLASS),
                    standardOutput = output,
                ),
            )

        assertEquals("1.0", packageMetadata.version)
        assertEquals("Package metadata", packageMetadata.description)
        assertEquals("2.0", classMetadata.version)
        assertEquals("Class metadata", classMetadata.description)
    }

    @Test
    fun `a source answer without file metadata keeps an optional location`() {
        val result =
            parse(
                request("section", TestKind.SOURCE),
                standardOutput = "\\section:\n\\newcommand\\section{}\n",
            )

        val source = assertIs<QueryResult.Source>(result)
        assertEquals("\\newcommand\\section{}", source.excerpt.text)
        assertEquals(null, source.excerpt.location)
    }

    @Test
    fun `a composite inspect query cannot be parsed directly`() {
        val result = parse(Query.Inspect(ControlSequence("section")))

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.TOOL_ERROR, failure.diagnostic.kind)
        assertTrue(failure.diagnostic.message.contains("composite"))
    }

    @Test
    fun `a definition catalog keeps multiple files and name-only entries`() {
        val query =
            Query.DefinitionCatalog(
                visibility = DefinitionVisibility.COMPLETE,
                detail = DefinitionCatalogDetail.NAMES,
            )
        val result =
            parse(
                query,
                standardOutput =
                    "Defined by file 'first.sty':\n" +
                        "\\visible: macro:->meaning\n" +
                        "\\plain\n" +
                        "Defined by file 'second.sty':\n" +
                        "\\other: macro:->other\n",
            )

        val catalog = assertIs<QueryResult.DefinitionCatalog>(result)
        assertEquals(listOf("first.sty", "second.sty"), catalog.files.map { it.origin.fileName })
        assertEquals(
            listOf("plain", "visible"),
            catalog.files
                .first()
                .definitions
                .map { it.controlSequence.name },
        )
        assertEquals(
            null,
            catalog.files
                .first()
                .definitions
                .first()
                .meaning,
        )
        assertEquals(
            "other",
            catalog.files
                .last()
                .definitions
                .single()
                .controlSequence.name,
        )
    }

    @Test
    fun `definition catalog files and definitions have deterministic order`() {
        val result =
            parse(
                Query.DefinitionCatalog(detail = DefinitionCatalogDetail.NAMES),
                standardOutput =
                    "Defined by file '/tex/zzz.sty':\n" +
                        "\\zulu\n" +
                        "\\alpha\n" +
                        "Defined by file '/tex/aaa.sty':\n" +
                        "\\omega\n" +
                        "\\beta\n",
            )

        val catalog = assertIs<QueryResult.DefinitionCatalog>(result)
        assertEquals(
            listOf("/tex/aaa.sty", "/tex/zzz.sty"),
            catalog.files.map { file -> file.origin.path },
        )
        assertEquals(
            listOf("beta", "omega"),
            catalog.files
                .first()
                .definitions
                .map { definition -> definition.controlSequence.name },
        )
        assertEquals(
            listOf("alpha", "zulu"),
            catalog.files
                .last()
                .definitions
                .map { definition -> definition.controlSequence.name },
        )
    }

    @Test
    fun `an empty definition catalog is not found`() {
        val result = parse(Query.DefinitionCatalog())

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.NOT_FOUND, failure.diagnostic.kind)
    }

    @Test
    fun `metadata without a version keeps its optional version absent`() {
        val result =
            parse(
                Query.ComponentMetadata("xspace", ComponentKind.PACKAGE),
                standardOutput = "Package: xspace\nDescription: no version\n",
            )

        val metadata = assertIs<QueryResult.ComponentMetadata>(result)
        assertEquals(null, metadata.version)
        assertEquals("no version", metadata.description)
        assertFalse(metadata.hasFailure)
    }

    @Test
    fun `metadata can begin with a version-only declaration`() {
        val result =
            parse(
                Query.ComponentMetadata("xspace", ComponentKind.PACKAGE),
                standardOutput = "Version: 1.2 (xspace)\n",
            )

        val metadata = assertIs<QueryResult.ComponentMetadata>(result)
        assertEquals("1.2", metadata.version)
    }

    @Test
    fun `metadata can recover a file name without a file label`() {
        val result =
            parse(
                Query.ComponentMetadata("xspace", ComponentKind.PACKAGE),
                standardOutput = "Package: xspace v1.0 /tex/latex/xspace.sty\n",
            )

        val metadata = assertIs<QueryResult.ComponentMetadata>(result)
        assertEquals("1.0", metadata.version)
        assertEquals("/tex/latex/xspace.sty", metadata.file?.path)
        assertEquals("xspace.sty", metadata.file?.fileName)
    }

    @Test
    fun `an environment requires both endpoint declarations`() {
        listOf(
            "\\quote:\nmacro:->begin\n",
            "\\endquote:\nmacro:->end\n",
        ).forEach { output ->
            val result = parse(Query.EnvironmentEndpoints("quote"), standardOutput = output)

            val failure = assertIs<QueryResult.Failure>(result)
            assertEquals(InspectionFailureKind.NOT_FOUND, failure.diagnostic.kind)
        }
    }

    @Test
    fun `an empty PGF handler answer is not found`() {
        val result =
            parse(
                Query.PGFKey("/tikz/draw", PGFKeyMode.COMMON),
                standardOutput = "\\pgfk@/tikz/draw/.@cmd:\n   \n",
            )

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.NOT_FOUND, failure.diagnostic.kind)
    }
}
