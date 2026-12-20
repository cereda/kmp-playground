// SPDX-License-Identifier: BSD-3-Clause
@file:Suppress("LargeClass", "TooManyFunctions")

package org.islandoftex.cartouche.engine

import org.islandoftex.cartouche.ControlSequence
import org.islandoftex.cartouche.DefinitionCatalogDetail
import org.islandoftex.cartouche.DefinitionCatalogScope
import org.islandoftex.cartouche.DefinitionOrigin
import org.islandoftex.cartouche.EnvironmentFileDependency
import org.islandoftex.cartouche.FactResult
import org.islandoftex.cartouche.InspectionContext
import org.islandoftex.cartouche.InspectionFailureKind
import org.islandoftex.cartouche.InspectionSession
import org.islandoftex.cartouche.ModuleDependency
import org.islandoftex.cartouche.ProcessCommand
import org.islandoftex.cartouche.ProcessException
import org.islandoftex.cartouche.ProcessResult
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.QueryResult
import org.islandoftex.cartouche.SourceExcerpt
import org.islandoftex.cartouche.TeXEngine
import org.islandoftex.cartouche.TeXTarget
import org.islandoftex.cartouche.engine.jvm.JvmProcessRunner
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Timeout
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** Checks the engine backend against an installed ConTeXt LMTX distribution. */
@Timeout(value = 10, unit = TimeUnit.MINUTES)
class TeXEngineContextContractTest {
    /** Checks basic meanings, values, and unsupported facts against real ConTeXt. */
    @Test
    fun `live ConTeXt answers core control-sequence queries`() {
        requireLiveContext()
        withWorkingDirectory { directory ->
            val backend = backend(directory.toString())
            val meaningSession =
                contextSession(
                    contexts =
                        listOf(
                            InspectionContext.OtherCode(
                                "\\def\\cartouchecontextmeaning{context-body}",
                            ),
                        ),
                )

            val meaning =
                execute(
                    backend,
                    meaningSession,
                    Query.Meaning(ControlSequence("cartouchecontextmeaning")),
                )
            assertContains(assertIs<QueryResult.Meaning>(meaning, meaning.toString()).text, "context-body")

            val undefined =
                execute(
                    backend,
                    contextSession(),
                    Query.Meaning(ControlSequence("cartoucheundefinedcommand")),
                )
            assertEquals("undefined", assertIs<QueryResult.Meaning>(undefined).text)

            val value = execute(backend, contextSession(), Query.Value(ControlSequence("textwidth")))
            assertContains(assertIs<QueryResult.Value>(value, value.toString()).text, "pt")

            val nonValue = execute(backend, contextSession(), Query.Value(ControlSequence("section")))
            assertEquals(
                InspectionFailureKind.NOT_FOUND,
                assertIs<QueryResult.Failure>(nonValue).diagnostic.kind,
            )

            assertTextwidthPreloadedProvenance(backend)
        }
    }

    private fun assertTextwidthPreloadedProvenance(backend: TeXEngineBackend) {
        val inspect = execute(backend, contextSession(), Query.Inspect(ControlSequence("textwidth")))
        val inspection = assertIs<QueryResult.Inspect>(inspect)
        assertIs<FactResult.Success<String>>(inspection.meaning)
        assertIs<FactResult.Success<String>>(inspection.value)
        val origin = assertIs<FactResult.Success<DefinitionOrigin>>(inspection.origin)
        assertTrue(origin.value.path.endsWith("page-lay.mkxl"), origin.value.path)
        val source = assertIs<FactResult.Success<SourceExcerpt>>(inspection.source)
        assertContains(source.value.text, "\\newdimension\\textwidth")
        assertFalse(inspection.hasFailure)
        val preloadedSource =
            assertIs<QueryResult.Source>(
                execute(
                    backend,
                    contextSession(),
                    Query.Source(ControlSequence("textwidth")),
                ),
            )
        assertTrue(
            requireNotNull(preloadedSource.excerpt.location?.file)
                .endsWith("page-lay.mkxl"),
        )
        assertContains(preloadedSource.excerpt.text, "\\newdimension\\textwidth")
        val primitiveSource =
            execute(
                backend,
                contextSession(),
                Query.Source(ControlSequence("noindent")),
            )
        assertEquals(
            InspectionFailureKind.NOT_FOUND,
            assertIs<QueryResult.Failure>(primitiveSource).diagnostic.kind,
        )
    }

