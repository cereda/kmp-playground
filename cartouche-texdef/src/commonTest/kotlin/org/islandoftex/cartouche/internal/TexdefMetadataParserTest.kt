// SPDX-License-Identifier: BSD-3-Clause
@file:Suppress("LargeClass")

package org.islandoftex.cartouche.internal

import org.islandoftex.cartouche.ComponentKind
import org.islandoftex.cartouche.InspectionFailureKind
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.QueryResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull

class TexdefMetadataParserTest {
    @Test
    fun `live package metadata uses a hyphenated date`() {
        val metadata =
            assertIs<QueryResult.ComponentMetadata>(
                parse(
                    Query.ComponentMetadata("amsmath", ComponentKind.PACKAGE),
                    standardOutput = "amsmath.sty: 2026-08-26 v2.18e AMS math features\n",
                ),
            )

        assertEquals("2.18e", metadata.version)
        assertEquals("2026-08-26", metadata.date)
        assertEquals("AMS math features", metadata.description)
        assertEquals("amsmath.sty", metadata.file?.fileName)
        assertEquals("amsmath.sty", metadata.file?.path)
    }

    @Test
    fun `live class metadata uses a hyphenated date`() {
        val metadata =
            assertIs<QueryResult.ComponentMetadata>(
                parse(
                    Query.ComponentMetadata("article", ComponentKind.CLASS),
                    standardOutput = "article.cls: 2026-06-04 v1.4n Standard LaTeX document class\n",
                ),
            )

        assertEquals("1.4n", metadata.version)
        assertEquals("2026-06-04", metadata.date)
        assertEquals("Standard LaTeX document class", metadata.description)
        assertEquals("article.cls", metadata.file?.fileName)
    }

    @Test
    fun `a braced package declaration keeps optional facts independent`() {
        val metadata =
            assertIs<QueryResult.ComponentMetadata>(
                parse(
                    Query.ComponentMetadata("amsmath", ComponentKind.PACKAGE),
                    standardOutput = "ProvidesPackage{amsmath}[2026-08-26] v2.18e AMS math features\n",
                ),
            )

        assertEquals("2.18e", metadata.version)
        assertEquals("2026-08-26", metadata.date)
        assertEquals("AMS math features", metadata.description)
        assertNull(metadata.file)
    }

    @Test
    fun `a braced class declaration keeps optional facts independent`() {
        val metadata =
            assertIs<QueryResult.ComponentMetadata>(
                parse(
                    Query.ComponentMetadata("article", ComponentKind.CLASS),
                    standardOutput = "ProvidesClass{article}[2026-06-04] v1.4n Standard LaTeX document class\n",
                ),
            )

        assertEquals("1.4n", metadata.version)
        assertEquals("2026-06-04", metadata.date)
        assertEquals("Standard LaTeX document class", metadata.description)
        assertNull(metadata.file)
    }

    @Test
    fun `a filename header keeps a qualified defining file`() {
        val metadata =
            assertIs<QueryResult.ComponentMetadata>(
                parse(
                    Query.ComponentMetadata("amsmath", ComponentKind.PACKAGE),
                    standardOutput = "/tex/latex/amsmath.sty: 2026-08-26 v2.18e AMS math features\n",
                ),
            )

        assertEquals("/tex/latex/amsmath.sty", metadata.file?.path)
        assertEquals("amsmath.sty", metadata.file?.fileName)
        assertEquals("2.18e", metadata.version)
        assertEquals("2026-08-26", metadata.date)
        assertEquals("AMS math features", metadata.description)
    }

    @Test
    fun `a braced filename header identifies the requested component`() {
        val metadata =
            assertIs<QueryResult.ComponentMetadata>(
                parse(
                    Query.ComponentMetadata("xspace", ComponentKind.PACKAGE),
                    standardOutput = "{xspace}.sty: 2021-10-13 v1.3.0 Package xspace\n",
                ),
            )

        assertEquals("1.3.0", metadata.version)
        assertEquals("2021-10-13", metadata.date)
        assertEquals("Package xspace", metadata.description)
        assertFalse(metadata.hasFailure)
    }

