// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine

import org.islandoftex.cartouche.ComponentDependency
import org.islandoftex.cartouche.ComponentKind
import org.islandoftex.cartouche.DefinitionCatalogDetail
import org.islandoftex.cartouche.DefinitionCatalogScope
import org.islandoftex.cartouche.DefinitionOrigin
import org.islandoftex.cartouche.DefinitionVisibility
import org.islandoftex.cartouche.EnvironmentFileDependency
import org.islandoftex.cartouche.FactResult
import org.islandoftex.cartouche.InputDependency
import org.islandoftex.cartouche.InspectionSession
import org.islandoftex.cartouche.ModuleDependency
import org.islandoftex.cartouche.PGFKeyMode
import org.islandoftex.cartouche.PackageDependency
import org.islandoftex.cartouche.ProductDependency
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.QueryResult
import org.islandoftex.cartouche.SourceExcerpt
import org.islandoftex.cartouche.TeXEngine
import org.islandoftex.cartouche.TeXTarget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Exercises capability queries across every supported engine and target. */
class TeXEngineBackendCapabilityMatrixTest {
    @Test
    fun `environment endpoints preserve supported facts for every target and engine`() {
        targets().forEach { target ->
            val fixture = fixture()
            val isContext = target is TeXTarget.Context
            val source =
                when (target) {
                    is TeXTarget.LaTeX -> "/tex/article.cls"
                    is TeXTarget.Context -> "/tex/t-cartoucheendpoints.mkxl"
                    is TeXTarget.Plain -> "/tex/plain.tex"
                }
            val definitions =
                if (isContext) {
                    "\\def\\startquote{begin}\n\\def\\stopquote{end}\n"
                } else {
                    ENVIRONMENT_DEFINITIONS
                }
            fixture.fileSystem.files["/tex/plain.tex"] = definitions
            fixture.fileSystem.files["/tex/pdftex.tex"] = ""
            fixture.fileSystem.files["/tex/luatex.tex"] = ""
            fixture.fileSystem.files["/tex/xetex.tex"] = ""
            fixture.fileSystem.files["/tex/latex.ltx"] = ""
            fixture.fileSystem.files["/tex/article.cls"] = definitions
            fixture.fileSystem.files[source] = definitions
            if (isContext) {
                fixture.runner.kpsePaths["t-cartoucheendpoints.mkxl"] = source
            }
            fixture.runner.originFile = source
            fixture.runner.recorderInputs = listOf(source)
            val session =
                InspectionSession(
                    target = target,
                    dependencies =
                        if (isContext) {
                            listOf(ModuleDependency("cartoucheendpoints"))
                        } else {
                            emptyList()
                        },
                )

            val result =
                fixture.backend.execute(
                    session,
                    Query.EnvironmentEndpoints("quote"),
                )

            val endpoints = assertIs<QueryResult.EnvironmentEndpoints>(result, target.toString())
            listOf(endpoints.begin, endpoints.end).forEach { endpoint ->
                assertEndpointFacts(target, source, endpoint)
            }
            assertFalse(endpoints.hasFailure, target.toString())
        }
    }

    private fun assertEndpointFacts(
        target: TeXTarget,
        source: String,
        endpoint: QueryResult.EnvironmentEndpoint,
    ) {
        val label = target.toString()
        assertIs<FactResult.Success<String>>(endpoint.meaning, label)
        if (target is TeXTarget.SourceCapable) {
            assertEquals(
                source,
                assertIs<FactResult.Success<DefinitionOrigin>>(endpoint.origin, label).value.path,
                label,
            )
            assertEquals(
                source,
                assertIs<FactResult.Success<SourceExcerpt>>(endpoint.source, label).value.location?.file,
                label,
            )
        } else {
            assertIs<FactResult.Unsupported>(endpoint.origin, label)
            assertIs<FactResult.Unsupported>(endpoint.source, label)
        }
        assertFalse(endpoint.hasFailure, label)
    }

