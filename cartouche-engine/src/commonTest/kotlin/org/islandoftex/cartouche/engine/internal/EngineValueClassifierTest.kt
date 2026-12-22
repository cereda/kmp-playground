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
    fun `primitive names require supported scalar or register names`() {
        listOf("hsize", "parskip", "count0", "muskip42").forEach { name ->
            assertTrue(EngineValueClassifier.supportsPrimitiveName(name), name)
        }
        listOf("relax", "box9", "textwidth", "count", "countx").forEach { name ->
            assertFalse(EngineValueClassifier.supportsPrimitiveName(name), name)
        }
    }

    @Test
    fun `combined value guard mirrors single-document shapes`() {
        assertTrue(EngineValueClassifier.supportsCombinedValue("hsize", "\\hsize"))
        assertTrue(EngineValueClassifier.supportsCombinedValue("textwidth", "\\dimen124"))
        assertTrue(EngineValueClassifier.supportsCombinedValue("answer", "\\char\"41"))
        assertTrue(EngineValueClassifier.supportsCombinedValue("answer", "\\mathchar\"1234"))
        assertFalse(EngineValueClassifier.supportsCombinedValue("textwidth", "\\baselineskip"))
        assertFalse(EngineValueClassifier.supportsCombinedValue("answer", "constant dimension 1.0pt"))
        assertFalse(EngineValueClassifier.supportsCombinedValue("section", "macro:->body"))
        assertFalse(EngineValueClassifier.supportsCombinedValue("hsize", "\\vsize"))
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
