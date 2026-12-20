// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.internal

import org.islandoftex.cartouche.ComponentKind
import org.islandoftex.cartouche.ControlSequence
import org.islandoftex.cartouche.DocumentClass
import org.islandoftex.cartouche.InputDependency
import org.islandoftex.cartouche.InspectionFailureKind
import org.islandoftex.cartouche.InspectionSession
import org.islandoftex.cartouche.PackageDependency
import org.islandoftex.cartouche.ProcessResult
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.TeXEngine
import org.islandoftex.cartouche.TeXTarget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TexdefFailureClassifierTest {
    @Test
    fun `a selected class does not satisfy a package metadata query`() {
        val session =
            InspectionSession(
                target = TeXTarget.LaTeX(),
                documentClass = DocumentClass("shared"),
            )

        val kind =
            classify(
                session,
                Query.ComponentMetadata("shared", ComponentKind.PACKAGE),
                "Package shared not found",
            )

        assertEquals(InspectionFailureKind.NOT_FOUND, kind)
    }

    @Test
    fun `a selected package does not satisfy a class metadata query`() {
        val session =
            InspectionSession(
                target = TeXTarget.LaTeX(),
                dependencies = listOf(PackageDependency("shared")),
            )

        val kind =
            classify(
                session,
                Query.ComponentMetadata("shared", ComponentKind.CLASS),
                "Class shared not found",
            )

        assertEquals(InspectionFailureKind.NOT_FOUND, kind)
    }

    @Test
    fun `a selected missing asset outranks an unselected metadata target`() {
        val session =
            InspectionSession(
                target = TeXTarget.LaTeX(),
                dependencies = listOf(PackageDependency("selected")),
            )

        val kind =
            classify(
                session,
                Query.ComponentMetadata("wanted", ComponentKind.PACKAGE),
                "Package wanted not found\nPackage selected not found",
            )

        assertEquals(InspectionFailureKind.MISSING_ASSET, kind)
    }

    @Test
    fun `an unrelated missing file does not classify a metadata target`() {
        val session = latexSession()

        val kind =
            classify(
                session,
                Query.ComponentMetadata("wanted", ComponentKind.PACKAGE),
                "File 'unrelated.sty' not found",
            )

        assertNull(kind)
    }

    @Test
    fun `package and class files are matched by their component kind`() {
        val packageSession =
            InspectionSession(
                target = TeXTarget.LaTeX(),
                dependencies = listOf(PackageDependency("missing")),
            )
        val classSession =
            InspectionSession(
                target = TeXTarget.LaTeX(),
                documentClass = DocumentClass("missing"),
            )

        assertEquals(
            InspectionFailureKind.MISSING_ASSET,
            classify(
                packageSession,
                Query.Meaning(ControlSequence("section")),
                "File 'missing.sty' not found",
            ),
        )
        assertEquals(
            InspectionFailureKind.MISSING_ASSET,
            classify(
                classSession,
                Query.Meaning(ControlSequence("section")),
                "File 'missing.cls' not found",
            ),
        )
        assertNull(
            classify(
                packageSession,
                Query.Meaning(ControlSequence("section")),
                "File 'missing.cls' not found",
            ),
        )
        assertNull(
            classify(
                classSession,
                Query.Meaning(ControlSequence("section")),
                "File 'missing.sty' not found",
            ),
        )
    }

    @Test
    fun `the default LaTeX class is a required inspection asset`() {
        val session = latexSession()

        val kind =
            classify(
                session,
                Query.Meaning(ControlSequence("section")),
                "File 'article.cls' not found",
            )

        assertEquals(InspectionFailureKind.MISSING_ASSET, kind)
    }

    @Test
    fun `an explicit LaTeX class is a required inspection asset`() {
        val session =
            InspectionSession(
                target = TeXTarget.LaTeX(),
                documentClass = DocumentClass("book"),
            )

        val kind =
            classify(
                session,
                Query.Meaning(ControlSequence("section")),
                "File 'book.cls' not found",
            )

        assertEquals(InspectionFailureKind.MISSING_ASSET, kind)
    }

    @Test
    fun `the PGF key machinery is a required inspection asset`() {
        val session = latexSession()

        val kind =
            classify(
                session,
                Query.PGFKey("draw/color"),
                "File 'pgfkeys.sty' not found",
            )

        assertEquals(InspectionFailureKind.MISSING_ASSET, kind)
    }

    @Test
    fun `the default class remains an unselected metadata target`() {
        val session = latexSession()

        val kind =
            classify(
                session,
                Query.ComponentMetadata("article", ComponentKind.CLASS),
                "Class article not found",
            )

        assertEquals(InspectionFailureKind.NOT_FOUND, kind)
    }

    @Test
    fun `a missing selected class is classified by component kind`() {
        val session =
            InspectionSession(
                target = TeXTarget.LaTeX(),
                documentClass = DocumentClass("missing"),
            )

        val kind =
            classify(
                session,
                Query.Meaning(ControlSequence("section")),
                "Class missing not found",
            )

        assertEquals(InspectionFailureKind.MISSING_ASSET, kind)
    }

    @Test
    fun `a missing class extension is normalized`() {
        val session =
            InspectionSession(
                target = TeXTarget.LaTeX(),
                documentClass = DocumentClass("missing"),
            )

        val kind =
            classify(
                session,
                Query.Meaning(ControlSequence("section")),
                "Class missing.cls not found",
            )

        assertEquals(InspectionFailureKind.MISSING_ASSET, kind)
    }

    @Test
    fun `an unselected class metadata file is not found`() {
        val kind =
            classify(
                latexSession(),
                Query.ComponentMetadata("missing", ComponentKind.CLASS),
                "File 'missing.cls' not found",
            )

        assertEquals(InspectionFailureKind.NOT_FOUND, kind)
    }

    @Test
    fun `a class metadata target does not match a package file`() {
        val kind =
            classify(
                latexSession(),
                Query.ComponentMetadata("missing", ComponentKind.CLASS),
                "File 'missing.sty' not found",
            )

        assertNull(kind)
    }

    @Test
    fun `a class diagnostic does not match a package metadata target`() {
        val kind =
            classify(
                latexSession(),
                Query.ComponentMetadata("missing", ComponentKind.PACKAGE),
                "Class missing not found",
            )

        assertNull(kind)
    }

    @Test
    fun `a package diagnostic does not match a class metadata target`() {
        val kind =
            classify(
                latexSession(),
                Query.ComponentMetadata("missing", ComponentKind.CLASS),
                "Package missing not found",
            )

        assertNull(kind)
    }

    @Test
    fun `a standard output diagnostic supplies the missing asset message`() {
        val session =
            InspectionSession(
                target = TeXTarget.LaTeX(),
                dependencies = listOf(PackageDependency("missing")),
            )

        val diagnostic =
            TexdefFailureClassifier.classify(
                session,
                Query.Meaning(ControlSequence("section")),
                ProcessResult(
                    exitCode = 1,
                    standardOutput = "Package missing not found",
                    standardError = "",
                ),
            )

        assertEquals(InspectionFailureKind.MISSING_ASSET, diagnostic?.kind)
        assertEquals("Package missing not found", diagnostic?.message)
    }

    @Test
    fun `an unrelated log file does not classify a selected package`() {
        val session =
            InspectionSession(
                target = TeXTarget.LaTeX(),
                dependencies = listOf(PackageDependency("missing")),
            )

        val kind =
            classify(
                session,
                Query.Meaning(ControlSequence("section")),
                "File 'missing.log' not found",
            )

        assertNull(kind)
    }

    @Test
    fun `plain input candidates include their tex spelling`() {
        val withoutExtension =
            InspectionSession(
                target = TeXTarget.Plain(TeXEngine.PDF),
                dependencies = listOf(InputDependency("missing")),
            )
        val withExtension =
            InspectionSession(
                target = TeXTarget.Plain(TeXEngine.PDF),
                dependencies = listOf(InputDependency("missing.tex")),
            )

        assertEquals(
            InspectionFailureKind.MISSING_ASSET,
            classify(
                withoutExtension,
                Query.Meaning(ControlSequence("section")),
                "File 'missing.tex' not found",
            ),
        )
        assertEquals(
            InspectionFailureKind.MISSING_ASSET,
            classify(
                withExtension,
                Query.Meaning(ControlSequence("section")),
                "File 'missing.tex' not found",
            ),
        )
    }

    @Test
    fun `quoted and suffixed component names are normalized`() {
        val session =
            InspectionSession(
                target = TeXTarget.LaTeX(),
                dependencies = listOf(PackageDependency("missing")),
            )

        val quoted =
            classify(
                session,
                Query.Meaning(ControlSequence("section")),
                "Package 'missing' not found",
            )
        val suffixed =
            classify(
                session,
                Query.Meaning(ControlSequence("section")),
                "Package missing.sty not found",
            )

        assertEquals(InspectionFailureKind.MISSING_ASSET, quoted)
        assertEquals(InspectionFailureKind.MISSING_ASSET, suffixed)
    }

    @Test
    fun `successful metadata prose is not a missing-file diagnostic`() {
        val session =
            InspectionSession(
                target = TeXTarget.LaTeX(),
                dependencies = listOf(PackageDependency("example")),
            )

        val diagnostic =
            TexdefFailureClassifier.classify(
                session,
                Query.ComponentMetadata("example", ComponentKind.PACKAGE),
                ProcessResult(
                    exitCode = 0,
                    standardOutput =
                        "Package: example\n" +
                            "Description: Handles Package example not found errors\n",
                    standardError = "",
                ),
            )

        assertNull(diagnostic)
    }

    @Test
    fun `a zero-exit missing package on standard error is still a missing asset`() {
        val session =
            InspectionSession(
                target = TeXTarget.LaTeX(),
                dependencies = listOf(PackageDependency("missing")),
            )

        val diagnostic =
            TexdefFailureClassifier.classify(
                session,
                Query.Meaning(ControlSequence("section")),
                ProcessResult(
                    exitCode = 0,
                    standardOutput = "",
                    standardError =
                        ":\nCompile error: LaTeX Error: File `missing.sty' not found.",
                ),
            )

        assertEquals(InspectionFailureKind.MISSING_ASSET, diagnostic?.kind)
    }

    @Test
    fun `a path-qualified input does not match an unrelated basename`() {
        val session =
            InspectionSession(
                target = TeXTarget.Plain(TeXEngine.PDF),
                dependencies = listOf(InputDependency("selected/missing.tex")),
            )

        assertNull(
            classify(
                session,
                Query.Meaning(ControlSequence("section")),
                "File 'other/missing.tex' not found",
            ),
        )
        assertEquals(
            InspectionFailureKind.MISSING_ASSET,
            classify(
                session,
                Query.Meaning(ControlSequence("section")),
                "File 'selected/missing.tex' not found",
            ),
        )
    }

    @Test
    fun `the diagnostic message comes from the stream carrying the evidence`() {
        val session =
            InspectionSession(
                target = TeXTarget.LaTeX(),
                dependencies = listOf(PackageDependency("missing")),
            )

        val diagnostic =
            TexdefFailureClassifier.classify(
                session,
                Query.Meaning(ControlSequence("section")),
                ProcessResult(
                    exitCode = 1,
                    standardOutput = "Package missing not found",
                    standardError = "an unrelated boundary note",
                ),
            )

        assertEquals(InspectionFailureKind.MISSING_ASSET, diagnostic?.kind)
        assertEquals("Package missing not found", diagnostic?.message)
    }

    @Test
    fun `a cannot find file diagnostic identifies a selected package`() {
        val session =
            InspectionSession(
                target = TeXTarget.LaTeX(),
                dependencies = listOf(PackageDependency("missing")),
            )

        val kind =
            classify(
                session,
                Query.Meaning(ControlSequence("section")),
                "I can't find file `missing.sty'.",
            )

        assertEquals(InspectionFailureKind.MISSING_ASSET, kind)
    }

    private fun classify(
        session: InspectionSession,
        query: Query<*>,
        output: String,
    ): InspectionFailureKind? =
        TexdefFailureClassifier
            .classify(
                session,
                query,
                ProcessResult(
                    exitCode = 1,
                    standardOutput = "",
                    standardError = output,
                ),
            )?.kind

    private fun latexSession(): InspectionSession =
        InspectionSession(
            target = TeXTarget.LaTeX(),
        )
}
