// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine

import org.islandoftex.cartouche.ControlSequence
import org.islandoftex.cartouche.DocumentClass
import org.islandoftex.cartouche.InputDependency
import org.islandoftex.cartouche.InspectionFailureKind
import org.islandoftex.cartouche.InspectionSession
import org.islandoftex.cartouche.PackageDependency
import org.islandoftex.cartouche.ProcessCommand
import org.islandoftex.cartouche.ProcessException
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.QueryKind
import org.islandoftex.cartouche.QueryResult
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

/** Checks the engine backend against explicitly enabled installed TeX engines. */
@Timeout(value = 5, unit = TimeUnit.MINUTES)
class TeXEngineBackendContractTest {
    /** Checks the complete public inspection contract against every available engine. */
    @Test
    fun `live engines answer meaning value origin and source`() {
        assumeTrue(
            System.getenv("CARTOUCHE_LIVE_TEX") == "true",
            "Set CARTOUCHE_LIVE_TEX=true to run the installed TeX engines.",
        )
        val engines = availableEngines()

        engines.forEach { engine ->
            val backend = backend(null)

            val meaning = inspect(backend, engine, "section", QueryKind.MEANING)
            assertContains(
                assertIs<QueryResult.Meaning>(meaning).text,
                "macro",
                message = engine.name,
            )

            val value = inspect(backend, engine, "textwidth", QueryKind.VALUE)
            assertContains(
                assertIs<QueryResult.Value>(value).text,
                "pt",
                message = engine.name,
            )

            val undefined = inspect(backend, engine, "cartoucheundefinedcommand", QueryKind.MEANING)
            assertEquals("undefined", assertIs<QueryResult.Meaning>(undefined).text)

            val nonValue = inspect(backend, engine, "section", QueryKind.VALUE)
            assertEquals(
                InspectionFailureKind.NOT_FOUND,
                assertIs<QueryResult.Failure>(nonValue).diagnostic.kind,
            )

            val origin = inspect(backend, engine, "emph", QueryKind.ORIGIN)
            val originFile = assertIs<QueryResult.Origin>(origin).origin.path
            assertTrue(originFile.endsWith("latex.ltx"), originFile)

            val source = inspect(backend, engine, "emph", QueryKind.SOURCE)
            val excerpt = assertIs<QueryResult.Source>(source).excerpt
            val location = requireNotNull(excerpt.location)
            assertTrue(location.file.endsWith("latex.ltx"), location.file)
            assertContains(excerpt.text, "\\emph")

            val firstDefinition = inspect(backend, engine, "par", QueryKind.ORIGIN)
            val firstDefinitionPath = assertIs<QueryResult.Origin>(firstDefinition).origin.path
            assertTrue(firstDefinitionPath.endsWith("latex.ltx"), firstDefinitionPath)

            val firstSource = inspect(backend, engine, "par", QueryKind.SOURCE)
            val firstExcerpt = assertIs<QueryResult.Source>(firstSource).excerpt
            val firstLocation = requireNotNull(firstExcerpt.location)
            assertTrue(firstLocation.file.endsWith("latex.ltx"), firstLocation.file)
            assertContains(firstExcerpt.text, "\\cs_set_eq:NN \\par")
            assertFalse(firstExcerpt.text.contains("\\def\\par"))
        }
    }

    /** Checks source discovery through explicitly enabled development formats. */
    @Test
    fun `live development formats locate the stable LaTeX source`() {
        assumeTrue(
            System.getenv("CARTOUCHE_LIVE_TEX") == "true",
            "Set CARTOUCHE_LIVE_TEX=true to run the installed TeX engines.",
        )
        val engines = availableEngines()

        engines.forEach { engine ->
            val backend = backend(null)

            val origin =
                inspect(
                    backend = backend,
                    engine = engine,
                    name = "emph",
                    kind = QueryKind.ORIGIN,
                    development = true,
                )
            val originFile = assertIs<QueryResult.Origin>(origin).origin.path
            assertTrue(originFile.endsWith("latex.ltx"), originFile)

            val source =
                inspect(
                    backend = backend,
                    engine = engine,
                    name = "emph",
                    kind = QueryKind.SOURCE,
                    development = true,
                )
            val excerpt = assertIs<QueryResult.Source>(source).excerpt
            val location = requireNotNull(excerpt.location)
            assertTrue(location.file.endsWith("latex.ltx"), location.file)
            assertContains(excerpt.text, "\\emph")
        }
    }

    /** Checks source discovery for definitions generated by LaTeX packages. */
    @Test
    fun `live packages expose generated definition sources`() {
        assumeTrue(
            System.getenv("CARTOUCHE_LIVE_TEX") == "true",
            "Set CARTOUCHE_LIVE_TEX=true to run the installed TeX engines.",
        )
        val engines = availableEngines()

        engines.forEach { engine ->
            livePackageDefinitions(engine)
        }
    }