    @Test
    fun `handlers for PGF preserve their facts for every LaTeX engine`() {
        latexEngines().forEach { engine ->
            val fixture = fixture()
            fixture.fileSystem.files["/tex/pgfkeys.sty"] = PGF_DEFINITIONS
            fixture.runner.originFile = "/tex/pgfkeys.sty"
            fixture.runner.recorderInputs = listOf("/tex/pgfkeys.sty")

            val common =
                assertIs<QueryResult.PGFKey>(
                    fixture.backend.execute(
                        InspectionSession(
                            target = TeXTarget.LaTeX(engine),
                        ),
                        Query.PGFKey("/cartouche/key", PGFKeyMode.COMMON),
                    ),
                )
            val exact =
                assertIs<QueryResult.PGFKey>(
                    fixture.backend.execute(
                        InspectionSession(
                            target = TeXTarget.LaTeX(engine),
                        ),
                        Query.PGFKey("/exact/key", PGFKeyMode.EXACT),
                    ),
                )

            assertEquals("pgfk@/cartouche/key/.@cmd", common.handler.name, engine.name)
            assertEquals("pgfk@/exact/key", exact.handler.name, engine.name)
            assertIs<FactResult.Success<String>>(common.meaning, engine.name)
            assertIs<FactResult.Success<DefinitionOrigin>>(common.origin, engine.name)
            assertIs<FactResult.Success<SourceExcerpt>>(common.source, engine.name)
            assertFalse(common.hasFailure, engine.name)
            assertFalse(exact.hasFailure, engine.name)
        }
    }

    @Test
    fun `selected component catalogs preserve their definitions for every target and engine`() {
        targets().forEach { target ->
            val fixture = fixture()
            val session = selectedComponentSession(target, fixture)

            val result =
                fixture.backend.execute(
                    session,
                    Query.DefinitionCatalog(
                        scope = DefinitionCatalogScope.SELECTED_COMPONENTS,
                        detail = DefinitionCatalogDetail.NAMES,
                    ),
                )

            val catalog = assertIs<QueryResult.DefinitionCatalog>(result, target.toString())
            val names = catalog.files.flatMap { file -> file.definitions }.map { entry -> entry.controlSequence.name }
            val expected =
                when (target) {
                    is TeXTarget.Plain -> {
                        setOf("inputDefinition")
                    }

                    is TeXTarget.LaTeX -> {
                        setOf("classDefinition", "packageDefinition")
                    }

                    is TeXTarget.Context -> {
                        setOf(
                            "moduleDefinition",
                            "environmentDefinition",
                            "productDefinition",
                            "componentDefinition",
                        )
                    }
                }
            assertEquals(expected, names.toSet(), target.toString())
            assertFalse(catalog.hasFailure, target.toString())
        }
    }

