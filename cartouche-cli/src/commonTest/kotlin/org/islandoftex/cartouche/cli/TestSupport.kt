// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cli

import com.github.ajalt.clikt.core.CliktCommand
import com.github.ajalt.clikt.core.CliktError
import com.github.ajalt.clikt.core.PrintHelpMessage
import com.github.ajalt.clikt.core.ProgramResult
import com.github.ajalt.clikt.core.UsageError
import com.github.ajalt.clikt.core.parse
import com.github.ajalt.clikt.parsers.CommandLineParser
import com.github.ajalt.clikt.testing.CliktCommandTestResult
import com.github.ajalt.clikt.testing.test
import org.islandoftex.cartouche.BackendCapabilities
import org.islandoftex.cartouche.BackendFeature
import org.islandoftex.cartouche.ComponentKind
import org.islandoftex.cartouche.ControlSequence
import org.islandoftex.cartouche.DefinitionOrigin
import org.islandoftex.cartouche.FactResult
import org.islandoftex.cartouche.InspectionDiagnostic
import org.islandoftex.cartouche.InspectionFailureKind
import org.islandoftex.cartouche.InspectionSession
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.QueryKind
import org.islandoftex.cartouche.QueryReport
import org.islandoftex.cartouche.QueryResult
import org.islandoftex.cartouche.SourceExcerpt
import org.islandoftex.cartouche.SourceLocation
import org.islandoftex.cartouche.TeXEngine
import org.islandoftex.cartouche.TeXFormat

internal class RecordingExecutor(
    var available: Boolean = true,
    var capabilities: BackendCapabilities = defaultCapabilities(),
    var responder: (Query<*>) -> QueryResult = ::successfulResult,
) : InspectionExecutor {
    val ensuredBackends = mutableListOf<BackendChoice>()
    val capabilityRequests = mutableListOf<BackendChoice>()
    val requests = mutableListOf<InspectionRequest>()
    var ensureFailure: CliFailureException? = null
    var executeFailure: CliFailureException? = null
    var lastJobs: Int? = null
    var shutdowns: Int = 0

    override fun ensureAvailable(backend: BackendChoice) {
        ensuredBackends += backend
        ensureFailure?.let { throw it }
        if (!available) {
            throw CliFailureException(ExitCode.MISSING_ASSET, "The ${backend.cliName} backend is unavailable.")
        }
    }

    override fun execute(request: InspectionRequest): QueryReport {
        requests += request
        executeFailure?.let { throw it }
        return QueryReport(
            session = request.session,
            results = request.queries.map(responder),
        )
    }

    override fun executeAll(
        requests: List<InspectionRequest>,
        jobs: Int,
    ): List<QueryReport> {
        require(jobs > 0) { "The job count must be positive." }
        lastJobs = jobs
        return requests.map { execute(it) }
    }

    override fun capabilities(backend: BackendChoice): BackendCapabilities {
        capabilityRequests += backend
        return capabilities
    }

    override fun shutdown() {
        shutdowns += 1
    }
}

internal class RecordingEditorLauncher(
    var exitCode: Int = 0,
) : EditorLauncher {
    val invocations = mutableListOf<Pair<String, List<String>>>()
    var failure: CliFailureException? = null

    override fun launch(
        executable: String,
        arguments: List<String>,
    ): Int {
        failure?.let { throw it }
        invocations += executable to arguments
        return exitCode
    }
}

internal class MapCliEnvironment(
    private val values: Map<String, String>,
) : CliEnvironment {
    override fun variable(name: String): String? = values[name]
}

internal class RecordingPresentation : CliPresentation {
    val renderedTexts = mutableListOf<String>()
    val textOptions = mutableListOf<ResolvedGlobalOptions>()
    val panelTitles = mutableListOf<String>()
    val keyValueRows = mutableListOf<List<Pair<String, String>>>()
    val keyValueOptions = mutableListOf<ResolvedGlobalOptions>()
    val renderedResults = mutableListOf<List<QueryResult>>()
    val resultOptions = mutableListOf<ResolvedGlobalOptions>()
    val renderedDiagnostics = mutableListOf<List<InspectionDiagnostic>>()
    val diagnosticOptions = mutableListOf<ResolvedGlobalOptions>()
    val progressMessages = mutableListOf<String>()
    val progressOptions = mutableListOf<ResolvedGlobalOptions>()
    var progressRuns: Int = 0
    var progressFinished: Int = 0

    override fun renderText(
        text: String,
        options: ResolvedGlobalOptions,
    ): String {
        renderedTexts += text
        textOptions += options
        return text
    }

