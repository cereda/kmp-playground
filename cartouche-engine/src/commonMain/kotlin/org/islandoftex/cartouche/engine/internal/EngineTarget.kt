// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine.internal

import org.islandoftex.cartouche.TeXEngine
import org.islandoftex.cartouche.TeXTarget

/** The preloaded format selected by one public target. */
internal val TeXTarget.formatName: String
    get() =
        when (this) {
            is TeXTarget.Plain -> {
                when (engine) {
                    TeXEngine.PDF -> "pdftex"
                    TeXEngine.LUA -> "luatex"
                    TeXEngine.XE -> "xetex"
                    TeXEngine.LUAMETATEX -> "luametatex"
                }
            }

            is TeXTarget.LaTeX -> {
                val base =
                    when (engine) {
                        TeXEngine.PDF -> "pdflatex"
                        TeXEngine.LUA -> "dvilualatex"
                        TeXEngine.XE -> "xelatex"
                        TeXEngine.LUAMETATEX -> "lualatex"
                    }
                if (development) "$base-dev" else base
            }

            is TeXTarget.Context -> {
                "cont-en"
            }
        }

/** The source files that define commands preloaded by the selected format. */
internal val TeXTarget.formatSourceNames: List<String>
    get() =
        when (this) {
            is TeXTarget.Plain -> {
                val engineSource =
                    when (engine) {
                        TeXEngine.PDF -> "pdftex.tex"
                        TeXEngine.LUA -> "luatex.tex"
                        TeXEngine.XE -> "xetex.tex"
                        TeXEngine.LUAMETATEX -> "luametatex.tex"
                    }
                listOf("plain.tex", engineSource)
            }

            is TeXTarget.LaTeX -> {
                listOf("latex.ltx")
            }

            is TeXTarget.Context -> {
                emptyList()
            }
        }

/** The kpathsea engine name used to resolve the selected format. */
internal val TeXTarget.formatSearchEngine: String
    get() =
        when (this) {
            is TeXTarget.Plain -> {
                when (engine) {
                    TeXEngine.PDF -> "pdftex"
                    TeXEngine.LUA -> "luatex"
                    TeXEngine.XE -> "xetex"
                    TeXEngine.LUAMETATEX -> "luametatex"
                }
            }

            is TeXTarget.LaTeX -> {
                when (engine) {
                    TeXEngine.PDF -> "pdftex"
                    TeXEngine.LUA -> "luatex"
                    TeXEngine.XE -> "xetex"
                    TeXEngine.LUAMETATEX -> "luametatex"
                }
            }

            is TeXTarget.Context -> {
                "luametatex"
            }
        }
