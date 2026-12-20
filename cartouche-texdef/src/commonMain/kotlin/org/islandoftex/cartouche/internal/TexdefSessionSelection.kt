// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.internal

import org.islandoftex.cartouche.ComponentKind
import org.islandoftex.cartouche.InspectionSession
import org.islandoftex.cartouche.PackageDependency

/** Reports whether the session explicitly selected one component. */
internal fun InspectionSession.selects(
    kind: ComponentKind,
    name: String,
): Boolean =
    when {
        kind == ComponentKind.PACKAGE -> {
            dependencies
                .filterIsInstance<PackageDependency>()
                .any { dependency -> dependency.name == name }
        }

        kind == ComponentKind.CLASS -> {
            documentClass?.name == name
        }

        else -> {
            false
        }
    }