    override fun renderPanel(
        title: String,
        rows: List<Pair<String, String>>,
        options: ResolvedGlobalOptions,
    ): String {
        panelTitles += title
        keyValueRows += rows
        keyValueOptions += options
        return formatKeyValues(rows)
    }

    override fun renderResults(
        results: List<QueryResult>,
        options: ResolvedGlobalOptions,
    ): String {
        renderedResults += results
        resultOptions += options
        return renderTextResults(results)
    }

    override fun renderDiagnostics(
        diagnostics: List<InspectionDiagnostic>,
        options: ResolvedGlobalOptions,
    ): String {
        renderedDiagnostics += diagnostics
        diagnosticOptions += options
        return diagnostics.joinToString("\n") { diagnostic -> diagnosticSummaryLine(diagnostic) }
    }

    override fun <T> withProgress(
        message: String,
        options: ResolvedGlobalOptions,
        block: () -> T,
    ): T {
        progressMessages += message
        progressOptions += options
        progressRuns += 1
        return try {
            block()
        } finally {
            progressFinished += 1
        }
    }
}

@Suppress("LongParameterList")
internal fun testCli(
    argv: String,
    executor: InspectionExecutor = RecordingExecutor(),
    requestLoader: RequestLoader = noRequestLoader(),
    editorLauncher: EditorLauncher = RecordingEditorLauncher(),
    environment: CliEnvironment = EmptyCliEnvironment,
    presentation: CliPresentation = PlainCliPresentation,
    cacheDirectory: String? = null,
    cacheOperations: CacheOperations = DefaultCacheOperations(cacheDirectory),
    replInput: ReplInput? = null,
): CliktCommandTestResult {
    val preParsed = PreParsedPackageOptions()
    val args = preprocessArguments(CommandLineParser.tokenize(argv), preParsed)
    val command =
        CartoucheCli(
            executor = executor,
            requestLoader = requestLoader,
            editorLauncher = editorLauncher,
            environment = environment,
            version = "1.2.3",
            preParsed = preParsed,
            presentation = presentation,
            cacheDirectory = cacheDirectory,
            cacheOperations = cacheOperations,
            replInput = replInput ?: LazyReplInput { platformReplInput() },
        )
    return command.testWithCartoucheExitCodes(args)
}

internal class ScriptedReplInput(
    private val reads: List<ReplRead>,
    override val interactive: Boolean = false,
) : ReplInput {
    private var index = 0

    override fun readLine(): ReplRead =
        if (index < reads.size) {
            reads[index++]
        } else {
            ReplRead.End
        }
}

internal fun scriptedReplInput(vararg lines: String): ReplInput = ScriptedReplInput(lines.map(ReplRead::Line))

internal fun interactiveReplInput(vararg lines: String): ReplInput = ScriptedReplInput(lines.map(ReplRead::Line), true)

internal fun CliktCommand.testWithCartoucheExitCodes(arguments: List<String>): CliktCommandTestResult =
    test(arguments) { parsedArguments ->
        try {
            parse(parsedArguments)
        } catch (usage: UsageError) {
            throw usageErrorResult(usage)
        } catch (help: PrintHelpMessage) {
            throw helpErrorResult(help)
        }
    }

private fun CliktCommand.usageErrorResult(usage: UsageError): CliktError {
    echo(getFormattedHelp(usage), err = true)
    return ProgramResult(ExitCode.USAGE.code)
}

private fun CliktCommand.helpErrorResult(help: PrintHelpMessage): CliktError =
    if (help.error) {
        echo(getFormattedHelp(help), err = true)
        ProgramResult(ExitCode.USAGE.code)
    } else {
        help
    }

internal fun defaultCapabilities(): BackendCapabilities =
    BackendCapabilities(
        backendName = "texdef",
        backendVersion = "1.10",
        available = true,
        formats = setOf(TeXFormat.PLAIN, TeXFormat.LATEX),
        engines = setOf(TeXEngine.PDF, TeXEngine.LUA, TeXEngine.XE),
        queries = QueryKind.entries.toSet(),
        features = setOf(BackendFeature.SESSION_CATALOG, BackendFeature.TEMPORARY_DIRECTORY),
    )

private fun noRequestLoader(): RequestLoader =
    RequestLoader {
        throw CliFailureException(ExitCode.MISSING_ASSET, "No request loader.")
    }

internal fun successfulResult(query: Query<*>): QueryResult =
    when (query) {
        is Query.Meaning -> QueryResult.Meaning(query, "meaning")
        is Query.Value -> QueryResult.Value(query, "value")
        is Query.Origin -> QueryResult.Origin(query, definitionOrigin())
        is Query.Source -> QueryResult.Source(query, sourceExcerpt())
        is Query.Inspect -> successfulInspect(query)
        is Query.EnvironmentEndpoints -> successfulEnvironment(query)
        is Query.PGFKey -> successfulPgfKey(query)
        is Query.DefinitionCatalog -> successfulCatalog(query)
        is Query.ComponentMetadata -> successfulMetadata(query)
    }

