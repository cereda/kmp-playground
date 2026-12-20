// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine

import org.islandoftex.cartouche.ControlSequence
import org.islandoftex.cartouche.FactResult
import org.islandoftex.cartouche.InspectionFailureKind
import org.islandoftex.cartouche.InspectionSession
import org.islandoftex.cartouche.ProcessResult
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.QueryResult
import org.islandoftex.cartouche.TeXTarget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class TeXEngineBackendQueryCoverageTest {
    @Test
    fun `an inspection preserves failures from every fact`() {
        val fixture = fixture()
        fixture.runner.omitAnswer = true

        val result =
            fixture.backend.execute(
                session(TeXTarget.LaTeX()),
                Query.Inspect(ControlSequence("section")),
            )

        val inspection = assertIs<QueryResult.Inspect>(result)
        assertIs<FactResult.Failure>(inspection.meaning)
        assertIs<FactResult.Failure>(inspection.value)
        assertIs<FactResult.Failure>(inspection.origin)
        assertIs<FactResult.Failure>(inspection.source)
        assertTrue(inspection.hasFailure)
    }

    @Test
    fun `a value document compile error is reported after a valid meaning`() {
        val fixture = fixture()
        fixture.runner.meaningText = "\\dimen124"
        fixture.runner.valueEngineResult =
            ProcessResult(
                exitCode = 1,
                standardOutput = "",
                standardError = "! LaTeX Error: the value is invalid.",
            )

        val result =
            fixture.backend.execute(
                session(TeXTarget.LaTeX()),
                Query.Value(ControlSequence("textwidth")),
            )

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.COMPILE_ERROR, failure.diagnostic.kind)
        assertEquals(1, failure.diagnostic.exitCode)
    }

    @Test
    fun `a missing asset in a value document takes precedence over its missing value`() {
        val fixture = fixture()
        fixture.runner.meaningText = "\\dimen124"
        fixture.runner.emitValueMissingAssetMarker = true

        val result =
            fixture.backend.execute(
                session(TeXTarget.LaTeX()),
                Query.Value(ControlSequence("textwidth")),
            )

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.MISSING_ASSET, failure.diagnostic.kind)
        assertTrue(failure.diagnostic.message.contains("article.cls"))
    }

    @Test
    fun `an origin without a source or engine-reported file is not found`() {
        val fixture = fixture()
        fixture.runner.omitOriginFile = true

        val result =
            fixture.backend.execute(
                session(TeXTarget.LaTeX()),
                Query.Origin(ControlSequence("section")),
            )

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.NOT_FOUND, failure.diagnostic.kind)
    }

    @Test
    fun `an undefined source control sequence is not found`() {
        val fixture = fixture()
        fixture.runner.meaningText = "undefined"

        val result =
            fixture.backend.execute(
                session(TeXTarget.LaTeX()),
                Query.Source(ControlSequence("missing")),
            )

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.NOT_FOUND, failure.diagnostic.kind)
        assertTrue(failure.diagnostic.message.contains("undefined"))
    }

    @Test
    fun `availability is false when the inventory tool cannot be reached`() {
        val fixture = fixture()
        fixture.fileSystem.executables.remove("kpsewhich")

        assertFalse(fixture.backend.isAvailable())
    }

    private fun fixture(): Fixture {
        val fileSystem = FakeEngineFileSystem()
        val runner = FakeEngineRunner(fileSystem)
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
        return Fixture(backend, runner, fileSystem)
    }

    private fun session(target: TeXTarget): InspectionSession =
        InspectionSession(
            target = target,
            documentClass = null,
            dependencies = emptyList(),
            contexts = emptyList(),
        )

    private data class Fixture(
        val backend: TeXEngineBackend,
        val runner: FakeEngineRunner,
        val fileSystem: FakeEngineFileSystem,
    )
}
