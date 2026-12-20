// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine

import org.islandoftex.cartouche.ComponentKind
import org.islandoftex.cartouche.ControlSequence
import org.islandoftex.cartouche.Query
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class EngineQueryTest {
    @Test
    fun `control-sequence queries expose the addressed sequence`() {
        val sequence = ControlSequence("section")
        val queries =
            listOf(
                Query.Inspect(sequence),
                Query.Meaning(sequence),
                Query.Value(sequence),
                Query.Origin(sequence),
                Query.Source(sequence),
            )

        queries.forEach { query ->
            assertEquals(sequence, query.controlSequence)
        }
    }

    @Test
    fun `capability queries do not address a control sequence`() {
        val queries =
            listOf<Query<*>>(
                Query.EnvironmentEndpoints("quote"),
                Query.PGFKey("/tikz/draw"),
                Query.DefinitionCatalog(),
                Query.ComponentMetadata("amsmath", ComponentKind.PACKAGE),
            )

        queries.forEach { query ->
            assertFailsWith<IllegalStateException> {
                query.controlSequence
            }
        }
    }
}