    /** Checks that transitive missing packages retain the missing-asset taxonomy. */
    @Test
    fun `live transitive missing package is reported as missing asset`() {
        assumeTrue(
            System.getenv("CARTOUCHE_LIVE_TEX") == "true",
            "Set CARTOUCHE_LIVE_TEX=true to run the installed TeX engines.",
        )
        val directory = Files.createTempDirectory("cartouche-missing-dependency")
        val packageName = "cartouchemissingdependency"
        val packagePath = directory.resolve("$packageName.sty")
        try {
            Files.writeString(
                packagePath,
                "\\RequirePackage{cartoucheabsentdependency}\n",
                StandardCharsets.UTF_8,
            )
            availableEngines().forEach { engine ->
                val result =
                    inspectPackage(
                        backend = backend(directory.toString()),
                        engine = engine,
                        packageName = packageName,
                        name = "section",
                        kind = QueryKind.MEANING,
                    )
                val failure = assertIs<QueryResult.Failure>(result)
                assertEquals(InspectionFailureKind.MISSING_ASSET, failure.diagnostic.kind)
                assertContains(failure.diagnostic.message, "cartoucheabsentdependency.sty")
            }
        } finally {
            Files.deleteIfExists(packagePath)
            Files.deleteIfExists(directory)
        }
    }

    /** Checks plain-TeX input discovery against every available engine. */
    @Test
    fun `live plain engines load an existing input`() {
        assumeTrue(
            System.getenv("CARTOUCHE_LIVE_TEX") == "true",
            "Set CARTOUCHE_LIVE_TEX=true to run the installed TeX engines.",
        )
        val engines = availableEngines()

        engines.forEach { engine ->
            livePlainInput(engine)
        }
    }

    private fun livePackageDefinitions(engine: TeXEngine) {
        val directory = Files.createTempDirectory("cartouche-engine-live")
        val packageName = "cartouchelivepackage"
        val packagePath = directory.resolve("$packageName.sty")
        try {
            Files.writeString(
                packagePath,
                "\\NeedsTeXFormat{LaTeX2e}\n" +
                    "\\newif\\ifcartoucheliveflag\n" +
                    "\\newenvironment{cartoucheliveenvironment}{}{}\n" +
                    "\\newtheorem{cartouchelivetheorem}{Theorem}\n" +
                    "\\newcounter{cartouchelivecounter}\n",
                StandardCharsets.UTF_8,
            )
            val backend = backend(directory.toString())
            assertGeneratedPackageOrigin(backend, engine, packageName)
            assertGeneratedPackageSources(backend, engine, packageName)
        } finally {
            Files.deleteIfExists(packagePath)
            Files.deleteIfExists(directory)
        }
    }

    private fun assertGeneratedPackageOrigin(
        backend: TeXEngineBackend,
        engine: TeXEngine,
        packageName: String,
    ) {
        val origin =
            inspectPackage(
                backend = backend,
                engine = engine,
                packageName = packageName,
                name = "cartoucheliveflagtrue",
                kind = QueryKind.ORIGIN,
            )
        assertTrue(
            assertIs<QueryResult.Origin>(origin).origin.path.endsWith("$packageName.sty"),
        )
    }

    private fun assertGeneratedPackageSources(
        backend: TeXEngineBackend,
        engine: TeXEngine,
        packageName: String,
    ) {
        val expectedDefinitions =
            mapOf(
                "cartoucheliveflagtrue" to "\\newif\\ifcartoucheliveflag",
                "cartoucheliveenvironment" to "\\newenvironment{cartoucheliveenvironment}",
                "endcartoucheliveenvironment" to "\\newenvironment{cartoucheliveenvironment}",
                "cartouchelivetheorem" to "\\newtheorem{cartouchelivetheorem}",
                "endcartouchelivetheorem" to "\\newtheorem{cartouchelivetheorem}",
                "thecartouchelivetheorem" to "\\newtheorem{cartouchelivetheorem}",
                "c@cartouchelivetheorem" to "\\newtheorem{cartouchelivetheorem}",
                "thecartouchelivecounter" to "\\newcounter{cartouchelivecounter}",
            )
        expectedDefinitions.forEach { (name, definition) ->
            assertPackageSource(backend, engine, packageName, name, definition)
        }
    }

    private fun assertPackageSource(
        backend: TeXEngineBackend,
        engine: TeXEngine,
        packageName: String,
        name: String,
        expectedDefinition: String,
    ) {
        val source =
            inspectPackage(
                backend = backend,
                engine = engine,
                packageName = packageName,
                name = name,
                kind = QueryKind.SOURCE,
            )
        val excerpt = assertIs<QueryResult.Source>(source, source.toString()).excerpt
        val location = requireNotNull(excerpt.location)
        assertTrue(location.file.endsWith("$packageName.sty"), location.file)
        assertContains(excerpt.text, expectedDefinition, message = engine.name)
    }

