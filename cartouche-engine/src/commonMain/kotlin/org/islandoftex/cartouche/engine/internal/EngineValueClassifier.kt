// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine.internal

/** Classifies TeX meanings whose values have a safe textual representation. */
internal object EngineValueClassifier {
    /** Whether one meaning denotes a supported textual internal quantity. */
    fun supports(meaning: String): Boolean =
        meaning in SCALAR_PARAMETER_MEANINGS ||
            REGISTER_ALIAS_MEANING.matches(meaning) ||
            CHARACTER_DEFINITION_MEANING.matches(meaning) ||
            CONSTANT_DIMENSION_MEANING.matches(meaning)

    /** Whether a control-sequence name alone can safely identify a probeable value. */
    fun supportsPrimitiveName(name: String): Boolean {
        val meaning = "\\$name"
        return meaning in SCALAR_PARAMETER_MEANINGS ||
            REGISTER_ALIAS_MEANING.matches(meaning)
    }

    /** Whether the single-document TeX guard emits a value for one query and meaning. */
    fun supportsCombinedValue(
        name: String,
        meaning: String,
    ): Boolean =
        (supportsPrimitiveName(name) && meaning == "\\$name") ||
            REGISTER_ALIAS_MEANING.matches(meaning) ||
            CHARACTER_DEFINITION_MEANING.matches(meaning)

    private val SCALAR_PARAMETER_MEANINGS =
        scalarParameterNames(
            """
            pretolerance tolerance hbadness vbadness linepenalty hyphenpenalty
            exhyphenpenalty binoppenalty relpenalty clubpenalty widowpenalty
            displaywidowpenalty brokenpenalty predisplaypenalty postdisplaypenalty
            interlinepenalty floatingpenalty outputpenalty doublehyphendemerits
            finalhyphendemerits adjdemerits looseness pausing holdinginserts
            tracingonline tracingmacros tracingstats tracingparagraphs tracingpages
            tracingoutput tracinglostchars tracingcommands tracingrestores language
            uchyph lefthyphenmin righthyphenmin globaldefs defaulthyphenchar
            defaultskewchar escapechar endlinechar newlinechar maxdeadcycles
            hangafter fam mag delimiterfactor time day month year showboxbreadth
            showboxdepth errorcontextlines
            hfuzz vfuzz overfullrule emergencystretch hsize vsize maxdepth
            splitmaxdepth boxmaxdepth lineskiplimit delimitershortfall
            nulldelimiterspace scriptspace mathsurround predisplaysize displaywidth
            displayindent parindent hangindent hoffset voffset
            baselineskip lineskip parskip abovedisplayskip abovedisplayshortskip
            belowdisplayskip belowdisplayshortskip leftskip rightskip topskip
            splittopskip tabskip spaceskip xspaceskip parfillskip
            thinmuskip medmuskip thickmuskip lastskip currentgrouplevel
            predisplaydirection pdfoutput pdfminorversion pdfmajorversion
            pdflastobj pdflastxform pdfsuppressptexinfo luatexversion XeTeXversion
            """,
        )
    private val REGISTER_ALIAS_MEANING =
        Regex("^\\\\(?:count|dimen|skip|muskip)[0-9]+$")
    private val CHARACTER_DEFINITION_MEANING = Regex("^\\\\(?:char|mathchar)\"[0-9A-Fa-f]+$")
    private val CONSTANT_DIMENSION_MEANING = Regex("^constant dimension -?[0-9]+(?:\\.[0-9]+)?pt$")
}

private fun scalarParameterNames(names: String): Set<String> =
    names
        .trim()
        .split(WHITESPACE)
        .mapTo(mutableSetOf()) { name -> "\\$name" }

private val WHITESPACE = Regex("\\s+")
