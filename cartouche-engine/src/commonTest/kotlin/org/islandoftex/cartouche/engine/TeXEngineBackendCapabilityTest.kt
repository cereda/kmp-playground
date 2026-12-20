// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine

import org.islandoftex.cartouche.ComponentKind
import org.islandoftex.cartouche.ControlSequence
import org.islandoftex.cartouche.DefinitionCatalogDetail
import org.islandoftex.cartouche.DefinitionCatalogScope
import org.islandoftex.cartouche.DefinitionVisibility
import org.islandoftex.cartouche.DocumentClass
import org.islandoftex.cartouche.FactResult
import org.islandoftex.cartouche.InputDependency
import org.islandoftex.cartouche.InspectionContext
import org.islandoftex.cartouche.InspectionFailureKind
import org.islandoftex.cartouche.InspectionSession
import org.islandoftex.cartouche.PGFKeyMode
import org.islandoftex.cartouche.PackageDependency
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.QueryResult
import org.islandoftex.cartouche.TeXDependency
import org.islandoftex.cartouche.TeXTarget
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class TeXEngineBackendCapabilityTest {
    @Test
    fun `plain environment endpoints resolve origin and source facts`() {
        val fixture = fixture()
        fixture.fileSystem.files["/tex/plain.tex"] =
            "\\def\\quote{begin}\n\\def\\endquote{end}\n"

        val result =
            fixture.backend.execute(
                session(TeXTarget.Plain()),
                Query.EnvironmentEndpoints("quote"),
            )

        val endpoints = assertIs<QueryResult.EnvironmentEndpoints>(result)
        assertEquals("quote", endpoints.begin.controlSequence.name)
        assertEquals("endquote", endpoints.end.controlSequence.name)
        listOf(endpoints.begin, endpoints.end).forEach { endpoint ->
            assertIs<FactResult.Success<String>>(endpoint.meaning)
            val origin = assertIs<FactResult.Success<org.islandoftex.cartouche.DefinitionOrigin>>(endpoint.origin)
            assertEquals("/tex/plain.tex", origin.value.path)
            val source = assertIs<FactResult.Success<org.islandoftex.cartouche.SourceExcerpt>>(endpoint.source)
            assertEquals("/tex/plain.tex", source.value.location?.file)
            assertFalse(endpoint.hasFailure)
        }
        assertFalse(endpoints.hasFailure)
    }

    @Test
    fun `ConTeXt environment endpoints use start and stop commands`() {
        val fixture = fixture()
        fixture.runner.meaningText = "macro:->itemize"
        fixture.runner.kpsePaths["t-cartoucheendpoints.mkxl"] =
            "/tex/t-cartoucheendpoints.mkxl"
        fixture.fileSystem.files["/tex/t-cartoucheendpoints.mkxl"] =
            "\\def\\startitemize{begin}\n\\def\\stopitemize{end}\n"

        val result =
            fixture.backend.execute(
                session(
                    TeXTarget.Context(),
                    dependencies =
                        listOf(
                            org.islandoftex.cartouche.ModuleDependency("cartoucheendpoints"),
                        ),
                ),
                Query.EnvironmentEndpoints("itemize"),
            )

        val endpoints = assertIs<QueryResult.EnvironmentEndpoints>(result)
        assertEquals("startitemize", endpoints.begin.controlSequence.name)
        assertEquals("stopitemize", endpoints.end.controlSequence.name)
        listOf(endpoints.begin, endpoints.end).forEach { endpoint ->
            assertIs<FactResult.Success<String>>(endpoint.meaning)
            val origin =
                assertIs<FactResult.Success<org.islandoftex.cartouche.DefinitionOrigin>>(
                    endpoint.origin,
                )
            assertEquals("/tex/t-cartoucheendpoints.mkxl", origin.value.path)
            assertIs<FactResult.Success<org.islandoftex.cartouche.SourceExcerpt>>(endpoint.source)
        }
        assertEquals(6, fixture.runner.documents.size)
        fixture.runner.documents.forEach { document ->
            assertContains(document, "\\starttext")
            assertContains(document, "\\stoptext")
            assertFalse(document.contains("\\begin{document}"))
        }
    }

    @Test
    fun `ConTeXt session catalogs include dynamically loaded source files`() {
        val fixture = fixture()
        fixture.runner.kpsePaths["dynamic.tex"] = "/tex/dynamic.tex"
        fixture.fileSystem.files["/tex/dynamic.tex"] =
            "\\def\\contextdynamiccatalog{dynamic-body}\n"
        fixture.runner.openedSourceFiles = listOf("dynamic.tex")
        fixture.runner.catalogMeanings =
            mapOf("contextdynamiccatalog" to "macro:->dynamic-body")

        val result =
            fixture.backend.execute(
                session(TeXTarget.Context()),
                Query.DefinitionCatalog(
                    scope = DefinitionCatalogScope.SESSION,
                    detail = DefinitionCatalogDetail.FULL,
                ),
            )

        val catalog = assertIs<QueryResult.DefinitionCatalog>(result, result.toString())
        val file = catalog.files.single { entry -> entry.origin.path == "/tex/dynamic.tex" }
        val definition =
            file.definitions.single { entry ->
                entry.controlSequence.name == "contextdynamiccatalog"
            }
        assertEquals("\\def\\contextdynamiccatalog{dynamic-body}", definition.source?.text)
    }

    @Test
    fun `common and exact PGF modes select their documented handlers`() {
        val fixture = fixture()
        fixture.fileSystem.files["/tex/pgfkeys.sty"] =
            "\\expandafter\\def\\csname pgfk@/cartouche/key/.@cmd\\endcsname{body}\n" +
            "\\expandafter\\def\\csname pgfk@/exact/key\\endcsname{body}\n"
        fixture.runner.recorderInputs = listOf("/tex/pgfkeys.sty")

        val common =
            assertIs<QueryResult.PGFKey>(
                fixture.backend.execute(
                    session(TeXTarget.LaTeX()),
                    Query.PGFKey("/cartouche/key", PGFKeyMode.COMMON),
                ),
            )
        val exact =
            assertIs<QueryResult.PGFKey>(
                fixture.backend.execute(
                    session(TeXTarget.LaTeX()),
                    Query.PGFKey("/exact/key", PGFKeyMode.EXACT),
                ),
            )

        assertEquals("pgfk@/cartouche/key/.@cmd", common.handler.name)
        assertEquals("pgfk@/exact/key", exact.handler.name)
        assertIs<FactResult.Success<String>>(common.meaning)
        assertIs<FactResult.Success<org.islandoftex.cartouche.DefinitionOrigin>>(common.origin)
        assertIs<FactResult.Success<org.islandoftex.cartouche.SourceExcerpt>>(common.source)
    }

    @Test
    fun `key machinery for PGF is loaded before a before-class probe`() {
        val fixture = fixture()
        val session =
            session(
                target = TeXTarget.LaTeX(),
                contexts = listOf(InspectionContext.BeforeClass),
            )

        fixture.backend.execute(session, Query.PGFKey("/cartouche/key"))

        val document = fixture.runner.documents.first()
        assertContains(document, "\\RequirePackage{pgfkeys}")
        assertFalse(document.contains("\\RequirePackage{pgf}"))
        assertFalse(document.contains("\\usepackage{pgfkeys}"))
        assertTrue(
            document.indexOf("\\RequirePackage{pgfkeys}") <
                document.indexOf("MEANING-BEGIN@@"),
        )
        assertTrue(
            document.indexOf("\\RequirePackage{pgfkeys}") <
                document.indexOf("\\documentclass"),
        )
    }

    @Test
    fun `an explicit PGF key package retains its options and caller order`() {
        val fixture = fixture()
        val session =
            session(
                target = TeXTarget.LaTeX(),
                dependencies =
                    listOf(
                        PackageDependency("first"),
                        PackageDependency("pgfkeys", "option"),
                        PackageDependency("last"),
                    ),
            )

        fixture.backend.execute(session, Query.PGFKey("/cartouche/key"))

        val document = fixture.runner.documents.first()
        assertContains(document, "\\usepackage[option]{pgfkeys}")
        assertFalse(document.contains("\\RequirePackage{pgfkeys}"))
        assertFalse(document.contains("\\usepackage{pgfkeys}"))
        assertTrue(document.indexOf("\\usepackage{first}") < document.indexOf("\\usepackage[option]{pgfkeys}"))
        assertTrue(document.indexOf("\\usepackage[option]{pgfkeys}") < document.indexOf("\\usepackage{last}"))
    }

    @Test
    fun `an explicit PGF package remains an ordinary caller dependency`() {
        val fixture = fixture()
        val session =
            session(
                target = TeXTarget.LaTeX(),
                dependencies = listOf(PackageDependency("pgf", "arrows")),
            )

        fixture.backend.execute(session, Query.PGFKey("/cartouche/key"))

        val document = fixture.runner.documents.first()
        assertContains(document, "\\usepackage[arrows]{pgf}")
        assertContains(document, "\\RequirePackage{pgfkeys}")
        assertFalse(document.contains("\\RequirePackage[arrows]{pgf}"))
    }

    @Test
    fun `missing PGF key machinery is a missing asset`() {
        val fixture = fixture()
        fixture.runner.kpsePaths.remove("pgfkeys.sty")

        val result =
            fixture.backend.execute(
                session(TeXTarget.LaTeX()),
                Query.PGFKey("/cartouche/key"),
            )

        val pgfKey = assertIs<QueryResult.PGFKey>(result)
        val failure = assertIs<FactResult.Failure>(pgfKey.meaning)
        assertEquals(InspectionFailureKind.MISSING_ASSET, failure.diagnostic.kind)
        assertContains(failure.diagnostic.message, "pgfkeys.sty")
        assertTrue(pgfKey.hasFailure)
    }

    @Test
    fun `definition catalog axes and filters are independent`() {
        val fixture = fixture()
        fixture.fileSystem.files["/tex/article.cls"] =
            "\\newcommand{\\alpha}{one}\n" +
            "\\newcommand{\\@internal}{two}\n" +
            "\\def\\beta{three}\n"
        fixture.fileSystem.files["/tex/amsmath.sty"] =
            "\\newcommand{\\gamma}{four}\n"
        fixture.runner.catalogMeanings =
            mapOf(
                "@internal" to "macro:->two",
                "gamma" to "macro:->four",
            )

        val result =
            fixture.backend.execute(
                session(
                    target = TeXTarget.LaTeX(),
                    dependencies = listOf(PackageDependency("amsmath")),
                ),
                Query.DefinitionCatalog(
                    scope = DefinitionCatalogScope.SELECTED_COMPONENTS,
                    visibility = DefinitionVisibility.COMPLETE,
                    detail = DefinitionCatalogDetail.MEANINGS,
                    ignoredCommands = setOf(ControlSequence("alpha")),
                    ignoredPatterns = listOf("^beta$"),
                ),
            )

        val catalog = assertIs<QueryResult.DefinitionCatalog>(result)
        val entries = catalog.files.flatMap { file -> file.definitions }
        assertEquals(setOf("@internal", "gamma"), entries.map { entry -> entry.controlSequence.name }.toSet())
        assertEquals("macro:->four", entries.single { it.controlSequence.name == "gamma" }.meaning)
        assertTrue(entries.all { entry -> entry.source == null })
    }

    @Test
    fun `user-level catalog excludes internal names and names detail omits meanings`() {
        val fixture = fixture()
        fixture.fileSystem.files["/tex/article.cls"] =
            "\\newcommand{\\visible}{one}\n" +
            "\\newcommand{\\@internal}{two}\n"

        val result =
            fixture.backend.execute(
                session(TeXTarget.LaTeX()),
                Query.DefinitionCatalog(
                    visibility = DefinitionVisibility.USER_LEVEL,
                    detail = DefinitionCatalogDetail.NAMES,
                ),
            )

        val catalog = assertIs<QueryResult.DefinitionCatalog>(result)
        val entries = catalog.files.flatMap { file -> file.definitions }
        assertEquals(listOf("visible"), entries.map { entry -> entry.controlSequence.name })
        assertEquals(null, entries.single().meaning)
    }

    @Test
    fun `full definition catalog includes recovered source excerpts`() {
        val fixture = fixture()
        fixture.fileSystem.files["/tex/article.cls"] =
            "\\newcommand{\\visible}{one}\n"
        fixture.runner.catalogMeanings = mapOf("visible" to "macro:->one")

        val result =
            fixture.backend.execute(
                session(TeXTarget.LaTeX()),
                Query.DefinitionCatalog(detail = DefinitionCatalogDetail.FULL),
            )

        val catalog = assertIs<QueryResult.DefinitionCatalog>(result)
        val entry =
            catalog.files
                .single()
                .definitions
                .single()
        val source = assertNotNull(entry.source)
        assertContains(source.text, "\\newcommand{\\visible}")
        assertEquals("/tex/article.cls", assertNotNull(source.location).file)
    }

    @Test
    fun `a session catalog includes selected components and caller context without protocol helpers`() {
        val fixture = fixture()
        fixture.fileSystem.files["/tex/article.cls"] = "\\newcommand{\\classDefinition}{one}\n"
        fixture.fileSystem.files["/tex/amsmath.sty"] = "\\newcommand{\\packageDefinition}{two}\n"
        fixture.runner.recorderInputs =
            listOf(
                "/tex/article.cls",
                "/tex/amsmath.sty",
            )

        val result =
            fixture.backend.execute(
                session(
                    target = TeXTarget.LaTeX(),
                    dependencies = listOf(PackageDependency("amsmath")),
                    contexts =
                        listOf(
                            InspectionContext.OtherCode("\\newcommand{\\contextDefinition}{three}"),
                        ),
                ),
                Query.DefinitionCatalog(
                    scope = DefinitionCatalogScope.SESSION,
                    detail = DefinitionCatalogDetail.NAMES,
                ),
            )

        val catalog = assertIs<QueryResult.DefinitionCatalog>(result)
        val names = catalog.files.flatMap { file -> file.definitions }.map { entry -> entry.controlSequence.name }
        assertTrue("classDefinition" in names)
        assertTrue("packageDefinition" in names)
        assertTrue("contextDefinition" in names)
        assertTrue(names.none { name -> name.startsWith("cartouche") })
    }

    @Test
    fun `a plain session catalog includes resolved inputs and caller context`() {
        val fixture = fixture()
        fixture.fileSystem.files["/tex/input.tex"] = "\\newcommand{\\inputDefinition}{one}\n"
        fixture.runner.recorderInputs = listOf("/tex/input.tex")

        val result =
            fixture.backend.execute(
                session(
                    target = TeXTarget.Plain(),
                    dependencies = listOf(InputDependency("input")),
                    contexts =
                        listOf(
                            InspectionContext.OtherCode("\\newcommand{\\contextDefinition}{two}"),
                        ),
                ),
                Query.DefinitionCatalog(
                    scope = DefinitionCatalogScope.SESSION,
                    detail = DefinitionCatalogDetail.NAMES,
                ),
            )

        val catalog = assertIs<QueryResult.DefinitionCatalog>(result)
        val names = catalog.files.flatMap { file -> file.definitions }.map { entry -> entry.controlSequence.name }
        assertTrue("inputDefinition" in names)
        assertTrue("contextDefinition" in names)
        assertTrue(names.none { name -> name.startsWith("cartouche") })
    }

    @Test
    fun `catalog files and definitions have deterministic path and name order`() {
        val fixture = fixture()
        fixture.fileSystem.files["/tex/zzz.cls"] =
            "\\def\\zulu{one}\n" +
            "\\def\\alpha{two}\n"
        fixture.fileSystem.files["/tex/aaa.sty"] =
            "\\def\\omega{three}\n" +
            "\\def\\beta{four}\n"
        fixture.runner.kpsePaths["zzz.cls"] = "/tex/zzz.cls"
        fixture.runner.kpsePaths["aaa.sty"] = "/tex/aaa.sty"

        val result =
            fixture.backend.execute(
                session(
                    target = TeXTarget.LaTeX(),
                    dependencies = listOf(PackageDependency("aaa")),
                ).copy(documentClass = DocumentClass("zzz")),
                Query.DefinitionCatalog(detail = DefinitionCatalogDetail.NAMES),
            )

        val catalog = assertIs<QueryResult.DefinitionCatalog>(result)
        assertEquals(
            listOf("/tex/aaa.sty", "/tex/zzz.cls"),
            catalog.files.map { file -> file.origin.path },
        )
        assertEquals(
            listOf("beta", "omega"),
            catalog.files
                .first()
                .definitions
                .map { definition -> definition.controlSequence.name },
        )
        assertEquals(
            listOf("alpha", "zulu"),
            catalog.files
                .last()
                .definitions
                .map { definition -> definition.controlSequence.name },
        )
    }

    @Test
    fun `component metadata reports version date description and file`() {
        val fixture = fixture()
        fixture.fileSystem.files["/tex/example.sty"] =
            "\\ProvidesPackage{example}[2024/01/02 v1.2 A test package]\n"

        val result =
            fixture.backend.execute(
                session(TeXTarget.LaTeX()),
                Query.ComponentMetadata("example", ComponentKind.PACKAGE),
            )

        val metadata = assertIs<QueryResult.ComponentMetadata>(result)
        assertEquals("1.2", metadata.version)
        assertEquals("2024/01/02", metadata.date)
        assertEquals("A test package", metadata.description)
        assertEquals("/tex/example.sty", metadata.file?.path)
    }

    @Test
    fun `component metadata distinguishes not found and malformed declarations`() {
        val fixture = fixture()
        fixture.fileSystem.files["/tex/broken.sty"] =
            "\\ProvidesPackage{broken}[2024/01/02 v1\n"

        val missing =
            assertIs<QueryResult.Failure>(
                fixture.backend.execute(
                    session(TeXTarget.LaTeX()),
                    Query.ComponentMetadata("missing", ComponentKind.PACKAGE),
                ),
            )
        val malformed =
            assertIs<QueryResult.Failure>(
                fixture.backend.execute(
                    session(TeXTarget.LaTeX()),
                    Query.ComponentMetadata("broken", ComponentKind.PACKAGE),
                ),
            )

        assertEquals(InspectionFailureKind.NOT_FOUND, missing.diagnostic.kind)
        assertEquals(InspectionFailureKind.MALFORMED_OUTPUT, malformed.diagnostic.kind)
    }

    @Test
    fun `component metadata permits a declaration without optional information`() {
        val fixture = fixture()
        fixture.fileSystem.files["/tex/example.sty"] = "\\ProvidesPackage{example}\n"

        val result =
            fixture.backend.execute(
                session(TeXTarget.LaTeX()),
                Query.ComponentMetadata("example", ComponentKind.PACKAGE),
            )

        val metadata = assertIs<QueryResult.ComponentMetadata>(result)
        assertEquals(null, metadata.version)
        assertEquals(null, metadata.date)
        assertEquals(null, metadata.description)
        assertEquals("/tex/example.sty", metadata.file?.path)
        assertFalse(metadata.hasFailure)
    }

    @Test
    fun `component metadata does not require the inspection directory`() {
        val fixture = fixture()
        fixture.fileSystem.files["/tex/example.sty"] = "\\ProvidesPackage{example}[v1.0]\n"
        val session =
            InspectionSession(
                target = TeXTarget.LaTeX(),
                temporaryDirectory = "/unavailable",
            )

        val result =
            fixture.backend.execute(
                session,
                Query.ComponentMetadata("example", ComponentKind.PACKAGE),
            )

        val metadata = assertIs<QueryResult.ComponentMetadata>(result)
        assertEquals("1.0", metadata.version)
    }

    @Test
    fun `component metadata requires the inventory tool`() {
        val fixture = fixture()
        fixture.fileSystem.executables.remove("kpsewhich")

        val result =
            fixture.backend.execute(
                session(TeXTarget.LaTeX()),
                Query.ComponentMetadata("example", ComponentKind.PACKAGE),
            )

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.MISSING_ASSET, failure.diagnostic.kind)
    }

    @Test
    fun `ConTeXt product metadata reports its declaration and file`() {
        val fixture = fixture()
        fixture.runner.kpsePaths["example.tex"] = "/tex/example.tex"
        fixture.fileSystem.files["/tex/example.tex"] =
            "\\startproduct [example]\n\\stopproduct\n"

        val result =
            fixture.backend.execute(
                session(TeXTarget.Context()),
                Query.ComponentMetadata("example", ComponentKind.PRODUCT),
            )

        val metadata = assertIs<QueryResult.ComponentMetadata>(result)
        assertEquals(null, metadata.version)
        assertEquals(null, metadata.date)
        assertEquals(null, metadata.description)
        assertEquals("/tex/example.tex", metadata.file?.path)
        assertFalse(metadata.hasFailure)
    }

    @Test
    fun `ConTeXt component metadata reports its declaration and file`() {
        val fixture = fixture()
        fixture.runner.kpsePaths["example.tex"] = "/tex/example.tex"
        fixture.fileSystem.files["/tex/example.tex"] =
            "\\startcomponent example\n\\stopcomponent\n"

        val result =
            fixture.backend.execute(
                session(TeXTarget.Context()),
                Query.ComponentMetadata("example", ComponentKind.COMPONENT),
            )

        val metadata = assertIs<QueryResult.ComponentMetadata>(result)
        assertEquals("/tex/example.tex", metadata.file?.path)
        assertEquals(null, metadata.version)
        assertFalse(metadata.hasFailure)
    }

    @Test
    fun `ConTeXt metadata distinguishes not found and malformed declarations`() {
        val fixture = fixture()
        fixture.runner.kpsePaths["broken.tex"] = "/tex/broken.tex"
        fixture.fileSystem.files["/tex/broken.tex"] =
            "\\startproduct [other]\n\\stopproduct\n"

        val missing =
            assertIs<QueryResult.Failure>(
                fixture.backend.execute(
                    session(TeXTarget.Context()),
                    Query.ComponentMetadata("missing", ComponentKind.PRODUCT),
                ),
            )
        val malformed =
            assertIs<QueryResult.Failure>(
                fixture.backend.execute(
                    session(TeXTarget.Context()),
                    Query.ComponentMetadata("broken", ComponentKind.COMPONENT),
                ),
            )

        assertEquals(InspectionFailureKind.NOT_FOUND, missing.diagnostic.kind)
        assertTrue(missing.diagnostic.message.contains("ConTeXt"))
        assertEquals(InspectionFailureKind.MALFORMED_OUTPUT, malformed.diagnostic.kind)
        assertTrue(malformed.diagnostic.message.contains("ConTeXt"))
    }

    @Test
    fun `ConTeXt metadata does not require the engine or inspection directory`() {
        val fixture = fixture()
        fixture.runner.kpsePaths["example.tex"] = "/tex/example.tex"
        fixture.fileSystem.files["/tex/example.tex"] = "\\startproduct example\n"
        fixture.fileSystem.executables.remove("context")

        val result =
            fixture.backend.execute(
                InspectionSession(
                    target = TeXTarget.Context(),
                    temporaryDirectory = "/unavailable",
                ),
                Query.ComponentMetadata("example", ComponentKind.PRODUCT),
            )

        val metadata = assertIs<QueryResult.ComponentMetadata>(result)
        assertEquals("/tex/example.tex", metadata.file?.path)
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
        dependencies: List<TeXDependency<*>> = emptyList(),
        contexts: List<InspectionContext<*>> = emptyList(),
    ): InspectionSession =
        InspectionSession(
            target = target,
            dependencies = dependencies,
            contexts = contexts,
        )

    private data class Fixture(
        val backend: TeXEngineBackend,
        val runner: FakeEngineRunner,
        val fileSystem: FakeEngineFileSystem,
    )
}