    @Test
    fun `a filename header accepts an uppercase version prefix`() {
        val metadata =
            assertIs<QueryResult.ComponentMetadata>(
                parse(
                    Query.ComponentMetadata("amsmath", ComponentKind.PACKAGE),
                    standardOutput = "amsmath.sty: V2.18E AMS math features\n",
                ),
            )

        assertEquals("2.18E", metadata.version)
        assertNull(metadata.date)
        assertEquals("AMS math features", metadata.description)
    }

    @Test
    fun `a filename header may omit the version`() {
        val metadata =
            assertIs<QueryResult.ComponentMetadata>(
                parse(
                    Query.ComponentMetadata("amsmath", ComponentKind.PACKAGE),
                    standardOutput = "amsmath.sty: 2026-08-26 AMS math features\n",
                ),
            )

        assertNull(metadata.version)
        assertEquals("2026-08-26", metadata.date)
        assertEquals("AMS math features", metadata.description)
    }

    @Test
    fun `a filename header may omit the date and version`() {
        val metadata =
            assertIs<QueryResult.ComponentMetadata>(
                parse(
                    Query.ComponentMetadata("amsmath", ComponentKind.PACKAGE),
                    standardOutput = "amsmath.sty: AMS math features\n",
                ),
            )

        assertNull(metadata.version)
        assertNull(metadata.date)
        assertEquals("AMS math features", metadata.description)
    }

    @Test
    fun `a filename header may omit the date`() {
        val metadata =
            assertIs<QueryResult.ComponentMetadata>(
                parse(
                    Query.ComponentMetadata("amsmath", ComponentKind.PACKAGE),
                    standardOutput = "amsmath.sty: v2.18e AMS math features\n",
                ),
            )

        assertEquals("2.18e", metadata.version)
        assertNull(metadata.date)
        assertEquals("AMS math features", metadata.description)
    }

    @Test
    fun `a filename header may omit the description`() {
        val metadata =
            assertIs<QueryResult.ComponentMetadata>(
                parse(
                    Query.ComponentMetadata("amsmath", ComponentKind.PACKAGE),
                    standardOutput = "amsmath.sty: 2026-08-26 v2.18e\n",
                ),
            )

        assertEquals("2.18e", metadata.version)
        assertEquals("2026-08-26", metadata.date)
        assertNull(metadata.description)
    }

    @Test
    fun `labeled metadata accepts a hyphenated date`() {
        val metadata =
            assertIs<QueryResult.ComponentMetadata>(
                parse(
                    Query.ComponentMetadata("article", ComponentKind.CLASS),
                    standardOutput =
                        "Document Class: article\n" +
                            "Version: 1.4n\n" +
                            "Date: 2026-06-04\n" +
                            "Description: Standard LaTeX document class\n" +
                            "File: /tex/base/article.cls\n",
                ),
            )

        assertEquals("1.4n", metadata.version)
        assertEquals("2026-06-04", metadata.date)
        assertEquals("Standard LaTeX document class", metadata.description)
        assertEquals("/tex/base/article.cls", metadata.file?.path)
    }

    @Test
    fun `a labeled declaration keeps a parenthesized version line`() {
        val metadata =
            assertIs<QueryResult.ComponentMetadata>(
                parse(
                    Query.ComponentMetadata("article", ComponentKind.CLASS),
                    standardOutput =
                        "Document Class: article\n" +
                            "Version: 1.4n (article)\n" +
                            "Date: 2026-06-04\n",
                ),
            )

        assertEquals("1.4n", metadata.version)
        assertEquals("2026-06-04", metadata.date)
        assertNull(metadata.description)
    }

    @Test
    fun `a generic provides declaration identifies a package`() {
        val metadata =
            assertIs<QueryResult.ComponentMetadata>(
                parse(
                    Query.ComponentMetadata("xspace", ComponentKind.PACKAGE),
                    standardOutput = "Provides LaTeX package xspace\n",
                ),
            )

        assertNull(metadata.version)
        assertNull(metadata.date)
        assertEquals("LaTeX package xspace", metadata.description)
    }

