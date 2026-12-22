// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine

import org.islandoftex.cartouche.InspectionEventSink
import org.islandoftex.cartouche.InspectionFailureKind
import org.islandoftex.cartouche.InspectionSession
import org.islandoftex.cartouche.PackageDependency
import org.islandoftex.cartouche.ProcessException
import org.islandoftex.cartouche.ProcessResult
import org.islandoftex.cartouche.ProcessUnavailableException
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.QueryKind
import org.islandoftex.cartouche.QueryResult
import org.islandoftex.cartouche.TeXEngine
import org.islandoftex.cartouche.TeXTarget
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class TeXEngineBackendCoverageTest {
    @Test
    fun `every public constructor creates a backend`() {
        val runner = FakeEngineRunner(FakeEngineFileSystem())
        val executables = TeXEngineExecutables()
        val eventSink = InspectionEventSink { }
        val probeCache = FakeEngineProbeCache()
        val configuration = TeXEngineConfiguration(executables = executables)
        val backends =
            listOf(
                TeXEngineBackend(runner),
                TeXEngineBackend(runner, executables),
                TeXEngineBackend(runner, executables, null, null),
                TeXEngineBackend(runner, configuration),
                TeXEngineBackend(runner, eventSink),
                TeXEngineBackend(runner, eventSink, executables),
                TeXEngineBackend(runner, eventSink, configuration),
                TeXEngineBackend(runner, configuration, probeCache),
                TeXEngineBackend(runner, probeCache),
                TeXEngineBackend(runner, eventSink, configuration, probeCache),
            )

        assertEquals(10, backends.size)
    }

    @Test
    fun `backend constructors with a probe cache reuse positive probes`() {
        val fileSystem = FakeEngineFileSystem()
        val runner = FakeEngineRunner(fileSystem)
        val cache = FakeEngineProbeCache()
        val configuration =
            TeXEngineConfiguration(
                executables = TeXEngineExecutables(),
                kpseWhich = "kpsewhich",
                workingDirectory = null,
                timeout = null,
            )
        val first =
            TeXEngineBackend(
                runner = runner,
                configuration = configuration,
                fileSystem = fileSystem,
                probeCache = cache,
            )
        val session = InspectionSession(TeXTarget.LaTeX())
        val query = engineQuery("section", QueryKind.MEANING)

        assertIs<QueryResult.Meaning>(first.execute(session, query))
        assertTrue(
            cache.stores.any { store ->
                store.key.contains("executable-version") && store.value.contains("version ")
            },
        )
        val versionCommands = runner.commands.count { command -> command.arguments == listOf("--version") }
        val probeCommands = runner.commands.size
        val second =
            TeXEngineBackend(
                runner = runner,
                configuration = configuration,
                fileSystem = fileSystem,
                probeCache = cache,
            )

        assertIs<QueryResult.Meaning>(second.execute(session, query))
        assertEquals(
            versionCommands,
            runner.commands.count { command -> command.arguments == listOf("--version") },
        )
        assertEquals(probeCommands + 1, runner.commands.size)
    }

    @Test
    fun `an ambiguous control sequence is rejected before asset inventory`() {
        val fixture = fixture()
        val query = query("foo{bar}", QueryKind.MEANING)

        val result =
            fixture.backend.execute(
                session(TeXTarget.LaTeX()),
                query,
            )

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.NOT_FOUND, failure.diagnostic.kind)
        assertEquals(0, fixture.runner.commands.size)
    }

    @Test
    fun `availability requires a reachable engine as well as the inventory tool`() {
        val fixture = fixture()
        fixture.runner.versionFailures += "/bin/pdftex"
        fixture.runner.versionFailures += "/bin/luatex"
        fixture.runner.versionFailures += "/bin/xetex"
        fixture.runner.versionFailures += "/bin/context"

        assertFalse(fixture.backend.isAvailable())
    }

    @Test
    fun `availability propagates a process-boundary failure`() {
        val fixture = fixture()
        fixture.runner.processFailure = ProcessUnavailableException("could not spawn")

        val failure =
            assertFailsWith<ProcessUnavailableException> {
                fixture.backend.isAvailable()
            }

        assertContains(failure.message.orEmpty(), "could not spawn")
    }

    @Test
    fun `version falls back to the next reachable engine`() {
        val fixture = fixture()
        fixture.fileSystem.executables.remove("pdftex")

        assertContains(fixture.backend.version(), "luatex")
    }

    @Test
    fun `a TeX-side missing asset is distinguished from a host-side missing asset`() {
        val fixture = fixture()
        fixture.runner.kpsePaths["missingpackage.sty"] = "/tex/missingpackage.sty"
        fixture.runner.emitMissingAssetMarker = true
        fixture.runner.missingAssetName = "missingpackage.sty"
        val query = query("section", QueryKind.MEANING)
        val session =
            session(
                TeXTarget.LaTeX(),
                dependencies = listOf(PackageDependency("missingpackage")),
            )

        val result = fixture.backend.execute(session, query)

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.MISSING_ASSET, failure.diagnostic.kind)
        assertContains(failure.diagnostic.message, "LaTeX package: missingpackage.sty")
    }

    @Test
    fun `a transitive missing file is distinguished from a compile error`() {
        val fixture = fixture()
        fixture.runner.engineProcessFailure = null
        fixture.runner.engineOutputProvider = { _, _ ->
            ProcessResult(
                exitCode = 1,
                standardOutput = "",
                standardError = "! LaTeX Error: File `cartouche-absent.sty' not found.",
            )
        }
        val query = query("section", QueryKind.MEANING)

        val result =
            fixture.backend.execute(
                session(TeXTarget.LaTeX()),
                query,
            )

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.MISSING_ASSET, failure.diagnostic.kind)
        assertContains(failure.diagnostic.message, "cartouche-absent.sty")
    }

    @Test
    fun `a completed protocol without an answer is not found`() {
        val fixture = fixture()
        fixture.runner.omitAnswer = true
        val query = query("section", QueryKind.MEANING)

        val result =
            fixture.backend.execute(
                session(TeXTarget.LaTeX()),
                query,
            )

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.NOT_FOUND, failure.diagnostic.kind)
        assertContains(failure.diagnostic.message, "did not return an answer")
    }

    @Test
    fun `a focused missing-number error is not a value`() {
        val fixture = fixture()
        fixture.runner.meaningText = "\\dimen124"
        fixture.runner.valueEngineResult =
            ProcessResult(
                exitCode = 1,
                standardOutput = "",
                standardError = "! Missing number.",
            )
        val query = query("textwidth", QueryKind.VALUE)

        val result =
            fixture.backend.execute(
                session(TeXTarget.LaTeX()),
                query,
            )

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.NOT_FOUND, failure.diagnostic.kind)
        assertEquals(1, failure.diagnostic.exitCode)
    }

    @Test
    fun `a failed fallback value document is a tool error`() {
        val fixture = fixture()
        fixture.runner.meaningText = "\\dimen124"
        fixture.runner.omitCombinedValueFrame = true
        fixture.runner.onEngineCall = {
            fixture.fileSystem.writesSucceed = false
        }
        val query = query("textwidth", QueryKind.VALUE)

        val result =
            fixture.backend.execute(
                session(TeXTarget.LaTeX()),
                query,
            )

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.TOOL_ERROR, failure.diagnostic.kind)
    }

    @Test
    fun `a supported value outside the combined guard falls back to a value document`() {
        val fixture = fixture()
        fixture.runner.meaningText = "constant dimension 12.0pt"
        fixture.runner.valueText = "12.0pt"
        fixture.runner.omitCombinedValueFrame = true
        val query = query("textwidth", QueryKind.VALUE)

        val result =
            fixture.backend.execute(
                session(TeXTarget.LaTeX()),
                query,
            )

        assertEquals("12.0pt", assertIs<QueryResult.Value>(result).text)
        assertEquals(2, fixture.runner.documents.size)
        assertEquals(1, fixture.runner.documents.count { document -> "MEANING-BEGIN@@" in document })
        assertEquals(2, fixture.runner.documents.count { document -> "VALUE-BEGIN@@" in document })
    }

    @Test
    fun `a failed meaning document during a value query is a tool error`() {
        val fixture = fixture()
        fixture.fileSystem.writesSucceed = false
        val query = query("textwidth", QueryKind.VALUE)

        val result =
            fixture.backend.execute(
                session(TeXTarget.LaTeX()),
                query,
            )

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.TOOL_ERROR, failure.diagnostic.kind)
    }

    @Test
    fun `a failed definition document is a tool error`() {
        val fixture = fixture()
        fixture.fileSystem.writesSucceed = false
        val query = query("section", QueryKind.ORIGIN)

        val result =
            fixture.backend.execute(
                session(TeXTarget.LaTeX()),
                query,
            )

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.TOOL_ERROR, failure.diagnostic.kind)
    }

    @Test
    fun `an undefined definition is not found`() {
        val fixture = fixture()
        fixture.runner.meaningText = "undefined"
        val query = query("missing", QueryKind.ORIGIN)

        val result =
            fixture.backend.execute(
                session(TeXTarget.LaTeX()),
                query,
            )

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.NOT_FOUND, failure.diagnostic.kind)
        assertContains(failure.diagnostic.message, "undefined")
    }

    @Test
    fun `an engine DVI artifact is cleaned up after inspection`() {
        val fixture = fixture()
        fixture.runner.onEngineCall = { runner ->
            val command = runner.commands.last()
            val jobName =
                command.arguments
                    .first { argument -> argument.startsWith("-jobname=") }
                    .removePrefix("-jobname=")
            fixture.fileSystem.files["/work/$jobName.dvi"] = "dvi"
        }
        val query = query("section", QueryKind.MEANING)

        val result =
            fixture.backend.execute(
                session(TeXTarget.LaTeX()),
                query,
            )

        assertIs<QueryResult.Meaning>(result)
        assertTrue(
            fixture.fileSystem.files.keys
                .none { it.endsWith(".dvi") },
        )
    }

    @Test
    fun `ConTeXt engine temporary artifacts are cleaned up after inspection`() {
        val fixture = fixture()
        fixture.runner.onEngineCall = { runner ->
            val command = runner.commands.last()
            val jobName =
                command.arguments
                    .first { argument -> argument.startsWith("--jobname=") }
                    .removePrefix("--jobname=")
            fixture.fileSystem.files["/work/$jobName.tuc"] = "tuc"
            fixture.fileSystem.files["/work/$jobName.tuo"] = "tuo"
        }

        val result =
            fixture.backend.execute(
                session(TeXTarget.Context()),
                query("section", QueryKind.MEANING),
            )

        assertIs<QueryResult.Meaning>(result)
        assertTrue(
            fixture.fileSystem.files.keys
                .none { path -> path.endsWith(".tuc") || path.endsWith(".tuo") },
        )
        val engineCommand = fixture.runner.commands.last()
        assertEquals("/bin/context", engineCommand.executable)
        assertEquals("--batchmode", engineCommand.arguments.first())
    }

    @Test
    fun `an engine process failure cleans up its generated document`() {
        val fixture = fixture()
        fixture.runner.engineProcessFailure = ProcessException("engine failed")
        val query = query("section", QueryKind.MEANING)

        val failure =
            assertFailsWith<ProcessException> {
                fixture.backend.execute(
                    session(TeXTarget.LaTeX()),
                    query,
                )
            }

        assertContains(failure.message.orEmpty(), "engine failed")
        val documentPath =
            fixture.runner.commands
                .last()
                .arguments
                .last()
        assertFalse(documentPath in fixture.fileSystem.files)
    }

    @Test
    fun `a preloaded definition is found in the format source`() {
        val fixture = fixture()
        fixture.runner.omitOriginFile = true
        fixture.fileSystem.files["/tex/latex.ltx"] = "\\newcommand\\section{body}\n"
        val query = query("section", QueryKind.ORIGIN)

        val result =
            fixture.backend.execute(
                session(TeXTarget.LaTeX()),
                query,
            )

        val origin = assertIs<QueryResult.Origin>(result)
        assertEquals("latex.ltx", origin.origin.fileName)
        assertEquals("/tex/latex.ltx", origin.origin.path)
    }

    @Test
    fun `a box register has no expandable value`() {
        val fixture = fixture()
        fixture.runner.meaningText = "\\box9"
        val query = query("box9", QueryKind.VALUE)

        val result =
            fixture.backend.execute(
                session(TeXTarget.LaTeX()),
                query,
            )

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.NOT_FOUND, failure.diagnostic.kind)
        assertEquals(
            1,
            fixture.runner.commands.count { command ->
                command.arguments.any { argument -> argument.startsWith("-jobname=") }
            },
        )
    }

    @Test
    fun `every expandable TeX value family is classified as a value`() {
        val meanings =
            listOf(
                "\\count123",
                "\\dimen42",
                "\\skip42",
                "\\muskip42",
                "\\baselineskip",
                "\\interlinepenalty",
                "\\parskip",
            )

        meanings.forEach { meaning ->
            val fixture = fixture()
            fixture.runner.meaningText = meaning
            fixture.runner.valueText = "345.0pt"
            val query = query("textwidth", QueryKind.VALUE)

            val result =
                fixture.backend.execute(
                    session(TeXTarget.LaTeX()),
                    query,
                )

            assertEquals("345.0pt", assertIs<QueryResult.Value>(result).text)
        }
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

    private fun query(
        name: String,
        kind: QueryKind,
    ): Query<*> = engineQuery(name, kind)

    private fun session(
        target: TeXTarget,
        dependencies: List<org.islandoftex.cartouche.TeXDependency<*>> = emptyList(),
    ): InspectionSession =
        InspectionSession(
            target = target,
            documentClass = null,
            dependencies = dependencies,
            contexts = emptyList(),
        )

    private data class Fixture(
        val backend: TeXEngineBackend,
        val runner: FakeEngineRunner,
        val fileSystem: FakeEngineFileSystem,
    )
}
