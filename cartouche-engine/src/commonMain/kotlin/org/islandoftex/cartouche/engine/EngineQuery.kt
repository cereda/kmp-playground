// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine

import org.islandoftex.cartouche.ControlSequence
import org.islandoftex.cartouche.Query

/** The control sequence addressed by a control-sequence query. */
internal val Query<*>.controlSequence: ControlSequence
    get() =
        when (this) {
            is Query.Inspect -> controlSequence

            is Query.Meaning -> controlSequence

            is Query.Value -> controlSequence

            is Query.Origin -> controlSequence

            is Query.Source -> controlSequence

            is Query.EnvironmentEndpoints,
            is Query.PGFKey,
            is Query.DefinitionCatalog,
            is Query.ComponentMetadata,
            -> error("This query does not address a control sequence.")
        }