    /** Checks preloaded base-format source provenance against real ConTeXt. */
    @Test
    fun `live ConTeXt locates preloaded base-format definitions`() {
        requireLiveContext()
        withWorkingDirectory { directory ->
            val backend = backend(directory.toString())
            val session = contextSession()

            assertPreloadedSource(
                backend = backend,
                session = session,
                name = "textwidth",
                expectedSuffix = "page-lay.mkxl",
                expectedDefinition = "\\newdimension\\textwidth",
            )
            assertPreloadedSource(
                backend = backend,
                session = session,
                name = "section",
                expectedSuffix = "strc-def.mkxl",
                expectedDefinition = "\\definehead",
            )
            assertPreloadedSource(
                backend = backend,
                session = session,
                name = "framed",
                expectedSuffix = "pack-rul.mkxl",
                expectedDefinition = "\\def\\framed",
            )
            assertPreloadedSource(
                backend = backend,
                session = session,
                name = "bold",
                expectedSuffix = "font-pre.mkxl",
                expectedDefinition = "\\definealternativestyle",
            )
            assertPreloadedSource(
                backend = backend,
                session = session,
                name = "startitemize",
                expectedSuffix = "strc-itm.mklx",
                expectedDefinition = "\\def\\startitemize",
            )
            assertPreloadedSource(
                backend = backend,
                session = session,
                name = "stopitemize",
                expectedSuffix = "strc-itm.mklx",
                expectedDefinition = "\\def\\stopitemize",
            )
        }
    }

    /** Checks environment endpoints and context composition against real ConTeXt. */
    @Test
    fun `live ConTeXt answers environment endpoints and resolves contexts`() {
        requireLiveContext()
        withWorkingDirectory { directory ->
            val backend = backend(directory.toString())

            val endpoints =
                execute(
                    backend,
                    contextSession(),
                    Query.EnvironmentEndpoints("itemize"),
                )
            val result = assertIs<QueryResult.EnvironmentEndpoints>(endpoints)
            assertEquals("startitemize", result.begin.controlSequence.name)
            assertEquals("stopitemize", result.end.controlSequence.name)
            listOf(result.begin, result.end).forEach { endpoint ->
                assertIs<FactResult.Success<String>>(endpoint.meaning)
                val origin = assertIs<FactResult.Success<DefinitionOrigin>>(endpoint.origin)
                assertTrue(origin.value.path.endsWith("strc-itm.mklx"), origin.value.path)
                val source = assertIs<FactResult.Success<SourceExcerpt>>(endpoint.source)
                assertTrue(
                    requireNotNull(source.value.location?.file).endsWith("strc-itm.mklx"),
                )
            }
            assertFalse(result.hasFailure)

            val session =
                contextSession(
                    contexts =
                        listOf(
                            InspectionContext.OtherCode(LIVE_ENVIRONMENT_DEFINITIONS),
                            InspectionContext.Environment("cartouchelivecontext"),
                            InspectionContext.Before("\\def\\cartouchecontextbefore{before-body}"),
                            InspectionContext.After("\\def\\cartouchecontextafter{after-body}"),
                        ),
                )
            val environmentValue =
                execute(
                    backend,
                    session,
                    Query.Meaning(ControlSequence("cartoucheliveflag")),
                )
            assertContains(assertIs<QueryResult.Meaning>(environmentValue).text, "inside")

            val beforeValue =
                execute(
                    backend,
                    session,
                    Query.Meaning(ControlSequence("cartouchecontextbefore")),
                )
            assertContains(assertIs<QueryResult.Meaning>(beforeValue).text, "before-body")
        }
    }

    /** Checks environment and post-probe context ordering against real ConTeXt. */
    @Test
    fun `live ConTeXt composes environment and post-probe contexts in order`() {
        requireLiveContext()
        withWorkingDirectory { directory ->
            val backend = backend(directory.toString())
            val session =
                contextSession(
                    contexts =
                        listOf(
                            InspectionContext.OtherCode(LIVE_ORDER_DEFINITIONS),
                            InspectionContext.Environment("cartoucheordered"),
                            InspectionContext.After("\\def\\cartoucheorderstate{first}"),
                            InspectionContext.After("\\def\\cartoucheorderstate{second}"),
                        ),
                )

            val result =
                execute(
                    backend,
                    session,
                    Query.Meaning(ControlSequence("cartoucheorderstate")),
                )

            assertContains(
                assertIs<QueryResult.Meaning>(result, result.toString()).text,
                "open",
            )
        }
    }

