// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ScopeCoverageTest {
    @Test
    fun `every scope reports its target`() {
        val runner = fakeRunner()
        val plain: PlainTeXInspectionScope = Cartouche(runner).forPlainTeX()
        val latex: LaTeXInspectionScope = Cartouche(runner).forLaTeX()
        val context: ContextInspectionScope = Cartouche(runner).forConTeXt()

        assertEquals(TeXTarget.Plain(), plain.target)
        assertEquals(TeXTarget.Plain(), plain.session.target)
        assertEquals(TeXTarget.LaTeX(), latex.target)
        assertEquals(TeXTarget.LaTeX(), latex.session.target)
        assertEquals(TeXTarget.Context(), context.target)
        assertEquals(TeXTarget.Context(), context.session.target)
    }

    @Test
    fun `target-scoped configuration preserves concrete scope types`() {
        val runner = fakeRunner()
        val plain: PlainTeXInspectionScope =
            Cartouche(runner)
                .forPlainTeX()
                .withTexOption("-recorder")
                .withTexOptions(listOf("-file-line-error"))
                .withTemporaryDirectory("/tmp/cartouche")
        val latex: LaTeXInspectionScope =
            Cartouche(runner)
                .forLaTeX()
                .withClass(DocumentClass("article"))
                .withDependency(PackageDependency("amsmath"))
                .withContext(InspectionContext.Preamble)
        val context: ContextInspectionScope =
            Cartouche(runner)
                .forConTeXt()
                .withDependency(ModuleDependency("mymodule"))
                .withDependency(EnvironmentFileDependency("myenv.tex"))
                .withContext(InspectionContext.Environment("itemize"))
                .withTexOption("--compact")
                .withTexOptions(listOf("--batchmode"))
                .withTemporaryDirectory("/tmp/cartouche")

        assertEquals(listOf("-recorder", "-file-line-error"), plain.session.texOptions)
        assertEquals("/tmp/cartouche", plain.session.temporaryDirectory)
        assertEquals(DocumentClass("article"), latex.session.documentClass)
        assertEquals(listOf(PackageDependency("amsmath")), latex.session.dependencies)
        assertEquals(listOf(InspectionContext.Preamble), latex.session.contexts)
        assertEquals(TeXTarget.Context(), context.target)
        assertEquals(
            listOf(
                ModuleDependency("mymodule"),
                EnvironmentFileDependency("myenv.tex"),
            ),
            context.session.dependencies,
        )
        assertEquals(listOf(InspectionContext.Environment("itemize")), context.session.contexts)
        assertEquals(listOf("--compact", "--batchmode"), context.session.texOptions)
        assertEquals("/tmp/cartouche", context.session.temporaryDirectory)
    }

    @Test
    fun `every scope can execute an empty batch`() {
        val runner = fakeRunner()

        val plain = Cartouche(runner).forPlainTeX().executeAll(emptyList())
        val latex = Cartouche(runner).forLaTeX().executeAll(emptyList())
        val context = Cartouche(runner).forConTeXt().executeAll(emptyList())

        assertTrue(plain.results.isEmpty())
        assertTrue(latex.results.isEmpty())
        assertTrue(context.results.isEmpty())
        assertTrue(runner.commands.isEmpty())
    }

    @Test
    fun `the public Rhea runner keeps its configured executable`() {
        val runner = RheaProcessRunner("/opt/texbin/texdef")

        assertEquals("/opt/texbin/texdef", runner.executable)
    }

    private fun fakeRunner(): FakeProcessRunner = FakeProcessRunner { success() }
}