    @Test
    fun `a package header recovers a qualified defining file`() {
        val metadata =
            assertIs<QueryResult.ComponentMetadata>(
                parse(
                    Query.ComponentMetadata("xspace", ComponentKind.PACKAGE),
                    standardOutput = "Package: xspace v1.0 /tex/latex/xspace.sty\n",
                ),
            )

        assertEquals("1.0", metadata.version)
        assertNull(metadata.date)
        assertNull(metadata.description)
        assertEquals("/tex/latex/xspace.sty", metadata.file?.path)
        assertEquals("xspace.sty", metadata.file?.fileName)
    }

    @Test
    fun `metadata for a different component is not found`() {
        val result =
            parse(
                Query.ComponentMetadata("amsmath", ComponentKind.PACKAGE),
                standardOutput = "amsfonts.sty: 2026-08-26 v2.0 Other package\n",
            )

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(
            InspectionFailureKind.NOT_FOUND,
            failure.diagnostic.kind,
        )
    }

    @Test
    fun `a package header recovers trailing description text`() {
        val metadata =
            assertIs<QueryResult.ComponentMetadata>(
                parse(
                    Query.ComponentMetadata("xspace", ComponentKind.PACKAGE),
                    standardOutput = "Package: xspace 2021/10/13 v1.3.0 Package xspace\n",
                ),
            )

        assertEquals("1.3.0", metadata.version)
        assertEquals("2021/10/13", metadata.date)
        assertEquals("Package xspace", metadata.description)
    }

    @Test
    fun `a compact provides declaration identifies a package`() {
        val metadata =
            assertIs<QueryResult.ComponentMetadata>(
                parse(
                    Query.ComponentMetadata("xspace", ComponentKind.PACKAGE),
                    standardOutput = "ProvidesPackage xspace\n",
                ),
            )

        assertEquals("xspace", metadata.query.name)
        assertNull(metadata.version)
        assertNull(metadata.date)
        assertEquals("xspace", metadata.description)
    }

    @Test
    fun `a generic class declaration identifies a class`() {
        val metadata =
            assertIs<QueryResult.ComponentMetadata>(
                parse(
                    Query.ComponentMetadata("article", ComponentKind.CLASS),
                    standardOutput = "Provides LaTeX class article\n",
                ),
            )

        assertEquals("article", metadata.query.name)
        assertNull(metadata.version)
        assertNull(metadata.date)
        assertEquals("LaTeX class article", metadata.description)
    }

    @Test
    fun `a compact class declaration identifies a class`() {
        val metadata =
            assertIs<QueryResult.ComponentMetadata>(
                parse(
                    Query.ComponentMetadata("article", ComponentKind.CLASS),
                    standardOutput = "ProvidesClass article\n",
                ),
            )

        assertEquals("article", metadata.query.name)
        assertNull(metadata.version)
        assertNull(metadata.date)
        assertEquals("article", metadata.description)
    }

    @Test
    fun `a package name containing class remains a package`() {
        val metadata =
            assertIs<QueryResult.ComponentMetadata>(
                parse(
                    Query.ComponentMetadata("classloader", ComponentKind.PACKAGE),
                    standardOutput = "Provides LaTeX package classloader\n",
                ),
            )

        assertEquals("classloader", metadata.query.name)
        assertEquals("LaTeX package classloader", metadata.description)
    }

    @Test
    fun `a different generic declaration starts a separate candidate`() {
        val metadata =
            assertIs<QueryResult.ComponentMetadata>(
                parse(
                    Query.ComponentMetadata("second", ComponentKind.PACKAGE),
                    standardOutput =
                        "Package: first 2024-01-01 v1.0 First package\n" +
                            "Provides LaTeX package second\n",
                ),
            )

        assertEquals("second", metadata.query.name)
        assertNull(metadata.version)
        assertNull(metadata.date)
        assertEquals("LaTeX package second", metadata.description)
    }