    private fun selectedComponentSession(
        target: TeXTarget,
        fixture: Fixture,
    ): InspectionSession =
        when (target) {
            is TeXTarget.Plain -> {
                fixture.fileSystem.files["/tex/input.tex"] = "\\newcommand{\\inputDefinition}{one}\n"
                fixture.runner.recorderInputs = listOf("/tex/input.tex")
                InspectionSession(
                    target = target,
                    dependencies = listOf(InputDependency("input")),
                )
            }

            is TeXTarget.LaTeX -> {
                fixture.fileSystem.files["/tex/article.cls"] =
                    "\\newcommand{\\classDefinition}{one}\n"
                fixture.fileSystem.files["/tex/amsmath.sty"] =
                    "\\newcommand{\\packageDefinition}{two}\n"
                fixture.runner.recorderInputs =
                    listOf("/tex/article.cls", "/tex/amsmath.sty")
                InspectionSession(
                    target = target,
                    dependencies = listOf(PackageDependency("amsmath")),
                )
            }

            is TeXTarget.Context -> {
                fixture.fileSystem.files["/tex/t-mymodule.mkxl"] =
                    "\\newcommand{\\moduleDefinition}{one}\n"
                fixture.fileSystem.files["/tex/contextenvironment.tex"] =
                    "\\newcommand{\\environmentDefinition}{two}\n"
                fixture.fileSystem.files["/tex/myproduct.tex"] =
                    "\\newcommand{\\productDefinition}{three}\n"
                fixture.fileSystem.files["/tex/mycomponent.tex"] =
                    "\\newcommand{\\componentDefinition}{four}\n"
                fixture.runner.kpsePaths["t-mymodule.mkxl"] = "/tex/t-mymodule.mkxl"
                fixture.runner.kpsePaths["contextenvironment.tex"] =
                    "/tex/contextenvironment.tex"
                fixture.runner.kpsePaths["myproduct.tex"] = "/tex/myproduct.tex"
                fixture.runner.kpsePaths["mycomponent.tex"] = "/tex/mycomponent.tex"
                fixture.runner.recorderInputs =
                    listOf(
                        "/tex/t-mymodule.mkxl",
                        "/tex/contextenvironment.tex",
                        "/tex/myproduct.tex",
                        "/tex/mycomponent.tex",
                    )
                InspectionSession(
                    target = target,
                    dependencies =
                        listOf(
                            ModuleDependency("mymodule"),
                            EnvironmentFileDependency("contextenvironment"),
                            ProductDependency("myproduct.tex"),
                            ComponentDependency("mycomponent.tex"),
                        ),
                )
            }
        }

    @Test
    fun `session catalogs preserve complete definitions for every target and engine`() {
        targets().forEach { target ->
            val fixture = fixture()
            val session =
                when (target) {
                    is TeXTarget.Plain -> {
                        fixture.fileSystem.files["/tex/input.tex"] = PLAIN_DEFINITIONS
                        fixture.runner.recorderInputs = listOf("/tex/input.tex")
                        fixture.runner.catalogMeanings = plainMeanings
                        InspectionSession(
                            target = target,
                            dependencies = listOf(InputDependency("input")),
                        )
                    }

                    is TeXTarget.LaTeX -> {
                        fixture.fileSystem.files["/tex/article.cls"] = CLASS_DEFINITIONS
                        fixture.fileSystem.files["/tex/amsmath.sty"] = PACKAGE_DEFINITIONS
                        fixture.runner.recorderInputs =
                            listOf("/tex/article.cls", "/tex/amsmath.sty")
                        fixture.runner.catalogMeanings = latexMeanings
                        InspectionSession(
                            target = target,
                            dependencies = listOf(PackageDependency("amsmath")),
                        )
                    }

                    is TeXTarget.Context -> {
                        fixture.fileSystem.files["/tex/t-mymodule.mkxl"] = PLAIN_DEFINITIONS
                        fixture.runner.kpsePaths["t-mymodule.mkxl"] = "/tex/t-mymodule.mkxl"
                        fixture.runner.recorderInputs = listOf("/tex/t-mymodule.mkxl")
                        fixture.runner.catalogMeanings = plainMeanings
                        InspectionSession(
                            target = target,
                            dependencies = listOf(ModuleDependency("mymodule")),
                        )
                    }
                }

            val result =
                fixture.backend.execute(
                    session,
                    Query.DefinitionCatalog(
                        scope = DefinitionCatalogScope.SESSION,
                        visibility = DefinitionVisibility.COMPLETE,
                        detail = DefinitionCatalogDetail.FULL,
                    ),
                )

            val catalog = assertIs<QueryResult.DefinitionCatalog>(result, target.toString())
            val entries = catalog.files.flatMap { file -> file.definitions }
            val expected =
                when (target) {
                    is TeXTarget.Plain -> setOf("visible", "@internal")
                    is TeXTarget.LaTeX -> setOf("visible", "@internal", "packageVisible", "packageInternal")
                    is TeXTarget.Context -> setOf("visible", "@internal")
                }
            assertEquals(expected, entries.map { entry -> entry.controlSequence.name }.toSet(), target.toString())
            assertTrue(entries.all { entry -> entry.source != null }, target.toString())
            assertFalse(catalog.hasFailure, target.toString())
        }
    }