    /** Checks module and environment-file dependencies against real ConTeXt. */
    @Test
    fun `live ConTeXt loads local modules and environment files`() {
        requireLiveContext()
        withWorkingDirectory { directory ->
            val fixture = writeContextFixture(directory)
            val backend = backend(directory.toString())
            val session =
                contextSession(
                    dependencies =
                        listOf(
                            ModuleDependency(fixture.moduleName),
                            EnvironmentFileDependency(fixture.environmentName),
                        ),
                )

            val moduleValue =
                execute(
                    backend,
                    session,
                    Query.Meaning(ControlSequence("cartouchecontextmodulevalue")),
                )
            assertContains(assertIs<QueryResult.Meaning>(moduleValue).text, "module-body")

            val environmentValue =
                execute(
                    backend,
                    session,
                    Query.Meaning(ControlSequence("cartouchecontextenvironmentvalue")),
                )
            assertContains(assertIs<QueryResult.Meaning>(environmentValue).text, "environment-body")

            assertContextSource(
                backend = backend,
                session = session,
                name = "cartouchecontextmodulevalue",
                expectedSuffix = "t-${fixture.moduleName}.mkxl",
                expectedDefinition = "\\def\\cartouchecontextmodulevalue",
            )
            assertContextSource(
                backend = backend,
                session = session,
                name = "cartouchecontextenvironmentvalue",
                expectedSuffix = "${fixture.environmentName}.tex",
                expectedDefinition = "\\def\\cartouchecontextenvironmentvalue",
            )

            val endpoints =
                assertIs<QueryResult.EnvironmentEndpoints>(
                    execute(
                        backend,
                        session,
                        Query.EnvironmentEndpoints("cartouchecontextmodule"),
                    ),
                )
            val endpointOrigin =
                assertIs<FactResult.Success<org.islandoftex.cartouche.DefinitionOrigin>>(
                    endpoints.begin.origin,
                )
            assertTrue(endpointOrigin.value.path.endsWith("t-${fixture.moduleName}.mkxl"))
            assertIs<FactResult.Success<org.islandoftex.cartouche.SourceExcerpt>>(
                endpoints.end.source,
            )
        }
    }

    /** Checks caller context, dynamic loads, and session catalogs against real ConTeXt. */
    @Test
    fun `live ConTeXt locates caller context and dynamically loaded source files`() {
        requireLiveContext()
        withWorkingDirectory { directory ->
            val fixture = writeContextFixture(directory)
            val backend = backend(directory.toString())
            val session =
                contextSession(
                    dependencies = listOf(ModuleDependency(fixture.moduleName)),
                    contexts =
                        listOf(
                            InspectionContext.OtherCode(
                                "\\def\\cartouchecontextcallervalue{caller-body}",
                            ),
                        ),
                )

            assertContextSource(
                backend = backend,
                session = session,
                name = "cartouchecontextcallervalue",
                expectedSuffix = ".tex",
                expectedDefinition = "\\def\\cartouchecontextcallervalue",
                samePath = false,
            )
            assertContextSource(
                backend = backend,
                session = session,
                name = "cartouchecontextinnervalue",
                expectedSuffix = "t-${fixture.innerModuleName}.mkxl",
                expectedDefinition = "\\def\\cartouchecontextinnervalue",
            )

            val catalog =
                assertIs<QueryResult.DefinitionCatalog>(
                    execute(
                        backend,
                        session,
                        Query.DefinitionCatalog(
                            scope = DefinitionCatalogScope.SESSION,
                            detail = DefinitionCatalogDetail.NAMES,
                        ),
                    ),
                )
            val entries = catalog.files.flatMap { file -> file.definitions }
            assertTrue(entries.any { entry -> entry.controlSequence.name == "cartouchecontextinnervalue" })
            assertTrue(entries.any { entry -> entry.controlSequence.name == "cartouchecontextcallervalue" })
        }
    }

    /** Checks system TEXMF dynamic source resolution against real ConTeXt. */
    @Test
    fun `live ConTeXt resolves system TEXMF dynamically loaded source files`() {
        requireLiveContext()
        withWorkingDirectory { directory ->
            val suffix = System.nanoTime().toString(HEX_RADIX)
            val moduleName = "cartouchecontextsystem$suffix"
            Files.writeString(
                directory.resolve("t-$moduleName.mkxl"),
                "\\startmodule[$moduleName]\n" +
                    "\\input miniltx.tex\n" +
                    "\\stopmodule\n",
                StandardCharsets.UTF_8,
            )
            val backend = backend(directory.toString())
            val session =
                contextSession(
                    dependencies = listOf(ModuleDependency(moduleName)),
                )

            assertContextSource(
                backend = backend,
                session = session,
                name = "miniltx",
                expectedSuffix = "miniltx.tex",
                expectedDefinition = "\\let\\miniltx",
            )
        }
    }

