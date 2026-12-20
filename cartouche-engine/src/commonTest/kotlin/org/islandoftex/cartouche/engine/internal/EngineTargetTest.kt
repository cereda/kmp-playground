// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine.internal

import org.islandoftex.cartouche.TeXEngine
import org.islandoftex.cartouche.TeXTarget
import kotlin.test.Test
import kotlin.test.assertEquals

class EngineTargetTest {
    @Test
    fun `plain targets select their engine formats`() {
        assertEquals("pdftex", TeXTarget.Plain(TeXEngine.PDF).formatName)
        assertEquals("luatex", TeXTarget.Plain(TeXEngine.LUA).formatName)
        assertEquals("xetex", TeXTarget.Plain(TeXEngine.XE).formatName)
    }

    @Test
    fun `latex targets select stable and development formats`() {
        assertEquals("pdflatex", TeXTarget.LaTeX(TeXEngine.PDF).formatName)
        assertEquals("dvilualatex", TeXTarget.LaTeX(TeXEngine.LUA).formatName)
        assertEquals("xelatex", TeXTarget.LaTeX(TeXEngine.XE).formatName)
        assertEquals("pdflatex-dev", TeXTarget.LaTeX(TeXEngine.PDF, true).formatName)
        assertEquals("dvilualatex-dev", TeXTarget.LaTeX(TeXEngine.LUA, true).formatName)
        assertEquals("xelatex-dev", TeXTarget.LaTeX(TeXEngine.XE, true).formatName)
    }

    @Test
    fun `format searches use the format's producing engine`() {
        assertEquals("pdftex", TeXTarget.Plain(TeXEngine.PDF).formatSearchEngine)
        assertEquals("luatex", TeXTarget.Plain(TeXEngine.LUA).formatSearchEngine)
        assertEquals("xetex", TeXTarget.Plain(TeXEngine.XE).formatSearchEngine)
        assertEquals("pdftex", TeXTarget.LaTeX(TeXEngine.PDF).formatSearchEngine)
        assertEquals("luatex", TeXTarget.LaTeX(TeXEngine.LUA).formatSearchEngine)
        assertEquals("xetex", TeXTarget.LaTeX(TeXEngine.XE).formatSearchEngine)
    }

    @Test
    fun `context targets use the ConTeXt format without format source files`() {
        val context = TeXTarget.Context()

        assertEquals("cont-en", context.formatName)
        assertEquals("luametatex", context.formatSearchEngine)
        assertEquals(emptyList(), context.formatSourceNames)
    }

    @Test
    fun `format source names identify plain and latex sources`() {
        assertEquals(listOf("plain.tex", "pdftex.tex"), TeXTarget.Plain().formatSourceNames)
        assertEquals(listOf("latex.ltx"), TeXTarget.LaTeX().formatSourceNames)
        assertEquals(listOf("latex.ltx"), TeXTarget.LaTeX(development = true).formatSourceNames)
    }
}
