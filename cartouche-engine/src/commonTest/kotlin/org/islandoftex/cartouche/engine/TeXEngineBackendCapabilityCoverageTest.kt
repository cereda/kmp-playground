// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine

import org.islandoftex.cartouche.DefinitionCatalogDetail
import org.islandoftex.cartouche.DefinitionCatalogScope
import org.islandoftex.cartouche.DocumentClass
import org.islandoftex.cartouche.InspectionFailureKind
import org.islandoftex.cartouche.InspectionSession
import org.islandoftex.cartouche.PackageDependency
import org.islandoftex.cartouche.ProcessResult
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.QueryResult
import org.islandoftex.cartouche.TeXTarget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class TeXEngineBackendCapabilityCoverageTest {
    @Test
    fun `an unportable PGF handler path is not found`() {
        val fixture = fixture()

        val result =
            fixture.backend.execute(
                session(TeXTarget.LaTeX()),
                Query.PGFKey("path with spaces"),
            )

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.NOT_FOUND, failure.diagnostic.kind)
    }

    @Test
    fun `a catalog with a missing dependency reports its missing asset`() {
        val fixture = fixture()

        val result =
            fixture.backend.execute(
                session(
                    TeXTarget.LaTeX(),
                    dependencies = listOf(PackageDependency("missing-package")),
                ),
                Query.DefinitionCatalog(),
            )

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.MISSING_ASSET, failure.diagnostic.kind)
    }

    @Test
    fun `a malformed catalog inventory is reported`() {
        val fixture = fixture()
        fixture.runner.engineOutputProvider = { _, _ ->
            ProcessResult(0, "not a protocol answer", "")
        }

        val result =
            fixture.backend.execute(
                session(TeXTarget.LaTeX()),
                Query.DefinitionCatalog(),
            )

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.MALFORMED_OUTPUT, failure.diagnostic.kind)
    }

    @Test
    fun `catalog meanings must cover every discovered name`() {
        val fixture = fixture()
        fixture.fileSystem.files["/tex/article.cls"] = "\\newcommand{\\visible}{one}\n"
        fixture.runner.catalogMeanings = mapOf("other" to "macro:->other")

        val result =
            fixture.backend.execute(
                session(TeXTarget.LaTeX()),
                Query.DefinitionCatalog(
                    scope = DefinitionCatalogScope.SELECTED_COMPONENTS,
                    detail = DefinitionCatalogDetail.MEANINGS,
                ),
            )

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.MALFORMED_OUTPUT, failure.diagnostic.kind)
    }

    @Test
    fun `an empty catalog does not request meanings`() {
        val fixture = fixture()

        val result =
            fixture.backend.execute(
                session(TeXTarget.LaTeX()),
                Query.DefinitionCatalog(
                    scope = DefinitionCatalogScope.SELECTED_COMPONENTS,
                    detail = DefinitionCatalogDetail.MEANINGS,
                ),
            )

        val catalog = assertIs<QueryResult.DefinitionCatalog>(result)
        assertTrue(catalog.files.isEmpty())
    }

    @Test
    fun `an explicit document class contributes to a selected catalog`() {
        val fixture = fixture()
        fixture.fileSystem.files["/tex/article.cls"] = "\\newcommand{\\visible}{one}\n"
        fixture.runner.catalogMeanings = mapOf("visible" to "macro:->one")

        val result =
            fixture.backend.execute(
                session(
                    TeXTarget.LaTeX(),
                    documentClass = DocumentClass("article"),
                ),
                Query.DefinitionCatalog(
                    scope = DefinitionCatalogScope.SELECTED_COMPONENTS,
                    detail = DefinitionCatalogDetail.MEANINGS,
                ),
            )

        val catalog = assertIs<QueryResult.DefinitionCatalog>(result)
        assertEquals(
            listOf("visible"),
            catalog.files
                .single()
                .definitions
                .map { entry -> entry.controlSequence.name },
        )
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

    private fun session(
        target: TeXTarget,
        documentClass: DocumentClass? = null,
        dependencies: List<PackageDependency> = emptyList(),
    ): InspectionSession =
        InspectionSession(
            target = target,
            documentClass = documentClass,
            dependencies = dependencies,
        )

    private data class Fixture(
        val backend: TeXEngineBackend,
        val runner: FakeEngineRunner,
        val fileSystem: FakeEngineFileSystem,
    )
}
