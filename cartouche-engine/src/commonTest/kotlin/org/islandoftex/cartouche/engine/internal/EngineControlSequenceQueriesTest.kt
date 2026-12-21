// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine.internal

import org.islandoftex.cartouche.ControlSequence
import org.islandoftex.cartouche.FactResult
import org.islandoftex.cartouche.InspectionDiagnostic
import org.islandoftex.cartouche.InspectionFailureKind
import org.islandoftex.cartouche.InspectionSession
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.QueryResult
import org.islandoftex.cartouche.TeXTarget
import org.islandoftex.cartouche.engine.FakeEngineFileSystem
import org.islandoftex.cartouche.engine.FakeEngineRunner
import org.islandoftex.cartouche.engine.TeXEngineBackend
import org.islandoftex.cartouche.engine.TeXEngineConfiguration
import org.islandoftex.cartouche.engine.TeXEngineExecutables
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class EngineControlSequenceQueriesTest {
    @Test
    fun `fact conversion rejects results with the wrong shape`() {
        val queries = controlSequenceQueries()
        val wrongResult = QueryResult.Value(Query.Value(ControlSequence("section")), "value")

        assertIs<FactResult.Failure>(queries.meaningFact(wrongResult))
        assertIs<FactResult.Failure>(queries.originFact(wrongResult))
        assertIs<FactResult.Failure>(queries.sourceFact(wrongResult))
    }

    @Test
    fun `an unsupported failure remains an unsupported fact`() {
        val queries = controlSequenceQueries()
        val failure =
            QueryResult.Failure(
                Query.Meaning(ControlSequence("section")),
                InspectionDiagnostic(
                    InspectionFailureKind.UNSUPPORTED,
                    "unsupported",
                    null,
                ),
            )

        assertIs<FactResult.Unsupported>(queries.meaningFact(failure))
    }

    @Test
    fun `missing assets stop every control-sequence query`() {
        val fileSystem = FakeEngineFileSystem()
        val runner = FakeEngineRunner(fileSystem)
        fileSystem.executables.remove("kpsewhich")
        val backend =
            TeXEngineBackend(
                runner = runner,
                configuration =
                    TeXEngineConfiguration(
                        executables = TeXEngineExecutables(),
                        kpseWhich = "kpsewhich",
                        workingDirectory = null,
                        timeout = null,
                    ),
                fileSystem = fileSystem,
            )
        val queries =
            listOf(
                Query.Meaning(ControlSequence("section")),
                Query.Value(ControlSequence("section")),
                Query.Origin(ControlSequence("section")),
                Query.Source(ControlSequence("section")),
            )

        queries.forEach { query ->
            val result =
                backend.execute(
                    InspectionSession(target = TeXTarget.LaTeX()),
                    query,
                )

            val failure = assertIs<QueryResult.Failure>(result)
            assertEquals(InspectionFailureKind.MISSING_ASSET, failure.diagnostic.kind)
        }
    }

    @Test
    fun `missing assets fail every fact of an inspection`() {
        val fileSystem = FakeEngineFileSystem()
        val runner = FakeEngineRunner(fileSystem)
        fileSystem.executables.remove("kpsewhich")
        val backend =
            TeXEngineBackend(
                runner = runner,
                configuration =
                    TeXEngineConfiguration(
                        executables = TeXEngineExecutables(),
                        kpseWhich = "kpsewhich",
                        workingDirectory = null,
                        timeout = null,
                    ),
                fileSystem = fileSystem,
            )

        val result =
            backend.execute(
                InspectionSession(target = TeXTarget.LaTeX()),
                Query.Inspect(ControlSequence("section")),
            )

        val inspection = assertIs<QueryResult.Inspect>(result)
        listOf(
            inspection.meaning,
            inspection.value,
            inspection.origin,
            inspection.source,
        ).forEach { fact ->
            val failure = assertIs<FactResult.Failure>(fact)
            assertEquals(InspectionFailureKind.MISSING_ASSET, failure.diagnostic.kind)
        }
    }

    private fun controlSequenceQueries(): EngineControlSequenceQueries {
        val fileSystem = FakeEngineFileSystem()
        val runner = FakeEngineRunner(fileSystem)
        return EngineControlSequenceQueries(
            EngineInspectionRunner(runner, TeXEngineConfiguration(), fileSystem),
            fileSystem,
        )
    }
}
