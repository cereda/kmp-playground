// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine

import org.islandoftex.cartouche.TeXEngine

/**
 * The physical TeX engine executables used by [TeXEngineBackend].
 *
 * @property pdfTeX the pdfTeX executable name or path.
 * @property luaTeX the LuaTeX executable name or path.
 * @property xeTeX the XeTeX executable name or path.
 * @property context the ConTeXt (`context`) executable name or path.
 */
public data class TeXEngineExecutables(
    public val pdfTeX: String = "pdftex",
    public val luaTeX: String = "luatex",
    public val xeTeX: String = "xetex",
    public val context: String = "context",
) {
    init {
        require(pdfTeX.isNotBlank()) { "The pdfTeX executable cannot be blank." }
        require(luaTeX.isNotBlank()) { "The LuaTeX executable cannot be blank." }
        require(xeTeX.isNotBlank()) { "The XeTeX executable cannot be blank." }
        require(context.isNotBlank()) { "The ConTeXt executable cannot be blank." }
    }

    /**
     * Selects the executable configured for one engine.
     *
     * @param engine the engine whose executable is requested.
     * @return the configured executable name or path.
     */
    public operator fun get(engine: TeXEngine): String =
        when (engine) {
            TeXEngine.PDF -> pdfTeX
            TeXEngine.LUA -> luaTeX
            TeXEngine.XE -> xeTeX
            TeXEngine.LUAMETATEX -> context
        }
}
