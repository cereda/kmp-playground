// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine.internal

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Tests the semantic classification of textual TeX values. */
class EngineValueClassifierTest {
    @Test
    fun `scalar internal quantities and numeric register aliases are values`() {
        val meanings =
            listOf(
                "\\pretolerance",
                "\\hfuzz",
                "\\baselineskip",
                "\\parskip",
                "\\thinmuskip",
                "\\lastskip",
                "\\currentgrouplevel",
                "\\predisplaydirection",
                "\\pdfminorversion",
                "\\luatexversion",
                "\\XeTeXversion",
                "\\count42",
                "\\dimen42",
                "\\skip42",
                "\\muskip42",
                "\\char\"41",
                "\\mathchar\"1234",
                "constant dimension 426.78743pt",
                "constant dimension -12.5pt",
            )

        meanings.forEach { meaning ->
            assertTrue(EngineValueClassifier.supports(meaning), meaning)
        }
    }

    @Test
    fun `actions token lists and malformed register names are not values`() {
        val meanings =
            listOf(
                "macro:->body",
                "\\relax",
                "\\box9",
                "\\toks42",
                "\\everypar",
                "\\dimen@",
                "\\skipfoo",
                "\\glue42",
                "\\count",
                "\\catcodepoint",
                "\\pdfsavepos",
                "\\pdfobj",
                "\\pdfximage",
                "\\luatexrevision",
                "\\XeTeXrevision",
                "\\charZZ",
            )

        meanings.forEach { meaning ->
            assertFalse(EngineValueClassifier.supports(meaning), meaning)
        }
    }
}