    /** Checks full selected-component catalogs against real ConTeXt. */
    @Test
    fun `live ConTeXt catalogs full selected component definitions`() {
        requireLiveContext()
        withWorkingDirectory { directory ->
            val fixture = writeContextFixture(directory)
            val backend = backend(directory.toString())
            val session =
                contextSession(
                    dependencies =
                        listOf(
                            ModuleDependency(fixture.moduleName),
                            EnvironmentFileDependency(fixture.environmentName),
                        ),
                )

            val selected =
                execute(
                    backend,
                    session,
                    Query.DefinitionCatalog(
                        scope = DefinitionCatalogScope.SELECTED_COMPONENTS,
                        detail = DefinitionCatalogDetail.FULL,
                    ),
                )
            val selectedCatalog = assertIs<QueryResult.DefinitionCatalog>(selected, selected.toString())
            val entries = selectedCatalog.files.flatMap { file -> file.definitions }
            val moduleEntry = entries.single { entry -> entry.controlSequence.name == "cartouchecontextmodulevalue" }
            val environmentEntry =
                entries.single { entry -> entry.controlSequence.name == "cartouchecontextenvironmentvalue" }
            assertContains(moduleEntry.meaning.orEmpty(), "module-body")
            assertContains(environmentEntry.meaning.orEmpty(), "environment-body")
            assertFullSource(
                entry = moduleEntry,
                expectedFileName = "t-${fixture.moduleName}.mkxl",
                expectedDefinition = "\\def\\cartouchecontextmodulevalue",
            )
            assertFullSource(
                entry = environmentEntry,
                expectedFileName = "${fixture.environmentName}.tex",
                expectedDefinition = "\\def\\cartouchecontextenvironmentvalue",
            )
        }
    }

    /** Checks session definition catalogs against real ConTeXt. */
    @Test
    fun `live ConTeXt catalogs session definitions`() {
        requireLiveContext()
        withWorkingDirectory { directory ->
            val backend = backend(directory.toString())
            val sessionCatalog =
                execute(
                    backend,
                    contextSession(
                        contexts =
                            listOf(
                                InspectionContext.OtherCode(
                                    "\\def\\cartouchecontextsessionvalue{session-body}",
                                ),
                            ),
                    ),
                    Query.DefinitionCatalog(
                        scope = DefinitionCatalogScope.SESSION,
                        detail = DefinitionCatalogDetail.NAMES,
                    ),
                )
            val catalog = assertIs<QueryResult.DefinitionCatalog>(sessionCatalog, sessionCatalog.toString())
            val names =
                catalog.files
                    .flatMap { file -> file.definitions }
                    .map { entry -> entry.controlSequence.name }
                    .toSet()
            assertTrue("cartouchecontextsessionvalue" in names, names.toString())
        }
    }

    /** Checks missing ConTeXt assets and real compile-error classification. */
    @Test
    fun `live ConTeXt reports missing assets and compile errors`() {
        requireLiveContext()
        withWorkingDirectory { directory ->
            val backend = backend(directory.toString())
            val missing =
                execute(
                    backend,
                    contextSession(
                        dependencies =
                            listOf(
                                ModuleDependency("cartoucheabsentcontextmodule"),
                                EnvironmentFileDependency("cartoucheabsentcontextenvironment"),
                            ),
                    ),
                    Query.Meaning(ControlSequence("section")),
                )
            val missingFailure = assertIs<QueryResult.Failure>(missing)
            assertEquals(InspectionFailureKind.MISSING_ASSET, missingFailure.diagnostic.kind)
            assertContains(missingFailure.diagnostic.message, "ConTeXt module: cartoucheabsentcontextmodule")
            assertContains(
                missingFailure.diagnostic.message,
                "ConTeXt environment file: cartoucheabsentcontextenvironment",
            )

            val compileError =
                execute(
                    backend,
                    contextSession(
                        contexts =
                            listOf(
                                InspectionContext.OtherCode("\\undefinedcartouchecontrolsequence"),
                            ),
                    ),
                    Query.Meaning(ControlSequence("section")),
                )
            val failure = assertIs<QueryResult.Failure>(compileError, compileError.toString())
            assertEquals(
                InspectionFailureKind.COMPILE_ERROR,
                failure.diagnostic.kind,
                failure.diagnostic.message,
            )
        }
    }