    private fun inspectPackage(
        backend: TeXEngineBackend,
        engine: TeXEngine,
        packageName: String,
        name: String,
        kind: QueryKind,
    ): QueryResult {
        val query = query(name, kind)
        val session =
            InspectionSession(
                target = TeXTarget.LaTeX(engine),
                documentClass = DocumentClass("article"),
                dependencies = listOf(PackageDependency(packageName)),
                contexts = emptyList(),
            )
        return JvmProcessRunner.withinInspection(LIVE_INSPECTION_TIMEOUT) {
            backend.execute(session, query)
        }
    }

    private fun livePlainInput(engine: TeXEngine) {
        val directory = Files.createTempDirectory("cartouche-engine-live")
        try {
            Files.writeString(
                directory.resolve("answers.tex"),
                "\\def\\cartoucheanswer{42}\n",
                StandardCharsets.UTF_8,
            )
            Files.writeString(
                directory.resolve("exact"),
                "\\def\\cartoucheexactanswer{43}\n",
                StandardCharsets.UTF_8,
            )
            val backend = backend(directory.toString())
            inspectPlainInput(backend, engine, "cartoucheanswer", "answers", "42")
            inspectPlainInput(backend, engine, "cartoucheexactanswer", "exact", "43")
        } finally {
            Files.deleteIfExists(directory.resolve("exact"))
            Files.deleteIfExists(directory.resolve("answers.tex"))
            Files.deleteIfExists(directory)
        }
    }

    private fun inspectPlainInput(
        backend: TeXEngineBackend,
        engine: TeXEngine,
        name: String,
        input: String,
        expected: String,
    ) {
        val query = query(name, QueryKind.MEANING)
        val session =
            InspectionSession(
                target = TeXTarget.Plain(engine),
                documentClass = null,
                dependencies = listOf(InputDependency(input)),
                contexts = emptyList(),
            )

        val result =
            JvmProcessRunner.withinInspection(LIVE_INSPECTION_TIMEOUT) {
                backend.execute(session, query)
            }

        val meaning = assertIs<QueryResult.Meaning>(result, result.toString())
        assertContains(meaning.text, expected, message = engine.name)
    }

    private fun backend(workingDirectory: String?): TeXEngineBackend =
        TeXEngineBackend(
            runner = JvmProcessRunner,
            executables =
                TeXEngineExecutables(
                    pdfTeX = "pdftex",
                    luaTeX = "luatex",
                    xeTeX = "xetex",
                ),
            workingDirectory = workingDirectory,
            timeout = LIVE_PROCESS_TIMEOUT,
        )

    private fun inspect(
        backend: TeXEngineBackend,
        engine: TeXEngine,
        name: String,
        kind: QueryKind,
        development: Boolean = false,
    ): QueryResult {
        val query = query(name, kind)
        val session =
            InspectionSession(
                target = TeXTarget.LaTeX(engine, development),
                documentClass = DocumentClass("article"),
                dependencies = emptyList(),
                contexts = emptyList(),
            )
        return JvmProcessRunner.withinInspection(LIVE_INSPECTION_TIMEOUT) {
            backend.execute(session, query)
        }
    }

    private fun query(
        name: String,
        kind: QueryKind,
    ): Query<*> =
        when (kind) {
            QueryKind.MEANING -> Query.Meaning(ControlSequence(name))
            QueryKind.VALUE -> Query.Value(ControlSequence(name))
            QueryKind.ORIGIN -> Query.Origin(ControlSequence(name))
            QueryKind.SOURCE -> Query.Source(ControlSequence(name))
            else -> error("The backend contract does not support query kind $kind.")
        }

    private fun availableEngines(): List<TeXEngine> {
        assumeTrue(commandIsAvailable("kpsewhich"), "kpsewhich is not installed.")
        val engines =
            TeXEngine.entries.filter { engine ->
                engine != TeXEngine.LUAMETATEX && commandIsAvailable(engine.executable())
            }
        assumeTrue(engines.isNotEmpty(), "No supported TeX engine is installed.")
        return engines
    }

    private fun TeXEngine.executable(): String =
        when (this) {
            TeXEngine.PDF -> "pdftex"
            TeXEngine.LUA -> "luatex"
            TeXEngine.XE -> "xetex"
            TeXEngine.LUAMETATEX -> "context"
        }

    private fun commandIsAvailable(command: String): Boolean =
        try {
            val result =
                JvmProcessRunner.run(
                    ProcessCommand(
                        arguments = listOf("--version"),
                        executable = command,
                        timeout = AVAILABILITY_TIMEOUT,
                    ),
                )
            result.exitCode == 0
        } catch (_: ProcessException) {
            false
        }
}

private val AVAILABILITY_TIMEOUT = 10.seconds
private val LIVE_INSPECTION_TIMEOUT = 1.minutes
private val LIVE_PROCESS_TIMEOUT = 1.minutes
