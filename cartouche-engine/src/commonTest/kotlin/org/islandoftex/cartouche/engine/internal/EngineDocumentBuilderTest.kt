// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine.internal

import org.islandoftex.cartouche.ComponentDependency
import org.islandoftex.cartouche.ControlSequence
import org.islandoftex.cartouche.DocumentClass
import org.islandoftex.cartouche.EnvironmentFileDependency
import org.islandoftex.cartouche.InputDependency
import org.islandoftex.cartouche.InspectionContext
import org.islandoftex.cartouche.InspectionSession
import org.islandoftex.cartouche.ModuleDependency
import org.islandoftex.cartouche.PackageDependency
import org.islandoftex.cartouche.ProductDependency
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.QueryKind
import org.islandoftex.cartouche.TeXTarget
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class EngineDocumentBuilderTest {
    @Test
    fun `a plain document loads inputs and surrounds the probe with contexts`() {
        val protocol = EngineProtocolSession("abc")
        val query = query(QueryKind.MEANING)
        val document =
            EngineDocumentBuilder.build(
                session =
                    session(
                        target = TeXTarget.Plain(),
                        dependencies =
                            listOf(
                                InputDependency("answers"),
                                InputDependency("extra.tex"),
                            ),
                        contexts =
                            listOf(
                                InspectionContext.Environment("itemize"),
                                InspectionContext.Before("\\before"),
                                InspectionContext.After("\\after"),
                                InspectionContext.OtherCode("\\other"),
                            ),
                    ),
                query = query,
                protocol = protocol,
            )

        assertContains(document.text, "\\newread\\cartoucheassetread")
        assertContains(document.text, "=answers ")
        assertContains(document.text, "=answers.tex")
        assertContains(document.text, "=extra.tex")
        assertFalse(document.text.contains("\\IfFileExists"))
        assertContains(document.text, "\\input{answers}")
        assertContains(document.text, "\\input{extra.tex}")
        assertContains(document.text, "\\begin{itemize}")
        assertContains(document.text, "\\before")
        assertContains(document.text, protocol.meaningBegin)
        assertContains(document.text, "\\after")
        assertContains(document.text, "\\end{itemize}")
        assertContains(document.text, "\\other")
        assertContains(document.text, "\\bye")
        assertContains(document.assetMarkers.map { it.description }, "plain-TeX input: answers")
        assertContains(document.assetMarkers.map { it.description }, "plain-TeX input: extra.tex")
        assertBefore(document.text, "\\input{answers}", protocol.meaningBegin)
        assertBefore(document.text, "\\other", "\\begin{itemize}")
        assertBefore(document.text, "\\begin{itemize}", "\\before")
        assertBefore(document.text, "\\before", protocol.meaningBegin)
        assertBefore(document.text, protocol.meaningBegin, "\\after")
        assertBefore(document.text, "\\after", "\\end{itemize}")
        assertFalse(document.text.contains("ORIGIN-FILE"))
    }

    @Test
    fun `probe contexts follow the texdef composition order`() {
        val protocol = EngineProtocolSession("abc")
        val query = query(QueryKind.MEANING)
        val document =
            EngineDocumentBuilder.build(
                session =
                    session(
                        target = TeXTarget.Plain(),
                        contexts =
                            listOf(
                                InspectionContext.Before("\\before"),
                                InspectionContext.Environment("quote"),
                                InspectionContext.After("\\afterOne"),
                                InspectionContext.After("\\afterTwo"),
                            ),
                    ),
                query = query,
                protocol = protocol,
            )

        assertBefore(document.text, "\\before", "\\begin{quote}")
        assertBefore(document.text, "\\begin{quote}", protocol.meaningBegin)
        assertBefore(document.text, protocol.meaningBegin, "\\afterTwo")
        assertBefore(document.text, "\\afterTwo", "\\afterOne")
        assertBefore(document.text, "\\afterOne", "\\end{quote}")
    }

    @Test
    fun `a plain value document emits a value frame`() {
        val protocol = EngineProtocolSession("abc")
        val query = query(QueryKind.VALUE)
        val document =
            EngineDocumentBuilder.build(
                session = session(TeXTarget.Plain()),
                query = query,
                protocol = protocol,
            )

        assertContains(document.text, protocol.valueBegin)
        assertContains(document.text, protocol.valuePayload)
        assertContains(document.text, protocol.valueEnd)
        assertFalse(document.text.contains(protocol.meaningBegin))
        assertFalse(document.text.contains("\\cartoucheisdigit"))
    }

    @Test
    fun `a combined value document guards its value frame with the meaning`() {
        val protocol = EngineProtocolSession("abc")
        val query = Query.Value(ControlSequence("hsize"))
        val document =
            EngineDocumentBuilder.build(
                session = session(TeXTarget.Plain()),
                query = query,
                protocol = protocol,
                options = EngineDocumentOptions(valueMode = EngineValueMode.COMBINED),
            )

        assertContains(document.text, protocol.meaningBegin)
        assertContains(document.text, protocol.meaningPayload)
        assertContains(document.text, protocol.meaningEnd)
        assertContains(document.text, protocol.valueBegin)
        assertContains(document.text, protocol.valuePayload)
        assertContains(document.text, protocol.valueEnd)
        assertContains(document.text, "\\cartoucheexpected")
        assertContains(document.text, "\\cartoucheisdigit")
        assertContains(document.text, "\\cartoucheishex")
        assertContains(document.text, "\\string\\dimen")
        assertContains(document.text, "\\string\\mathchar\"")
        val meaningEnd = document.text.indexOf(protocol.meaningEnd)
        val guard = document.text.indexOf("\\ifnum\\cartouchevalueok")
        val valueBegin = document.text.indexOf(protocol.valueBegin)
        assertTrue(meaningEnd >= 0 && guard > meaningEnd && valueBegin > guard)
    }

    @Test
    fun `a LaTeX document loads its class and packages with options`() {
        val protocol = EngineProtocolSession("abc")
        val query = query(QueryKind.MEANING)
        val document =
            EngineDocumentBuilder.build(
                session =
                    session(
                        target = TeXTarget.LaTeX(),
                        documentClass = DocumentClass("article", listOf("11pt", "twocolumn")),
                        dependencies = listOf(PackageDependency("amsmath", "leqno")),
                        contexts =
                            listOf(
                                InspectionContext.OtherCode("\\other"),
                            ),
                    ),
                query = query,
                protocol = protocol,
            )

        assertContains(document.text, "\\documentclass[11pt,twocolumn]{article}")
        assertContains(document.text, "\\usepackage[leqno]{amsmath}")
        assertContains(document.text, "\\other")
        assertBefore(document.text, "\\documentclass", "\\usepackage")
        assertBefore(document.text, "\\usepackage", "\\other")
        assertBefore(document.text, "\\other", "\\begin{document}")
        assertBefore(document.text, "\\begin{document}", protocol.meaningBegin)
    }

    @Test
    fun `a preamble context probes before the document body`() {
        val protocol = EngineProtocolSession("abc")
        val query = query(QueryKind.MEANING)
        val document =
            EngineDocumentBuilder.build(
                session =
                    session(
                        target = TeXTarget.LaTeX(),
                        contexts =
                            listOf(
                                InspectionContext.Preamble,
                            ),
                    ),
                query = query,
                protocol = protocol,
            )

        assertBefore(document.text, "\\documentclass", protocol.meaningBegin)
        assertBefore(document.text, protocol.meaningBegin, "\\begin{document}")
    }

    @Test
    fun `a before-class context loads dependencies before probing the class`() {
        val protocol = EngineProtocolSession("abc")
        val query = query(QueryKind.MEANING)
        val document =
            EngineDocumentBuilder.build(
                session =
                    session(
                        target = TeXTarget.LaTeX(),
                        dependencies =
                            listOf(
                                PackageDependency("alpha", "first"),
                                PackageDependency("beta", "second"),
                            ),
                        contexts =
                            listOf(
                                InspectionContext.BeforeClass,
                                InspectionContext.OtherCode("\\other"),
                            ),
                    ),
                query = query,
                protocol = protocol,
            )

        assertContains(document.text, "\\RequirePackage[first]{alpha}")
        assertContains(document.text, "\\RequirePackage[second]{beta}")
        assertFalse(document.text.contains("\\usepackage"))
        assertBefore(document.text, "\\RequirePackage[first]{alpha}", "\\RequirePackage[second]{beta}")
        assertBefore(document.text, "\\RequirePackage[second]{beta}", "\\other")
        assertBefore(document.text, "\\other", protocol.meaningBegin)
        assertBefore(document.text, protocol.meaningBegin, "\\documentclass")
        assertBefore(document.text, "\\documentclass", "\\begin{document}")
    }

    @Test
    fun `a ConTeXt document loads modules and environment files around a starttext body`() {
        val protocol = EngineProtocolSession("abc")
        val query = query(QueryKind.MEANING)
        val document =
            EngineDocumentBuilder.build(
                session =
                    session(
                        target = TeXTarget.Context(),
                        dependencies =
                            listOf(
                                ModuleDependency("mymodule"),
                                EnvironmentFileDependency("myenv.tex"),
                                ProductDependency("myproduct.tex"),
                                ComponentDependency("mycomponent.tex"),
                            ),
                        contexts =
                            listOf(
                                InspectionContext.Environment("itemize"),
                                InspectionContext.Before("\\before"),
                                InspectionContext.After("\\afterOne"),
                                InspectionContext.After("\\afterTwo"),
                                InspectionContext.OtherCode("\\other"),
                            ),
                    ),
                query = query,
                protocol = protocol,
            )

        assertContains(document.text, "\\usemodule[mymodule]")
        assertContains(document.text, "\\environment myenv.tex")
        assertContains(document.text, "\\product myproduct.tex")
        assertContains(document.text, "\\component mycomponent.tex")
        assertContains(document.text, "\\other")
        assertContains(document.text, "\\starttext")
        assertContains(document.text, "\\startitemize")
        assertContains(document.text, "\\before")
        assertContains(document.text, protocol.meaningBegin)
        assertContains(document.text, "\\afterTwo")
        assertContains(document.text, "\\afterOne")
        assertContains(document.text, "\\stopitemize")
        assertContains(document.text, "\\stoptext")
        assertBefore(document.text, "\\usemodule[mymodule]", "\\environment myenv.tex")
        assertBefore(document.text, "\\environment myenv.tex", "\\product myproduct.tex")
        assertBefore(document.text, "\\product myproduct.tex", "\\component mycomponent.tex")
        assertBefore(document.text, "\\component mycomponent.tex", "\\other")
        assertBefore(document.text, "\\other", "\\starttext")
        assertBefore(document.text, "\\starttext", "\\startitemize")
        assertBefore(document.text, "\\startitemize", "\\before")
        assertBefore(document.text, "\\before", protocol.meaningBegin)
        assertBefore(document.text, protocol.meaningBegin, "\\afterTwo")
        assertBefore(document.text, "\\afterTwo", "\\afterOne")
        assertBefore(document.text, "\\afterOne", "\\stopitemize")
        assertBefore(document.text, "\\stopitemize", "\\stoptext")
        assertTrue(document.assetMarkers.isEmpty())
        assertFalse(document.text.contains("\\documentclass"))
        assertFalse(document.text.contains("\\begin{document}"))
        assertFalse(document.text.contains("\\IfFileExists"))
        assertFalse(document.text.contains("\\newif"))
        assertFalse(document.text.contains("\\csname @@end\\endcsname"))
    }

    @Test
    fun `a ConTeXt origin document uses no LaTeX source-discovery packages`() {
        val protocol = EngineProtocolSession("abc")
        val query = query(QueryKind.ORIGIN)
        val document =
            EngineDocumentBuilder.build(
                session = session(TeXTarget.Context()),
                query = query,
                protocol = protocol,
            )

        assertContains(document.text, protocol.meaningBegin)
        assertContains(document.text, "\\starttext")
        assertContains(document.text, protocol.formatLogBegin)
        assertContains(document.text, protocol.formatLogPayload)
        assertContains(document.text, protocol.formatLogEnd)
        assertContains(document.text, "resolvers.findfile(\"cont-en.log\")")
        assertFalse(document.text.contains("\\RequirePackage{filehook}"))
        assertFalse(document.text.contains("\\RequirePackage[abspath]{currfile}"))
        assertFalse(document.text.contains("\\AtEndOfEveryFile"))
        assertTrue(document.assetMarkers.isEmpty())
    }

    @Test
    fun `a ConTeXt source document requests format provenance`() {
        val protocol = EngineProtocolSession("abc")
        val document =
            EngineDocumentBuilder.build(
                session = session(TeXTarget.Context()),
                query = query(QueryKind.SOURCE),
                protocol = protocol,
            )

        assertContains(document.text, protocol.formatLogBegin)
        assertContains(document.text, protocol.formatLogPayload)
        assertContains(document.text, protocol.formatLogEnd)
    }

    @Test
    fun `a ConTeXt meaning document does not request format provenance`() {
        val protocol = EngineProtocolSession("abc")
        val document =
            EngineDocumentBuilder.build(
                session = session(TeXTarget.Context()),
                query = query(QueryKind.MEANING),
                protocol = protocol,
            )

        assertFalse(document.text.contains(protocol.formatLogBegin))
        assertFalse(document.text.contains("resolvers.findfile"))
    }

    @Test
    fun `an origin document loads the source-discovery packages and hook`() {
        val protocol = EngineProtocolSession("abc")
        val query = query(QueryKind.ORIGIN)
        val document =
            EngineDocumentBuilder.build(
                session = session(TeXTarget.LaTeX()),
                query = query,
                protocol = protocol,
            )

        assertContains(document.text, "\\RequirePackage{filehook}")
        assertContains(document.text, "\\RequirePackage[abspath]{currfile}")
        assertContains(document.text, "\\AtEndOfEveryFile")
        assertContains(document.text, protocol.originFileBegin)
        assertContains(document.text, protocol.originFilePayload)
        assertContains(document.text, protocol.originFileEnd)
        assertContains(document.text, "\\makeatletter")
        val identifier = EngineControlSequenceEncoder.alphabeticIdentifier(protocol.identifier)
        assertContains(
            document.text,
            "${protocol.originFilePayload}\\cartouchecurrentfile$identifier",
        )
    }

    @Test
    fun `asset helpers are bound to the protocol nonce`() {
        val protocol = EngineProtocolSession("abc")
        val query = query(QueryKind.MEANING)
        val document =
            EngineDocumentBuilder.build(
                session = session(TeXTarget.Plain()),
                query = query,
                protocol = protocol,
            )
        val identifier = EngineControlSequenceEncoder.alphabeticIdentifier(protocol.identifier)

        assertContains(document.text, "\\newif\\ifcartoucheassetsok$identifier")
        assertContains(document.text, "\\cartoucheassetsok${identifier}true")
        assertFalse(document.text.contains("\\newif\\ifcartoucheassetsok\n"))
        assertFalse(document.text.contains("\\cartoucheassetsoktrue"))
        assertFalse(document.text.contains("\\cartoucheassetsokfalse"))
    }

    @Test
    fun `asset markers describe every direct dependency`() {
        val protocol = EngineProtocolSession("abc")
        val query = query(QueryKind.ORIGIN)
        val document =
            EngineDocumentBuilder.build(
                session =
                    session(
                        target = TeXTarget.LaTeX(),
                        documentClass = DocumentClass("article"),
                        dependencies = listOf(PackageDependency("amsmath")),
                    ),
                query = query,
                protocol = protocol,
            )

        assertEquals(
            listOf(
                "LaTeX document class: article.cls",
                "LaTeX package: amsmath.sty",
                "source-location package: filehook.sty",
                "source-location package: currfile.sty",
            ),
            document.assetMarkers.map { it.description },
        )
        assertEquals(
            listOf(
                protocol.assetMissing("document-class", "article.cls"),
                protocol.assetMissing("package", "amsmath.sty"),
                protocol.assetMissing("source-package", "filehook.sty"),
                protocol.assetMissing("source-package", "currfile.sty"),
            ),
            document.assetMarkers.map { it.marker },
        )
    }

    @Test
    fun `a LaTeX document has a safe missing-asset completion branch`() {
        val protocol = EngineProtocolSession("abc")
        val query = query(QueryKind.MEANING)
        val document =
            EngineDocumentBuilder.build(
                session = session(TeXTarget.LaTeX()),
                query = query,
                protocol = protocol,
            )

        assertContains(document.text, "\\else")
        assertContains(document.text, "\\csname @@end\\endcsname")
        assertContains(document.text, "\\fi")
        assertTrue(document.text.lastIndexOf("\\else") > document.text.lastIndexOf("\\begin{document}"))
    }

    private fun query(kind: QueryKind): Query<*> {
        val controlSequence = ControlSequence("section")
        return when (kind) {
            QueryKind.MEANING -> Query.Meaning(controlSequence)
            QueryKind.VALUE -> Query.Value(controlSequence)
            QueryKind.ORIGIN -> Query.Origin(controlSequence)
            QueryKind.SOURCE -> Query.Source(controlSequence)
            else -> error("The test query kind has no document-builder variant: $kind")
        }
    }

    private fun session(
        target: TeXTarget,
        documentClass: DocumentClass? = null,
        dependencies: List<org.islandoftex.cartouche.TeXDependency<*>> = emptyList(),
        contexts: List<InspectionContext<*>> = emptyList(),
    ): InspectionSession =
        InspectionSession(
            target = target,
            documentClass = documentClass,
            dependencies = dependencies,
            contexts = contexts,
        )

    private fun assertBefore(
        text: String,
        first: String,
        second: String,
    ) {
        val firstIndex = text.indexOf(first)
        val secondIndex = text.indexOf(second)
        assertTrue(firstIndex >= 0, "Missing '$first' in generated document.")
        assertTrue(secondIndex >= 0, "Missing '$second' in generated document.")
        assertTrue(firstIndex < secondIndex, "'$first' should precede '$second'.")
    }
}