    /** Checks that real ConTeXt execution leaves no generated artifacts behind. */
    @Test
    fun `live ConTeXt cleans up generated artifacts`() {
        requireLiveContext()
        withWorkingDirectory { directory ->
            val backend = backend(directory.toString())

            val result =
                execute(
                    backend,
                    contextSession(),
                    Query.Meaning(ControlSequence("section")),
                )

            assertIs<QueryResult.Meaning>(result)
            val leftovers =
                Files.list(directory).use { entries ->
                    entries
                        .iterator()
                        .asSequence()
                        .map { path -> path.fileName.toString() }
                        .toList()
                }
            assertTrue(leftovers.isEmpty(), "Expected an empty working directory, found $leftovers.")
        }
    }

    @Suppress("LongParameterList")
    private fun assertContextSource(
        backend: TeXEngineBackend,
        session: InspectionSession,
        name: String,
        expectedSuffix: String,
        expectedDefinition: String,
        samePath: Boolean = true,
    ) {
        val origin =
            assertIs<QueryResult.Origin>(
                execute(backend, session, Query.Origin(ControlSequence(name))),
            )
        assertTrue(origin.origin.path.endsWith(expectedSuffix), origin.origin.path)
        val source =
            assertIs<QueryResult.Source>(
                execute(backend, session, Query.Source(ControlSequence(name))),
            )
        val sourcePath = requireNotNull(source.excerpt.location?.file)
        assertTrue(sourcePath.endsWith(expectedSuffix), sourcePath)
        if (samePath) {
            assertEquals(origin.origin.path, sourcePath)
        }
        assertContains(source.excerpt.text, expectedDefinition)
    }

    private fun assertPreloadedSource(
        backend: TeXEngineBackend,
        session: InspectionSession,
        name: String,
        expectedSuffix: String,
        expectedDefinition: String,
    ) {
        val origin =
            assertIs<QueryResult.Origin>(
                execute(backend, session, Query.Origin(ControlSequence(name))),
            )
        assertTrue(origin.origin.path.endsWith(expectedSuffix), origin.origin.path)
        val source =
            assertIs<QueryResult.Source>(
                execute(backend, session, Query.Source(ControlSequence(name))),
            )
        val sourcePath = requireNotNull(source.excerpt.location?.file)
        assertTrue(sourcePath.endsWith(expectedSuffix), sourcePath)
        assertEquals(origin.origin.path, sourcePath)
        assertContains(source.excerpt.text, expectedDefinition)
    }

    private fun assertFullSource(
        entry: QueryResult.DefinitionEntry,
        expectedFileName: String,
        expectedDefinition: String,
    ) {
        val source =
            requireNotNull(entry.source) {
                "${entry.controlSequence}: missing source excerpt."
            }
        assertContains(source.text, expectedDefinition)
        val location =
            requireNotNull(source.location) {
                "${entry.controlSequence}: missing source location."
            }
        assertTrue(
            location.file.endsWith(expectedFileName),
            "Expected ${entry.controlSequence} in $expectedFileName, found ${location.file}.",
        )
    }

    private fun requireLiveContext() {
        assumeTrue(
            System.getenv("CARTOUCHE_LIVE_TEX") == "true",
            "Set CARTOUCHE_LIVE_TEX=true to run the installed ConTeXt engine.",
        )
        check(commandOutput("kpsewhich", "--version") != null) {
            "The live ConTeXt contract requires kpsewhich."
        }
        val luaMetaTeX = commandOutput("luametatex", "--version")
        check(luaMetaTeX != null && "LuaMetaTeX" in luaMetaTeX) {
            "The live ConTeXt contract requires LMTX/LuaMetaTeX; " +
                "luametatex --version reported: ${luaMetaTeX ?: "unavailable"}."
        }
        val context = commandOutput("context", "--version")
        check(context != null && "mkxl" in context) {
            "The live ConTeXt contract requires the LMTX (mkxl) target; " +
                "context --version reported: ${context ?: "unavailable"}."
        }
    }