private fun successfulInspect(query: Query.Inspect): QueryResult.Inspect =
    QueryResult.Inspect(
        query = query,
        meaning = FactResult.Success("meaning"),
        value = FactResult.Success("value"),
        origin = FactResult.Success(definitionOrigin()),
        source = FactResult.Success(sourceExcerpt()),
    )

private fun successfulEnvironment(query: Query.EnvironmentEndpoints): QueryResult.EnvironmentEndpoints =
    QueryResult.EnvironmentEndpoints(
        query = query,
        begin = endpoint(ControlSequence("begin${query.environmentName}")),
        end = endpoint(ControlSequence("end${query.environmentName}")),
    )

private fun successfulPgfKey(query: Query.PGFKey): QueryResult.PGFKey =
    QueryResult.PGFKey(
        query = query,
        handler = ControlSequence("handler"),
        meaning = FactResult.Success("meaning"),
        origin = FactResult.Success(definitionOrigin()),
        source = FactResult.Success(sourceExcerpt()),
    )

private fun successfulCatalog(query: Query.DefinitionCatalog): QueryResult.DefinitionCatalog =
    QueryResult.DefinitionCatalog(
        query = query,
        files =
            listOf(
                QueryResult.DefinitionFile(
                    origin = definitionOrigin(),
                    definitions =
                        listOf(
                            QueryResult.DefinitionEntry(
                                controlSequence = ControlSequence("defined"),
                                meaning = "meaning",
                                source = sourceExcerpt(),
                            ),
                        ),
                ),
            ),
    )

private fun successfulMetadata(query: Query.ComponentMetadata): QueryResult.ComponentMetadata =
    QueryResult.ComponentMetadata(
        query = query,
        version = "1.0",
        date = "2026-01-01",
        description = "description",
        file = definitionOrigin(),
    )

private fun endpoint(controlSequence: ControlSequence): QueryResult.EnvironmentEndpoint =
    QueryResult.EnvironmentEndpoint(
        controlSequence = controlSequence,
        meaning = FactResult.Success("meaning"),
        origin = FactResult.Success(definitionOrigin()),
        source = FactResult.Success(sourceExcerpt()),
    )

internal fun definitionOrigin(): DefinitionOrigin =
    DefinitionOrigin(
        fileName = "definitions.tex",
        path = "/tmp/definitions.tex",
    )

internal fun sourceExcerpt(): SourceExcerpt =
    SourceExcerpt(
        text = "\\def\\defined{}",
        location = SourceLocation("/tmp/definitions.tex", 7),
    )

internal fun failureResult(
    query: Query<*>,
    kind: InspectionFailureKind = InspectionFailureKind.NOT_FOUND,
    message: String = "absent",
    exitCode: Int? = null,
): QueryResult.Failure =
    QueryResult.Failure(
        query = query,
        diagnostic = InspectionDiagnostic(kind, message, exitCode),
    )

internal fun queryDescription(query: Query<*>): String =
    when (query) {
        is Query.Inspect -> "inspect:${query.controlSequence.name}"
        is Query.Meaning -> "meaning:${query.controlSequence.name}"
        is Query.Value -> "value:${query.controlSequence.name}"
        is Query.Origin -> "origin:${query.controlSequence.name}"
        is Query.Source -> "source:${query.controlSequence.name}"
        is Query.EnvironmentEndpoints -> "environment:${query.environmentName}"
        is Query.PGFKey -> "pgf:${query.path}:${query.mode.name}"
        is Query.DefinitionCatalog -> "definitions:${query.scope.name}:${query.visibility.name}:${query.detail.name}"
        is Query.ComponentMetadata -> "metadata:${query.componentKind.name}:${query.name}"
    }

internal fun CliktCommandTestResult.requireStatus(expected: Int): CliktCommandTestResult =
    also { result ->
        kotlin.test.assertEquals(expected, result.statusCode, "stdout=${result.stdout}\nstderr=${result.stderr}")
    }

internal fun sessionSummary(session: InspectionSession): String =
    listOf(
        session.target.toString(),
        session.documentClass?.let { "${it.name}:${it.options}" } ?: "",
        session.dependencies.joinToString(","),
        session.contexts.joinToString(","),
        session.texOptions.joinToString(","),
        session.temporaryDirectory ?: "",
    ).joinToString("|")
