// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.homeport

/**
 * The environment's own face: the variables' reader. The seam the
 * proofs fake — the library reads the real environment, the proofs
 * read their own.
 */
internal fun interface EnvironmentReader {
    /**
     * The variable's own value; null when the environment cannot
     * speak it (the variable is not set at all).
     */
    fun read(name: String): String?
}
