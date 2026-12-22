// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.texdef

import org.islandoftex.cartouche.ControlSequence
import org.islandoftex.cartouche.FactResult
import org.islandoftex.cartouche.InspectionFailureKind
import org.islandoftex.cartouche.InspectionSession
import org.islandoftex.cartouche.ProcessResult
import org.islandoftex.cartouche.ProcessRunner
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.QueryResult
import org.islandoftex.cartouche.TeXTarget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class TexdefInspectSourceTest {
    @Test
    fun `an inspect query reports a meaning-only source answer as a fact failure`() {
        val meaning = "\\protected\\long macro:->\\scan_stop: \\tex_par:D"
        val runner =
            ProcessRunner { command ->
                when {
                    "--value" in command.arguments -> {
                        ProcessResult(
                            0,
                            "\\the\\par:\n",
                            "\n\\the\\par:\nError: Given command sequence does not contain a value.\n\n",
                        )
                    }

                    "--Find" in command.arguments -> {
                        ProcessResult(0, "\\par:\n$meaning\n", "")
                    }

                    "--source" in command.arguments -> {
                        ProcessResult(0, "\\par:\n$meaning\n", "")
                    }

                    else -> {
                        ProcessResult(0, "\\par:\n$meaning\n", "")
                    }
                }
            }
        val backend = TexdefBackend(runner)

        val inspect =
            assertIs<QueryResult.Inspect>(
                backend.execute(
                    InspectionSession(target = TeXTarget.LaTeX()),
                    Query.Inspect(ControlSequence("par")),
                ),
            )

        val origin = assertIs<FactResult.Failure>(inspect.origin)
        val source = assertIs<FactResult.Failure>(inspect.source)
        assertEquals(InspectionFailureKind.NOT_FOUND, origin.diagnostic.kind)
        assertEquals(InspectionFailureKind.NOT_FOUND, source.diagnostic.kind)
        assertTrue(inspect.hasFailure)
    }
}