    @Test
    fun `a same-named declaration of another kind remains separate`() {
        val metadata =
            assertIs<QueryResult.ComponentMetadata>(
                parse(
                    Query.ComponentMetadata("shared", ComponentKind.PACKAGE),
                    standardOutput =
                        "Document Class: shared 2024-01-01 v1.0 Class metadata\n" +
                            "Provides LaTeX package shared\n",
                ),
            )

        assertEquals("shared", metadata.query.name)
        assertNull(metadata.version)
        assertNull(metadata.date)
        assertEquals("LaTeX package shared", metadata.description)
    }

    @Test
    fun `separate braced declarations remain separate candidates`() {
        val metadata =
            assertIs<QueryResult.ComponentMetadata>(
                parse(
                    Query.ComponentMetadata("second", ComponentKind.PACKAGE),
                    standardOutput =
                        "ProvidesPackage{first}[2024-01-01] v1.0 First package\n" +
                            "ProvidesPackage{second}[2025-02-02] v2.0 Second package\n",
                ),
            )

        assertEquals("2.0", metadata.version)
        assertEquals("2025-02-02", metadata.date)
        assertEquals("Second package", metadata.description)
    }

    @Test
    fun `an untyped declaration is selected beside another component kind`() {
        val metadata =
            assertIs<QueryResult.ComponentMetadata>(
                parse(
                    Query.ComponentMetadata("shared", ComponentKind.PACKAGE),
                    standardOutput =
                        "Document Class: shared 2024-01-01 v1.0 Class metadata\n" +
                            "Version: 2.0 (shared)\n",
                ),
            )

        assertEquals("2.0", metadata.version)
        assertNull(metadata.date)
        assertNull(metadata.description)
    }

    @Test
    fun `a braced declaration preserves bracketed description text`() {
        val metadata =
            assertIs<QueryResult.ComponentMetadata>(
                parse(
                    Query.ComponentMetadata("example", ComponentKind.PACKAGE),
                    standardOutput =
                        "ProvidesPackage{example}[2024-01-01 v1.0 A [stable] package]\n",
                ),
            )

        assertEquals("1.0", metadata.version)
        assertEquals("2024-01-01", metadata.date)
        assertEquals("A [stable] package", metadata.description)
    }

    @Test
    fun `a parenthesized package filename identifies a package`() {
        val metadata =
            assertIs<QueryResult.ComponentMetadata>(
                parse(
                    Query.ComponentMetadata("amsmath", ComponentKind.PACKAGE),
                    standardOutput = "Version: 2.18e (amsmath.sty)\n",
                ),
            )

        assertEquals("2.18e", metadata.version)
        assertNull(metadata.date)
        assertNull(metadata.description)
    }

    @Test
    fun `a parenthesized class filename identifies a class`() {
        val metadata =
            assertIs<QueryResult.ComponentMetadata>(
                parse(
                    Query.ComponentMetadata("article", ComponentKind.CLASS),
                    standardOutput = "Version: 1.4n (article.cls)\n",
                ),
            )

        assertEquals("1.4n", metadata.version)
        assertNull(metadata.date)
        assertNull(metadata.description)
    }

    @Test
    fun `same-named package and class filenames remain separate candidates`() {
        val output =
            "Version: 1.0 (shared.sty)\n" +
                "Version: 2.0 (shared.cls)\n"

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
        assertEquals("2.0", classMetadata.version)
    }

    @Test
    fun `an invalid metadata path is malformed output`() {
        val result =
            parse(
                Query.ComponentMetadata("amsmath", ComponentKind.PACKAGE),
                standardOutput =
                    "Package: amsmath\n" +
                        "File: /\n",
            )

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(
            InspectionFailureKind.MALFORMED_OUTPUT,
            failure.diagnostic.kind,
        )
    }