    @Test
    fun `component metadata preserves its optional facts for every LaTeX engine`() {
        latexEngines().forEach { engine ->
            val fixture = fixture()
            fixture.fileSystem.files["/tex/example.sty"] =
                "\\ProvidesPackage{example}[2024-01-02 v1.2 A test package]\n"

            val result =
                fixture.backend.execute(
                    InspectionSession(
                        target = TeXTarget.LaTeX(engine),
                    ),
                    Query.ComponentMetadata("example", ComponentKind.PACKAGE),
                )

            val metadata = assertIs<QueryResult.ComponentMetadata>(result, engine.name)
            assertEquals("1.2", metadata.version, engine.name)
            assertEquals("2024-01-02", metadata.date, engine.name)
            assertEquals("A test package", metadata.description, engine.name)
            assertEquals("/tex/example.sty", metadata.file?.path, engine.name)
            assertFalse(metadata.hasFailure, engine.name)
        }
    }

    @Test
    fun `class metadata preserves its optional facts for every LaTeX engine`() {
        latexEngines().forEach { engine ->
            val fixture = fixture()
            fixture.fileSystem.files["/tex/example.cls"] =
                "\\ProvidesClass{example}[2024-01-02 v1.2 A test class]\n"

            val result =
                fixture.backend.execute(
                    InspectionSession(
                        target = TeXTarget.LaTeX(engine),
                    ),
                    Query.ComponentMetadata("example", ComponentKind.CLASS),
                )

            val metadata = assertIs<QueryResult.ComponentMetadata>(result, engine.name)
            assertEquals("1.2", metadata.version, engine.name)
            assertEquals("2024-01-02", metadata.date, engine.name)
            assertEquals("A test class", metadata.description, engine.name)
            assertEquals("/tex/example.cls", metadata.file?.path, engine.name)
            assertFalse(metadata.hasFailure, engine.name)
        }
    }

    private fun latexEngines(): List<TeXEngine> = TeXEngine.entries.filter { engine -> engine != TeXEngine.LUAMETATEX }

    private fun targets(): List<TeXTarget> =
        latexEngines().flatMap { engine ->
            listOf(
                TeXTarget.Plain(engine),
                TeXTarget.LaTeX(engine),
            )
        } + TeXTarget.Context()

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

    private data class Fixture(
        val backend: TeXEngineBackend,
        val runner: FakeEngineRunner,
        val fileSystem: FakeEngineFileSystem,
    )

    private companion object {
        const val ENVIRONMENT_DEFINITIONS =
            "\\def\\quote{begin}\n\\def\\endquote{end}\n"
        const val PGF_DEFINITIONS =
            "\\expandafter\\def\\csname pgfk@/cartouche/key/.@cmd\\endcsname{body}\n" +
                "\\expandafter\\def\\csname pgfk@/exact/key\\endcsname{body}\n"
        const val PLAIN_DEFINITIONS =
            "\\newcommand{\\visible}{one}\n" +
                "\\newcommand{\\@internal}{two}\n"
        const val CLASS_DEFINITIONS = PLAIN_DEFINITIONS
        const val PACKAGE_DEFINITIONS =
            "\\newcommand{\\packageVisible}{three}\n" +
                "\\newcommand{\\packageInternal}{four}\n"
        val plainMeanings =
            mapOf(
                "visible" to "macro:->one",
                "@internal" to "macro:->two",
            )
        val latexMeanings =
            plainMeanings +
                mapOf(
                    "packageVisible" to "macro:->three",
                    "packageInternal" to "macro:->four",
                )
    }
}
