// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine

import org.islandoftex.cartouche.PackageDependency
import org.islandoftex.cartouche.QueryKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Tests the resource corpus's own small, deterministic parser. */
class EngineCorpusParserTest {
    @Test
    fun `a minimal case is parsed`() {
        val cases =
            EngineCorpus.parse(
                """
                [meaning-example]
                kind=meaning
                request=example
                target=plain
                engine=pdf
                meaning=macro:->body
                """.trimIndent(),
            )

        val case = cases.single()
        assertEquals("meaning-example", case.id)
        assertEquals(QueryKind.MEANING, case.query.kind)
        assertEquals("macro:->body", case.meaning)
        assertTrue(case.dependencies.isEmpty())
    }

    @Test
    fun `ordered package dependencies are parsed`() {
        val cases =
            EngineCorpus.parse(
                """
                [meaning-example]
                kind=meaning
                request=example
                target=latex
                engine=pdf
                meaning=macro:->body
                package=amsmath|leqno
                package=fontenc
                """.trimIndent(),
            )

        val dependencies =
            cases.single().dependencies.map { dependency ->
                assertIs<PackageDependency>(dependency)
                dependency
            }
        assertEquals(listOf("amsmath", "fontenc"), dependencies.map { it.name })
        assertEquals(listOf("leqno"), dependencies.first().options)
    }

    @Test
    fun `a property before a section is rejected`() {
        assertFailsWith<IllegalArgumentException> {
            EngineCorpus.parse("kind=meaning")
        }
    }

    @Test
    fun `an invalid property is rejected`() {
        assertFailsWith<IllegalArgumentException> {
            EngineCorpus.parse(
                """
                [meaning-example]
                invalid
                """.trimIndent(),
            )
        }
    }

    @Test
    fun `a duplicate section is rejected`() {
        assertFailsWith<IllegalArgumentException> {
            EngineCorpus.parse(
                """
                [meaning-example]
                kind=meaning
                request=example
                target=plain
                engine=pdf
                meaning=macro:->body

                [meaning-example]
                kind=meaning
                request=other
                target=plain
                engine=pdf
                meaning=macro:->other
                """.trimIndent(),
            )
        }
    }
}