    private fun commandOutput(
        executable: String,
        vararg arguments: String,
    ): String? =
        try {
            val result =
                JvmProcessRunner.run(
                    ProcessCommand(
                        arguments = arguments.toList(),
                        executable = executable,
                        timeout = AVAILABILITY_TIMEOUT,
                    ),
                )
            if (result.exitCode == 0) {
                result.standardOutput + "\n" + result.standardError
            } else {
                null
            }
        } catch (_: ProcessException) {
            null
        }

    private fun backend(workingDirectory: String?): TeXEngineBackend =
        TeXEngineBackend(
            runner = JvmProcessRunner,
            executables = TeXEngineExecutables(context = "context"),
            workingDirectory = workingDirectory,
            timeout = LIVE_PROCESS_TIMEOUT,
        )

    private fun contextSession(
        dependencies: List<org.islandoftex.cartouche.TeXDependency<*>> = emptyList(),
        contexts: List<InspectionContext<*>> = emptyList(),
    ): InspectionSession =
        InspectionSession(
            target = TeXTarget.Context(TeXEngine.LUAMETATEX),
            dependencies = dependencies,
            contexts = contexts,
        )

    private fun execute(
        backend: TeXEngineBackend,
        session: InspectionSession,
        query: Query<*>,
    ): QueryResult =
        JvmProcessRunner.withinInspection(LIVE_INSPECTION_TIMEOUT) {
            backend.execute(session, query)
        }

    private fun writeContextFixture(directory: Path): ContextFixture {
        val suffix = System.nanoTime().toString(HEX_RADIX)
        val moduleName = "cartouchecontextmodule$suffix"
        val environmentName = "cartouchecontextenvironment$suffix"
        val modulePath = directory.resolve("t-$moduleName.mkxl")
        val environmentPath = directory.resolve("$environmentName.tex")
        val innerModuleName = "cartouchecontextinner$suffix"
        val innerModulePath = directory.resolve("t-$innerModuleName.mkxl")
        Files.writeString(
            innerModulePath,
            "\\startmodule[$innerModuleName]\n" +
                "\\def\\cartouchecontextinnervalue{inner-body}\n" +
                "\\stopmodule\n",
            StandardCharsets.UTF_8,
        )
        Files.writeString(
            modulePath,
            "\\startmodule[$moduleName]\n" +
                "\\usemodule[$innerModuleName]\n" +
                "\\def\\cartouchecontextmodulevalue{module-body}\n" +
                "\\def\\startcartouchecontextmodule{begin}\n" +
                "\\def\\stopcartouchecontextmodule{end}\n" +
                "\\newdimen\\cartouchecontextmodulewidth\n" +
                "\\cartouchecontextmodulewidth=12pt\n" +
                "\\stopmodule\n",
            StandardCharsets.UTF_8,
        )
        Files.writeString(
            environmentPath,
            "\\def\\cartouchecontextenvironmentvalue{environment-body}\n",
            StandardCharsets.UTF_8,
        )
        return ContextFixture(moduleName, environmentName, innerModuleName)
    }

    private fun withWorkingDirectory(block: (Path) -> Unit) {
        val directory = Files.createTempDirectory("cartouche-context-live")
        try {
            block(directory)
        } finally {
            deleteRecursively(directory)
        }
    }

    private fun deleteRecursively(directory: Path) {
        if (!Files.exists(directory)) {
            return
        }
        Files.walk(directory).use { paths ->
            paths
                .sorted(Comparator.reverseOrder())
                .forEach { path -> Files.deleteIfExists(path) }
        }
    }

    private data class ContextFixture(
        val moduleName: String,
        val environmentName: String,
        val innerModuleName: String,
    )

    private companion object {
        const val HEX_RADIX = 16
        val AVAILABILITY_TIMEOUT = 10.seconds
        val LIVE_INSPECTION_TIMEOUT = 2.minutes
        val LIVE_PROCESS_TIMEOUT = 1.minutes
        const val LIVE_ENVIRONMENT_DEFINITIONS =
            "\\def\\startcartouchelivecontext{\\def\\cartoucheliveflag{inside}}" +
                "\\def\\stopcartouchelivecontext{\\relax}"
        const val LIVE_ORDER_DEFINITIONS =
            "\\def\\cartoucheorderfirst{first}" +
                "\\def\\cartoucheorderstate{closed}" +
                "\\def\\startcartoucheordered{\\def\\cartoucheorderstate{open}}" +
                "\\def\\stopcartoucheordered{" +
                "\\ifx\\cartoucheorderstate\\cartoucheorderfirst\\else" +
                "\\undefinedcartoucheorderfailure\\fi}"
    }
}
