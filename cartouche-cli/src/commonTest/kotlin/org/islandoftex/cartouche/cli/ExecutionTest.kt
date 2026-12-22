// SPDX-License-Identifier: BSD-3-Clause
@file:OptIn(kotlin.concurrent.atomics.ExperimentalAtomicApi::class)

package org.islandoftex.cartouche.cli

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.islandoftex.cartouche.BackendCapabilities
import org.islandoftex.cartouche.Cartouche
import org.islandoftex.cartouche.ControlSequence
import org.islandoftex.cartouche.DocumentClass
import org.islandoftex.cartouche.EnvironmentFileDependency
import org.islandoftex.cartouche.InspectionContext
import org.islandoftex.cartouche.InspectionSession
import org.islandoftex.cartouche.ModuleDependency
import org.islandoftex.cartouche.PackageDependency
import org.islandoftex.cartouche.ProcessCommand
import org.islandoftex.cartouche.ProcessException
import org.islandoftex.cartouche.ProcessResult
import org.islandoftex.cartouche.ProcessRunner
import org.islandoftex.cartouche.ProcessUnavailableException
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.QueryKind
import org.islandoftex.cartouche.QueryReport
import org.islandoftex.cartouche.QueryResult
import org.islandoftex.cartouche.TeXEngine
import org.islandoftex.cartouche.TeXFormat
import org.islandoftex.cartouche.TeXTarget
import org.islandoftex.cartouche.spi.InspectionBackend
import kotlin.concurrent.atomics.AtomicInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ExecutionTest {
    @Test
    fun `executeSession applies every LaTeX session setting in order`() {
        val backend = RecordingBackend()
        val session =
            InspectionSession(
                target = TeXTarget.LaTeX(TeXEngine.LUA, development = true),
                documentClass = DocumentClass("article", listOf("11pt")),
                dependencies = listOf(PackageDependency("amsmath", listOf("proof"))),
                contexts =
                    listOf(
                        InspectionContext.Environment("itemize"),
                        InspectionContext.Before("\\before"),
                    ),
                texOptions = listOf("-recorder", "-file-line-error"),
                temporaryDirectory = "/tmp/cartouche",
            )

        val report =
            Cartouche
                .withBackend(backend)
                .executeSession(session, listOf(Query.Meaning(ControlSequence("section"))))

        assertIs<QueryResult.Meaning>(report.results.single())
        assertEquals(session, backend.lastSession)
        assertEquals(session, report.session)
    }

    @Test
    fun `executeSession applies plain sessions too`() {
        val backend = RecordingBackend()
        val session =
            InspectionSession(
                target = TeXTarget.Plain(TeXEngine.XE),
                dependencies = listOf(org.islandoftex.cartouche.InputDependency("answers.tex")),
                contexts = listOf(InspectionContext.Environment("itemize")),
            )

        val report =
            Cartouche
                .withBackend(backend)
                .executeSession(session, listOf(Query.Meaning(ControlSequence("noindent"))))

        assertIs<QueryResult.Meaning>(report.results.single())
        assertEquals(session, backend.lastSession)
    }

    @Test
    fun `executeSession applies ConTeXt sessions too`() {
        val backend = RecordingBackend()
        val session =
            InspectionSession(
                target = TeXTarget.Context(TeXEngine.LUAMETATEX),
                dependencies =
                    listOf(
                        ModuleDependency("mymodule"),
                        EnvironmentFileDependency("myenv.tex"),
                    ),
                contexts =
                    listOf(
                        InspectionContext.Environment("itemize"),
                        InspectionContext.Before("\\before"),
                    ),
                texOptions = listOf("--compact"),
                temporaryDirectory = "/tmp/cartouche",
            )

        val report =
            Cartouche
                .withBackend(backend)
                .executeSession(
                    session,
                    listOf(
                        Query.Meaning(ControlSequence("section")),
                        Query.EnvironmentEndpoints("itemize"),
                    ),
                )

        assertIs<QueryResult.Meaning>(report.results[0])
        assertIs<QueryResult.EnvironmentEndpoints>(report.results[1])
        assertEquals(session, backend.lastSession)
        assertEquals(session, report.session)
    }

    @Test
    fun `ConTeXt on the transitional backend maps to a usage failure without probing`() {
        var processCalls = 0
        val executor =
            FacadeInspectionExecutor(
                runnerFactory = {
                    ProcessRunner {
                        processCalls++
                        ProcessResult(0, "", "")
                    }
                },
                cacheDirectory = "/tmp/cartouche-cache",
            )
        val request =
            InspectionRequest(
                BackendChoice.TEXDEF,
                InspectionSession(TeXTarget.Context()),
                listOf(Query.Meaning(ControlSequence("section"))),
            )

        val failure =
            assertFailsWith<CliFailureException> {
                executor.execute(request)
            }

        assertEquals(ExitCode.USAGE, failure.exitCode)
        assertEquals(0, processCalls)
    }

    @Test
    fun `shutdown closes registered probe caches and is idempotent`() {
        val executor =
            FacadeInspectionExecutor(
                runnerFactory = { ProcessRunner { ProcessResult(0, "", "") } },
                cacheDirectory = "/tmp/cartouche-cache",
            )
        executor.capabilities(BackendChoice.ENGINE)

        executor.shutdown()
        executor.shutdown()
    }

    @Test
    fun `ensureAvailable covers available unavailable and process failures`() {
        val available =
            FacadeInspectionExecutor {
                ProcessRunner {
                    ProcessResult(0, "", "texdef 1.10")
                }
            }
        available.ensureAvailable(BackendChoice.TEXDEF)

        val unavailable =
            FacadeInspectionExecutor {
                ProcessRunner {
                    ProcessResult(1, "", "")
                }
            }
        val unavailableFailure =
            assertFailsWith<CliFailureException> { unavailable.ensureAvailable(BackendChoice.TEXDEF) }
        assertEquals(ExitCode.MISSING_ASSET, unavailableFailure.exitCode)

        val launchFailure =
            FacadeInspectionExecutor {
                ProcessRunner { throw ProcessUnavailableException("missing") }
            }
        assertEquals(
            ExitCode.MISSING_ASSET,
            assertFailsWith<CliFailureException> { launchFailure.ensureAvailable(BackendChoice.ENGINE) }.exitCode,
        )

        val processFailure =
            FacadeInspectionExecutor {
                ProcessRunner { throw ProcessException("broken") }
            }
        assertEquals(
            ExitCode.TOOL_FAILURE,
            assertFailsWith<CliFailureException> { processFailure.ensureAvailable(BackendChoice.TEXDEF) }.exitCode,
        )
    }

    @Test
    fun `execute runs through the facade and reports typed failures`() {
        val success =
            FacadeInspectionExecutor {
                ProcessRunner { command ->
                    when {
                        "--value" in command.arguments -> ProcessResult(0, "\\the\\section:\n1pt", "")
                        else -> ProcessResult(0, "\\section:\nmacro:->section", "")
                    }
                }
            }
        val session = InspectionSession(TeXTarget.Plain())
        val query = Query.Meaning(ControlSequence("section"))
        val request = InspectionRequest(BackendChoice.TEXDEF, session, listOf(query))

        val report = success.execute(request)

        assertEquals("macro:->section", assertIs<QueryResult.Meaning>(report.results.single()).text)

        val launchFailure =
            FacadeInspectionExecutor {
                ProcessRunner { throw ProcessUnavailableException("missing") }
            }
        assertEquals(
            ExitCode.MISSING_ASSET,
            assertFailsWith<CliFailureException> { launchFailure.execute(request) }.exitCode,
        )

        val processFailure =
            FacadeInspectionExecutor {
                ProcessRunner { throw ProcessException("broken") }
            }
        assertEquals(
            ExitCode.TOOL_FAILURE,
            assertFailsWith<CliFailureException> { processFailure.execute(request) }.exitCode,
        )
    }

    @Test
    fun `capabilities reports backend data and process failures`() {
        val executor =
            FacadeInspectionExecutor {
                ProcessRunner {
                    ProcessResult(0, "texdef 1.10", "")
                }
            }
        val capabilities = executor.capabilities(BackendChoice.TEXDEF)
        assertEquals("texdef", capabilities.backendName)
        assertTrue(capabilities.available)
        assertEquals(
            setOf(
                QueryKind.INSPECT,
                QueryKind.MEANING,
                QueryKind.VALUE,
                QueryKind.ORIGIN,
                QueryKind.SOURCE,
                QueryKind.ENVIRONMENT_ENDPOINTS,
                QueryKind.PGF_KEY,
                QueryKind.DEFINITION_CATALOG,
                QueryKind.COMPONENT_METADATA,
            ),
            capabilities.queries,
        )

        val unavailable =
            FacadeInspectionExecutor {
                ProcessRunner { throw ProcessUnavailableException("missing") }
            }
        assertEquals(
            ExitCode.MISSING_ASSET,
            assertFailsWith<CliFailureException> { unavailable.capabilities(BackendChoice.TEXDEF) }.exitCode,
        )

        val broken =
            FacadeInspectionExecutor {
                ProcessRunner { throw ProcessException("broken") }
            }
        assertEquals(
            ExitCode.TOOL_FAILURE,
            assertFailsWith<CliFailureException> { broken.capabilities(BackendChoice.TEXDEF) }.exitCode,
        )
    }

    @Test
    fun `parallel execution bounds workers and preserves query order`() {
        val active = AtomicInt(0)
        val maximum = AtomicInt(0)
        val runner =
            ProcessRunner { command ->
                val current = active.addAndFetch(1)
                while (true) {
                    val previous = maximum.load()
                    if (current <= previous || maximum.compareAndSet(previous, current)) {
                        break
                    }
                }
                try {
                    runBlocking { delay(25) }
                    val name = command.arguments.last()
                    ProcessResult(0, "\\$name:\nmacro:->$name", "")
                } finally {
                    active.addAndFetch(-1)
                }
            }
        val executor = FacadeInspectionExecutor({ runner })
        val session = InspectionSession(TeXTarget.Plain())
        val queries =
            listOf("first", "second", "third", "fourth").map { name ->
                Query.Meaning(ControlSequence(name))
            }
        val request = InspectionRequest(BackendChoice.TEXDEF, session, queries)

        val report = executor.executeAll(listOf(request), jobs = 2).single()

        assertEquals(2, maximum.load())
        assertEquals(
            queries,
            report.results.map { result -> assertIs<QueryResult.Meaning>(result).query },
        )
    }

    @Test
    fun `sequential execution runs one task at a time`() {
        val active = AtomicInt(0)
        val maximum = AtomicInt(0)
        val runner =
            ProcessRunner { command ->
                val current = active.addAndFetch(1)
                while (true) {
                    val previous = maximum.load()
                    if (current <= previous || maximum.compareAndSet(previous, current)) {
                        break
                    }
                }
                try {
                    runBlocking { delay(10) }
                    val name = command.arguments.last()
                    ProcessResult(0, "\\$name:\nmacro:->$name", "")
                } finally {
                    active.addAndFetch(-1)
                }
            }
        val executor = FacadeInspectionExecutor({ runner })
        val session = InspectionSession(TeXTarget.Plain())
        val request =
            InspectionRequest(
                BackendChoice.TEXDEF,
                session,
                listOf(
                    Query.Meaning(ControlSequence("first")),
                    Query.Meaning(ControlSequence("second")),
                ),
            )

        val report = executor.executeAll(listOf(request), jobs = 1).single()

        assertEquals(1, maximum.load())
        assertEquals(2, report.results.size)
    }

    @Test
    fun `parallel execution propagates failures and validates job counts`() {
        val executor =
            FacadeInspectionExecutor {
                ProcessRunner { command ->
                    val name = command.arguments.last()
                    if (name == "broken") {
                        throw ProcessUnavailableException("missing")
                    }
                    runBlocking { delay(10) }
                    ProcessResult(0, "\\$name:\nmacro:->$name", "")
                }
            }
        val session = InspectionSession(TeXTarget.Plain())
        val request =
            InspectionRequest(
                BackendChoice.TEXDEF,
                session,
                listOf(
                    Query.Meaning(ControlSequence("good")),
                    Query.Meaning(ControlSequence("broken")),
                ),
            )

        assertEquals(
            ExitCode.MISSING_ASSET,
            assertFailsWith<CliFailureException> {
                executor.executeAll(listOf(request), jobs = 2)
            }.exitCode,
        )
        assertFailsWith<IllegalArgumentException> {
            executor.executeAll(listOf(request), jobs = 0)
        }
    }

    @Test
    fun `createCartouche selects both public backends`() {
        val runner = ProcessRunner { ProcessResult(0, "", "1.0") }
        assertIs<Cartouche>(createCartouche(BackendChoice.TEXDEF, runner))
        assertIs<Cartouche>(createCartouche(BackendChoice.ENGINE, runner))
        assertIs<Cartouche>(createCartouche(BackendChoice.TEXDEF, runner, "/cache"))
        assertIs<Cartouche>(createCartouche(BackendChoice.ENGINE, runner, "/cache"))
        assertIs<Cartouche>(createCartouche(BackendChoice.ENGINE, runner, " "))
    }

    @Test
    fun `availability and execution reuse one backend and its version probe`() {
        val commands = mutableListOf<ProcessCommand>()
        val runner =
            ProcessRunner { command ->
                commands += command
                if (command.arguments == listOf("--version")) {
                    ProcessResult(0, "texdef 1.10", "")
                } else {
                    ProcessResult(0, "\\section:\nmacro:->section", "")
                }
            }
        val executor = FacadeInspectionExecutor { runner }
        val session = InspectionSession(TeXTarget.Plain())
        val request =
            InspectionRequest(
                BackendChoice.TEXDEF,
                session,
                listOf(Query.Meaning(ControlSequence("section"))),
            )

        executor.ensureAvailable(BackendChoice.TEXDEF)
        val report = executor.execute(request)

        assertEquals("macro:->section", assertIs<QueryResult.Meaning>(report.results.single()).text)
        assertEquals(1, commands.count { command -> command.arguments == listOf("--version") })
        assertEquals(2, commands.size)
    }

    @Test
    fun `sequential execution memoizes duplicate exact queries`() {
        val commands = mutableListOf<ProcessCommand>()
        val runner =
            ProcessRunner { command ->
                commands += command
                ProcessResult(0, "\\section:\nmacro:->section", "")
            }
        val executor = FacadeInspectionExecutor { runner }
        val session = InspectionSession(TeXTarget.Plain())
        val query = Query.Meaning(ControlSequence("section"))
        val request = InspectionRequest(BackendChoice.TEXDEF, session, listOf(query, query))

        val report = executor.executeAll(listOf(request), jobs = 1).single()

        assertEquals(2, report.results.size)
        assertTrue(report.results.all { result -> result is QueryResult.Meaning })
        assertEquals(1, commands.size)
    }

    @Test
    fun `distinct sessions and queries are not merged by invocation memoization`() {
        val commands = mutableListOf<ProcessCommand>()
        val runner =
            ProcessRunner { command ->
                commands += command
                ProcessResult(0, "\\name:\nmacro:->value", "")
            }
        val executor = FacadeInspectionExecutor { runner }
        val plain = InspectionSession(TeXTarget.Plain())
        val latex = InspectionSession(TeXTarget.LaTeX())
        val first = Query.Meaning(ControlSequence("alpha"))
        val second = Query.Meaning(ControlSequence("beta"))
        val requests =
            listOf(
                InspectionRequest(BackendChoice.TEXDEF, plain, listOf(first)),
                InspectionRequest(BackendChoice.TEXDEF, plain, listOf(second)),
                InspectionRequest(BackendChoice.TEXDEF, latex, listOf(first)),
            )

        val reports = executor.executeAll(requests, jobs = 1)

        assertEquals(3, reports.size)
        assertEquals(3, commands.size)
    }

    @Test
    fun `parallel execution deduplicates identical in-flight queries`() {
        val active = AtomicInt(0)
        val maximum = AtomicInt(0)
        val commands = AtomicInt(0)
        val runner =
            ProcessRunner { command ->
                commands.addAndFetch(1)
                val current = active.addAndFetch(1)
                while (true) {
                    val previous = maximum.load()
                    if (current <= previous || maximum.compareAndSet(previous, current)) {
                        break
                    }
                }
                try {
                    runBlocking { delay(30) }
                    ProcessResult(0, "\\section:\nmacro:->section", "")
                } finally {
                    active.addAndFetch(-1)
                }
            }
        val executor = FacadeInspectionExecutor { runner }
        val session = InspectionSession(TeXTarget.Plain())
        val query = Query.Meaning(ControlSequence("section"))
        val request = InspectionRequest(BackendChoice.TEXDEF, session, listOf(query, query))

        val report = executor.executeAll(listOf(request), jobs = 2).single()

        assertEquals(2, report.results.size)
        assertEquals(1, commands.load())
        assertEquals(1, maximum.load())
    }

    @Test
    fun `distinct parallel queries still run concurrently`() {
        val active = AtomicInt(0)
        val maximum = AtomicInt(0)
        val runner =
            ProcessRunner { command ->
                val current = active.addAndFetch(1)
                while (true) {
                    val previous = maximum.load()
                    if (current <= previous || maximum.compareAndSet(previous, current)) {
                        break
                    }
                }
                try {
                    runBlocking { delay(25) }
                    val name = command.arguments.last()
                    ProcessResult(0, "\\$name:\nmacro:->$name", "")
                } finally {
                    active.addAndFetch(-1)
                }
            }
        val executor = FacadeInspectionExecutor { runner }
        val session = InspectionSession(TeXTarget.Plain())
        val request =
            InspectionRequest(
                BackendChoice.TEXDEF,
                session,
                listOf(
                    Query.Meaning(ControlSequence("first")),
                    Query.Meaning(ControlSequence("second")),
                ),
            )

        val report = executor.executeAll(listOf(request), jobs = 2).single()

        assertEquals(2, report.results.size)
        assertEquals(2, maximum.load())
    }

    @Test
    fun `ensureAvailable reuses the backend facade`() {
        var backendCreations = 0
        val executor =
            FacadeInspectionExecutor {
                backendCreations += 1
                ProcessRunner { ProcessResult(0, "texdef 1.10", "") }
            }

        executor.ensureAvailable(BackendChoice.TEXDEF)
        executor.ensureAvailable(BackendChoice.TEXDEF)
        executor.ensureAvailable(BackendChoice.TEXDEF)

        assertEquals(1, backendCreations)
    }

    @Test
    fun `exit code mapping covers every failure kind and precedence`() {
        fun diagnostic(kind: org.islandoftex.cartouche.InspectionFailureKind) =
            org.islandoftex.cartouche.InspectionDiagnostic(kind, "message", null)

        assertEquals(
            ExitCode.SUCCESS,
            ExitCode.fromDiagnostics(emptyList()),
        )
        assertEquals(
            ExitCode.SEMANTIC_FAILURE,
            ExitCode.fromDiagnostics(
                listOf(
                    diagnostic(org.islandoftex.cartouche.InspectionFailureKind.NOT_FOUND),
                ),
            ),
        )
        assertEquals(
            ExitCode.SEMANTIC_FAILURE,
            ExitCode.fromDiagnostics(
                listOf(
                    diagnostic(org.islandoftex.cartouche.InspectionFailureKind.UNSUPPORTED),
                ),
            ),
        )
        listOf(
            org.islandoftex.cartouche.InspectionFailureKind.COMPILE_ERROR,
            org.islandoftex.cartouche.InspectionFailureKind.TOOL_ERROR,
            org.islandoftex.cartouche.InspectionFailureKind.MALFORMED_OUTPUT,
        ).forEach { kind ->
            assertEquals(
                ExitCode.TOOL_FAILURE,
                ExitCode.fromDiagnostics(listOf(diagnostic(kind))),
            )
        }
        assertEquals(
            ExitCode.MISSING_ASSET,
            ExitCode.fromDiagnostics(
                listOf(
                    diagnostic(org.islandoftex.cartouche.InspectionFailureKind.TOOL_ERROR),
                    diagnostic(org.islandoftex.cartouche.InspectionFailureKind.MISSING_ASSET),
                ),
            ),
        )
        assertEquals(
            ExitCode.TOOL_FAILURE,
            ExitCode.fromDiagnostics(
                listOf(
                    diagnostic(org.islandoftex.cartouche.InspectionFailureKind.NOT_FOUND),
                    diagnostic(org.islandoftex.cartouche.InspectionFailureKind.TOOL_ERROR),
                ),
            ),
        )
    }

    @Test
    fun `inspection requests require at least one query`() {
        val session = InspectionSession(TeXTarget.Plain())
        assertFailsWith<IllegalArgumentException> {
            InspectionRequest(BackendChoice.TEXDEF, session, emptyList())
        }
    }

    @Test
    fun `default no-op helpers report unavailable operations`() {
        assertEquals(null, EmptyCliEnvironment.variable("EDITOR"))
        val failure =
            assertFailsWith<CliFailureException> {
                NoOpEditorLauncher.launch("ed", emptyList())
            }
        assertEquals(ExitCode.MISSING_ASSET, failure.exitCode)
        val defaultLoader = RequestLoader { throw CliFailureException(ExitCode.MISSING_ASSET, "unavailable") }
        assertEquals(ExitCode.MISSING_ASSET, assertFailsWith<CliFailureException> { defaultLoader.load("x") }.exitCode)
    }
}

private class RecordingBackend : InspectionBackend {
    override val name: String = "recording"
    var lastSession: InspectionSession? = null
    var lastQuery: Query<*>? = null

    override fun execute(
        session: InspectionSession,
        query: Query<*>,
    ): QueryResult {
        lastSession = session
        lastQuery = query
        return successfulResult(query)
    }

    override fun version(): String = "1.0"

    override fun isAvailable(): Boolean = true

    override fun capabilities(): BackendCapabilities =
        BackendCapabilities(
            backendName = name,
            backendVersion = version(),
            available = true,
            formats = setOf(TeXFormat.PLAIN, TeXFormat.LATEX),
            engines = setOf(TeXEngine.PDF),
            queries = QueryKind.entries.toSet(),
            features = emptySet(),
        )
}
