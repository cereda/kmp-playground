// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche

/**
 * The macro language whose definitions are being inspected.
 */
public enum class TeXFormat {
    /** Plain TeX, without LaTeX's document machinery. */
    PLAIN,

    /** LaTeX, with its document classes and packages. */
    LATEX,

    /** ConTeXt, with its modules, environments, and project structure. */
    CONTEXT,
}

/**
 * The TeX engine that interprets a target format.
 */
public enum class TeXEngine {
    /** The pdfTeX engine. */
    PDF,

    /** The LuaTeX engine. */
    LUA,

    /** The XeTeX engine. */
    XE,

    /** The LuaMetaTeX engine used by modern ConTeXt (LMTX). */
    LUAMETATEX,
}

/**
 * A format and engine pair that Cartouche can inspect.
 *
 * The hierarchy keeps impossible combinations out of the public API:
 * plain TeX and LaTeX both have an engine, only LaTeX exposes a
 * development-format variant, and ConTeXt runs on LuaMetaTeX. The
 * [SourceCapable] marker identifies targets that support origin and source
 * queries. Plain TeX, LaTeX, and ConTeXt all implement it; the first-party
 * engine backend provides plain-TeX lookup, while the transitional backend
 * reports plain origin and source as unsupported.
 */
public sealed interface TeXTarget {
    /** The macro language loaded by this target. */
    public val format: TeXFormat

    /** The engine interpreting the format. */
    public val engine: TeXEngine

    /**
     * A target that supports origin and source inspection.
     *
     * [Plain], [LaTeX], and [Context] implement this marker.
     */
    public sealed interface SourceCapable : TeXTarget

    /**
     * Plain TeX loaded by one of the supported engines.
     *
     * @property engine the engine interpreting the plain format.
     */
    public data class Plain(
        override val engine: TeXEngine = TeXEngine.PDF,
    ) : SourceCapable {
        init {
            require(engine != TeXEngine.LUAMETATEX) {
                "Plain TeX targets do not support the LuaMetaTeX engine."
            }
        }

        override val format: TeXFormat
            get() = TeXFormat.PLAIN
    }

    /**
     * LaTeX loaded by one of the supported engines.
     *
     * @property engine the engine interpreting the LaTeX format.
     * @property development whether the backend should load the `-dev`
     *   format variant.
     */
    public data class LaTeX(
        override val engine: TeXEngine = TeXEngine.PDF,
        public val development: Boolean = false,
    ) : SourceCapable {
        init {
            require(engine != TeXEngine.LUAMETATEX) {
                "LaTeX targets do not support the LuaMetaTeX engine."
            }
        }

        override val format: TeXFormat
            get() = TeXFormat.LATEX
    }

    /**
     * ConTeXt loaded by LuaMetaTeX.
     *
     * @property engine the engine interpreting ConTeXt. Only
     *   [TeXEngine.LUAMETATEX] is supported.
     */
    public data class Context(
        override val engine: TeXEngine = TeXEngine.LUAMETATEX,
    ) : SourceCapable {
        init {
            require(engine == TeXEngine.LUAMETATEX) {
                "ConTeXt targets require the LuaMetaTeX engine."
            }
        }

        override val format: TeXFormat
            get() = TeXFormat.CONTEXT
    }
}