    @Test
    fun `a Windows filename header keeps its qualified path`() {
        val metadata =
            assertIs<QueryResult.ComponentMetadata>(
                parse(
                    Query.ComponentMetadata("example", ComponentKind.PACKAGE),
                    standardOutput = "C:\\tex\\example.sty: 2024-01-01 v1.0 Example package\n",
                ),
            )

        assertEquals("C:\\tex\\example.sty", metadata.file?.path)
        assertEquals("example.sty", metadata.file?.fileName)
        assertEquals("1.0", metadata.version)
        assertEquals("2024-01-01", metadata.date)
        assertEquals("Example package", metadata.description)
    }

    @Test
    fun `leading and trailing non-header lines are ignored or attached to candidates`() {
        val missing =
            assertIs<QueryResult.Failure>(
                parse(
                    Query.ComponentMetadata("missing", ComponentKind.PACKAGE),
                    standardOutput = "noise only\n",
                ),
            )
        assertEquals(InspectionFailureKind.NOT_FOUND, missing.diagnostic.kind)

        val metadata =
            assertIs<QueryResult.ComponentMetadata>(
                parse(
                    Query.ComponentMetadata("xspace", ComponentKind.PACKAGE),
                    standardOutput =
                        "noise before candidate\n" +
                            "Package: xspace 2024-01-01 v1.0 First line\n" +
                            "continuation line with extra text\n",
                ),
            )
        assertEquals("1.0", metadata.version)
        assertEquals("2024-01-01", metadata.date)
        assertEquals("First line", metadata.description)
    }

    @Test
    fun `version headers split candidates on name and kind mismatches`() {
        val separateName =
            assertIs<QueryResult.ComponentMetadata>(
                parse(
                    Query.ComponentMetadata("second", ComponentKind.PACKAGE),
                    standardOutput =
                        "Package: first\n" +
                            "Version: 1.0 (second.sty)\n",
                ),
            )
        assertEquals("1.0", separateName.version)

        val separateKind =
            assertIs<QueryResult.ComponentMetadata>(
                parse(
                    Query.ComponentMetadata("article", ComponentKind.PACKAGE),
                    standardOutput =
                        "Document Class: article\n" +
                            "Version: 1.0 (article.sty)\n",
                ),
            )
        assertEquals("1.0", separateKind.version)

        val matchingKind =
            assertIs<QueryResult.ComponentMetadata>(
                parse(
                    Query.ComponentMetadata("xspace", ComponentKind.PACKAGE),
                    standardOutput =
                        "Package: xspace\n" +
                            "Version: 1.0 (xspace.sty)\n",
                ),
            )
        assertEquals("1.0", matchingKind.version)

        val untypedContinuation =
            assertIs<QueryResult.ComponentMetadata>(
                parse(
                    Query.ComponentMetadata("xspace", ComponentKind.PACKAGE),
                    standardOutput =
                        "Package: xspace\n" +
                            "Version: 1.0 (xspace)\n",
                ),
            )
        assertEquals("1.0", untypedContinuation.version)
    }

    @Test
    fun `generic provides lines attach to matching candidates and keep suffix kinds`() {
        val attached =
            assertIs<QueryResult.ComponentMetadata>(
                parse(
                    Query.ComponentMetadata("xspace", ComponentKind.PACKAGE),
                    standardOutput =
                        "Package: xspace\n" +
                            "Provides LaTeX package xspace\n",
                ),
            )
        assertEquals("LaTeX package xspace", attached.description)

        val suffixOnly =
            assertIs<QueryResult.ComponentMetadata>(
                parse(
                    Query.ComponentMetadata("example", ComponentKind.PACKAGE),
                    standardOutput = "Provides example.sty\n",
                ),
            )
        assertEquals("example", suffixOnly.query.name)
        assertEquals("example.sty", suffixOnly.description)

        val classSuffix =
            assertIs<QueryResult.ComponentMetadata>(
                parse(
                    Query.ComponentMetadata("article", ComponentKind.CLASS),
                    standardOutput = "Provides article.cls\n",
                ),
            )
        assertEquals("article", classSuffix.query.name)
    }

