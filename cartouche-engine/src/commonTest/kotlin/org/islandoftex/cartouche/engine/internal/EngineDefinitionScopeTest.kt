// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine.internal

import org.islandoftex.cartouche.engine.FakeEngineFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class EngineDefinitionScopeTest {
    @Test
    fun `focused lookup prefers a top-level definition over nested definitions`() {
        val fileSystem = FakeEngineFileSystem()
        fileSystem.files["/tex/source.tex"] =
            "\\def\\outer{\\def\\inner{nested}}\n" +
            "\\newcommand{\\latexouter}{\\def\\inner{nested}}\n" +
            "\\DeclareRobustCommand{\\robustouter}{\\let\\inner=nested}\n" +
            "\\newenvironment{environment}{\\def\\inner{nested}}{}\n" +
            "\\cs_new_protected:Npn \\explouter {\\def\\inner{nested}}\n" +
            "\\def\\inner{real}\n"
        val scanner = EngineDefinitionScanner(fileSystem)

        val lines =
            scanner
                .scan("/tex/source.tex")
                .filter { definition -> definition.name == "inner" }
                .map { definition -> definition.line }
        val inner = scanner.find("/tex/source.tex", "inner")

        assertEquals(listOf(1, 2, 3, 4, 5, 6), lines)
        assertEquals(6, inner?.line)
        assertEquals("\\def\\inner{real}", inner?.excerpt)
    }

    @Test
    fun `a top-level LaTeX alias is preferred over a nested local definition`() {
        val fileSystem = FakeEngineFileSystem()
        fileSystem.files["/tex/latex.ltx"] =
            "\\protected\\long\\def\\typeout#1{\\begingroup\n" +
            "  \\def\\par{^^J^^J}%\n" +
            "  \\immediate\\write\\@unused{#1}\\endgroup}\n" +
            "\\cs_new_protected:Npn \\para_end: {\n" +
            "  \\scan_stop:\n" +
            "  \\tex_par:D\n" +
            "}\n" +
            "\\cs_set_eq:NN \\par \\para_end:\n"
        val scanner = EngineDefinitionScanner(fileSystem)

        val lines =
            scanner
                .scan("/tex/latex.ltx")
                .filter { definition -> definition.name == "par" }
                .map { definition -> definition.line }
        val definition = scanner.find("/tex/latex.ltx", "par")

        assertEquals(listOf(2, 8), lines)
        assertEquals(8, definition?.line)
        assertEquals("\\cs_set_eq:NN \\par \\para_end:", definition?.excerpt)
    }

    @Test
    fun `a nested definition is used when no top-level definition exists`() {
        val fileSystem = FakeEngineFileSystem()
        fileSystem.files["/tex/strc-itm.mklx"] =
            "\\def\\strc_itemgroups_push\n" +
            "  {\\enforced\\permanent\\protected\\def\\startitemize{\\startitemgroup}}\n"
        val scanner = EngineDefinitionScanner(fileSystem)

        val definition = scanner.find("/tex/strc-itm.mklx", "startitemize")

        assertEquals(2, definition?.line)
        assertTrue(definition?.excerpt?.contains("\\def\\startitemize") == true)
    }

    @Test
    fun `top-level grouped definitions remain active`() {
        val fileSystem = FakeEngineFileSystem()
        fileSystem.files["/tex/source.tex"] = "{\\global\\def\\grouped{value}}\n"

        val definition = EngineDefinitionScanner(fileSystem).find("/tex/source.tex", "grouped")

        assertEquals(1, definition?.line)
        assertEquals("{\\global\\def\\grouped{value}}", definition?.excerpt)
    }

    @Test
    fun `ConTeXt declarations survive nested definition filtering`() {
        val fileSystem = FakeEngineFileSystem()
        fileSystem.files["/tex/module.mkxl"] =
            "\\def\\contexthelper{\\def\\helperinner{nested}}\n" +
            "\\definehead[\\v!section]\n" +
            "\\def\\helperinner{real}\n"
        val scanner = EngineDefinitionScanner(fileSystem)

        val definitions = scanner.scan("/tex/module.mkxl")
        val names = definitions.map { definition -> definition.name }
        val inner = scanner.find("/tex/module.mkxl", "helperinner")

        assertTrue("section" in names)
        assertTrue("startsection" in names)
        assertTrue("stopsection" in names)
        assertEquals(3, inner?.line)
        assertEquals("\\def\\helperinner{real}", inner?.excerpt)
    }
}
