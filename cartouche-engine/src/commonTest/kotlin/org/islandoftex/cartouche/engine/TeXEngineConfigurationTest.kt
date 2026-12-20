// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine

import org.islandoftex.cartouche.TeXEngine
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class TeXEngineConfigurationTest {
    @Test
    fun `the default configuration selects conventional executables`() {
        val configuration = TeXEngineConfiguration()

        assertEquals("pdftex", configuration.executables.pdfTeX)
        assertEquals("luatex", configuration.executables.luaTeX)
        assertEquals("xetex", configuration.executables.xeTeX)
        assertEquals("context", configuration.executables.context)
        assertEquals("kpsewhich", configuration.kpseWhich)
        assertNull(configuration.workingDirectory)
        assertNull(configuration.timeout)
    }

    @Test
    fun `the configuration rejects a blank inventory tool`() {
        assertFailsWith<IllegalArgumentException> {
            TeXEngineConfiguration(kpseWhich = " ")
        }
    }

    @Test
    fun `the configuration rejects a blank working directory`() {
        assertFailsWith<IllegalArgumentException> {
            TeXEngineConfiguration(workingDirectory = "")
        }
    }

    @Test
    fun `the configuration rejects a negative timeout`() {
        assertFailsWith<IllegalArgumentException> {
            TeXEngineConfiguration(timeout = kotlin.time.Duration.parse("-1s"))
        }
    }

    @Test
    fun `the configuration accepts a zero timeout`() {
        assertEquals(
            kotlin.time.Duration.ZERO,
            TeXEngineConfiguration(timeout = kotlin.time.Duration.ZERO).timeout,
        )
    }

    @Test
    fun `each executable rejects a blank value`() {
        assertFailsWith<IllegalArgumentException> { TeXEngineExecutables(pdfTeX = "") }
        assertFailsWith<IllegalArgumentException> { TeXEngineExecutables(luaTeX = "") }
        assertFailsWith<IllegalArgumentException> { TeXEngineExecutables(xeTeX = "") }
        assertFailsWith<IllegalArgumentException> { TeXEngineExecutables(context = "") }
    }

    @Test
    fun `the executable mapping selects every engine`() {
        val executables = TeXEngineExecutables("pdf", "lua", "xe", "ctx")

        assertEquals("pdf", executables[TeXEngine.PDF])
        assertEquals("lua", executables[TeXEngine.LUA])
        assertEquals("xe", executables[TeXEngine.XE])
        assertEquals("ctx", executables[TeXEngine.LUAMETATEX])
    }
}