    @Test
    fun `version and date labels handle prefixes empties and trailing punctuation`() {
        val lowercase =
            assertIs<QueryResult.ComponentMetadata>(
                parse(
                    Query.ComponentMetadata("article", ComponentKind.CLASS),
                    standardOutput =
                        "Document Class: article\n" +
                            "Version: v1.4n.\n" +
                            "Date: 2026-06-04\n",
                ),
            )
        assertEquals("1.4n", lowercase.version)
        assertEquals("2026-06-04", lowercase.date)

        val uppercase =
            assertIs<QueryResult.ComponentMetadata>(
                parse(
                    Query.ComponentMetadata("article", ComponentKind.CLASS),
                    standardOutput =
                        "Document Class: article\n" +
                            "Version: V2.0\n",
                ),
            )
        assertEquals("2.0", uppercase.version)

        val emptyLabel =
            assertIs<QueryResult.ComponentMetadata>(
                parse(
                    Query.ComponentMetadata("article", ComponentKind.CLASS),
                    standardOutput =
                        "Document Class: article\n" +
                            "Version: v\n" +
                            "Description:   \n",
                ),
            )
        assertNull(emptyLabel.version)
        assertNull(emptyLabel.description)
    }

    @Test
    fun `braced provides descriptions handle brackets and empty descriptions`() {
        val noBrackets =
            assertIs<QueryResult.ComponentMetadata>(
                parse(
                    Query.ComponentMetadata("example", ComponentKind.PACKAGE),
                    standardOutput = "ProvidesPackage{example} Plain description\n",
                ),
            )
        assertEquals("Plain description", noBrackets.description)

        val emptyBrackets =
            assertIs<QueryResult.ComponentMetadata>(
                parse(
                    Query.ComponentMetadata("example", ComponentKind.PACKAGE),
                    standardOutput = "ProvidesPackage{example}[]\n",
                ),
            )
        assertNull(emptyBrackets.description)

        val whitespaceBrackets =
            assertIs<QueryResult.ComponentMetadata>(
                parse(
                    Query.ComponentMetadata("example", ComponentKind.PACKAGE),
                    standardOutput = "ProvidesPackage{example}[  ]\n",
                ),
            )
        assertNull(whitespaceBrackets.description)

        val tokenOnly =
            assertIs<QueryResult.ComponentMetadata>(
                parse(
                    Query.ComponentMetadata("example", ComponentKind.PACKAGE),
                    standardOutput = "ProvidesPackage{example} v1.0\n",
                ),
            )
        assertEquals("1.0", tokenOnly.version)
        assertNull(tokenOnly.description)
    }

    @Test
    fun `generic class descriptions and package filename fallbacks are parsed`() {
        val classDescription =
            assertIs<QueryResult.ComponentMetadata>(
                parse(
                    Query.ComponentMetadata("article", ComponentKind.CLASS),
                    standardOutput =
                        "Document Class: article 2026-06-04 v1.4n Provides class article\n",
                ),
            )
        assertEquals("class article", classDescription.description)

        val fileNameFallback =
            assertIs<QueryResult.ComponentMetadata>(
                parse(
                    Query.ComponentMetadata("xspace", ComponentKind.PACKAGE),
                    standardOutput = "Package: xspace /tex/latex/xspace.sty.\n",
                ),
            )
        assertEquals("/tex/latex/xspace.sty", fileNameFallback.file?.path)

        val packageProvidesDescription =
            assertIs<QueryResult.ComponentMetadata>(
                parse(
                    Query.ComponentMetadata("xspace", ComponentKind.PACKAGE),
                    standardOutput = "Provides LaTeX package xspace with details\n",
                ),
            )
        assertEquals("LaTeX package xspace with details", packageProvidesDescription.description)
    }

    @Test
    fun `a component header line without a metadata path remains valid`() {
        val metadata =
            assertIs<QueryResult.ComponentMetadata>(
                parse(
                    Query.ComponentMetadata("article", ComponentKind.CLASS),
                    standardOutput = "Class: article 2024-01-01 v1.0 Provides class article\n",
                ),
            )
        assertEquals("1.0", metadata.version)
        assertEquals("2024-01-01", metadata.date)
    }
}
