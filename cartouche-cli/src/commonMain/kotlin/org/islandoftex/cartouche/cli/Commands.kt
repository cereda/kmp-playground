// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cli

import com.github.ajalt.clikt.completion.CompletionCommand
import com.github.ajalt.clikt.core.CliktCommand
import com.github.ajalt.clikt.core.CliktError
import com.github.ajalt.clikt.core.Context
import com.github.ajalt.clikt.core.ProgramResult
import com.github.ajalt.clikt.core.subcommands
import com.github.ajalt.clikt.parameters.arguments.argument
import com.github.ajalt.clikt.parameters.arguments.multiple
import com.github.ajalt.clikt.parameters.groups.provideDelegate
import com.github.ajalt.clikt.parameters.options.counted
import com.github.ajalt.clikt.parameters.options.multiple
import com.github.ajalt.clikt.parameters.options.option
import com.github.ajalt.clikt.parameters.options.versionOption
import com.github.ajalt.clikt.parsers.CommandLineParser
import org.islandoftex.cartouche.ComponentKind
import org.islandoftex.cartouche.ControlSequence
import org.islandoftex.cartouche.DefinitionCatalogDetail
import org.islandoftex.cartouche.DefinitionCatalogScope
import org.islandoftex.cartouche.DefinitionVisibility
import org.islandoftex.cartouche.PGFKeyMode
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.QueryResult
import org.islandoftex.cartouche.TeXFormat
import org.islandoftex.cartouche.TeXTarget

@Suppress("LongParameterList")
internal class CartoucheCli(
    private val executor: InspectionExecutor = LazyInspectionExecutor { FacadeInspectionExecutor() },
    private val requestLoader: RequestLoader =
        RequestLoader {
            throw CliFailureException(ExitCode.MISSING_ASSET, "Request documents are unavailable.")
        },
    private val editorLauncher: EditorLauncher = NoOpEditorLauncher,
    private val environment: CliEnvironment = EmptyCliEnvironment,
    version: String = "development",
    internal val preParsed: PreParsedPackageOptions = PreParsedPackageOptions(),
    internal val presentation: CliPresentation = PlainCliPresentation,
    cacheDirectory: String? = null,
    cacheDirectoryProvider: (() -> String?)? = null,
    cacheOperations: CacheOperations? = null,
    internal val replInput: ReplInput = LazyReplInput { platformReplInput() },
    internal val insideRepl: Boolean = false,
) : CliktCommand("cartouche") {
    private val explicitCacheDirectory: String? = cacheDirectory
    private val cacheProvider: (() -> String?)? = cacheDirectoryProvider
    private val cacheOperationsOverride: CacheOperations? = cacheOperations
    internal val cacheDirectory: String? by lazy(LazyThreadSafetyMode.NONE) {
        cacheProvider?.invoke() ?: explicitCacheDirectory
    }
    internal val cacheOperations: CacheOperations by lazy(LazyThreadSafetyMode.NONE) {
        cacheOperationsOverride ?: DefaultCacheOperations(this.cacheDirectory)
    }
    internal val cliVersion: String = version
    internal val globalOptions by CliGlobalOptions()

    init {
        versionOption(version, message = { it })
        subcommands(
            InspectCommand(root = this, executor = executor, preParsed = preParsed),
            MeaningCommand(root = this, executor = executor, preParsed = preParsed),
            ValueCommand(root = this, executor = executor, preParsed = preParsed),
            OriginCommand(root = this, executor = executor, preParsed = preParsed),
            SourceCommand(root = this, executor = executor, preParsed = preParsed),
            DefinitionsCommand(root = this, executor = executor, preParsed = preParsed),
            ComponentsCommand(root = this, executor = executor, preParsed = preParsed),
            EnvironmentCommand(root = this, executor = executor, preParsed = preParsed),
            PgfCommand(root = this, executor = executor, preParsed = preParsed),
            MetadataCommand(root = this, executor = executor, preParsed = preParsed),
            RequestCommand(
                root = this,
                executor = executor,
                requestLoader = requestLoader,
            ),
            CapabilitiesCommand(root = this, executor = executor),
            CacheCommand(root = this, executor = executor),
            VersionCommand(root = this, executor = executor),
            ReplCommand(root = this, executor = executor),
            EditCommand(
                root = this,
                executor = executor,
                preParsed = preParsed,
                editorLauncher = editorLauncher,
                environment = environment,
            ),
            CompletionCommand(
                name = "completion",
                help = "Generates a shell completion script for bash, zsh, or fish.",
            ),
        )
    }

    override fun help(context: Context): String = "Inspects TeX definitions through Cartouche's unified query API."

    override fun run() {
        // Subcommands perform the inspection work.
    }

    internal fun createLineCommand(preParsed: PreParsedPackageOptions): CartoucheCli =
        CartoucheCli(
            executor = executor,
            requestLoader = requestLoader,
            editorLauncher = editorLauncher,
            environment = environment,
            version = cliVersion,
            preParsed = preParsed,
            presentation = presentation,
            cacheDirectory = explicitCacheDirectory,
            cacheDirectoryProvider = cacheProvider,
            cacheOperations = cacheOperationsOverride,
            replInput = replInput,
            insideRepl = true,
        )
}

internal abstract class CartoucheCommand(
    name: String,
    protected val root: CartoucheCli,
    protected val executor: InspectionExecutor,
    private val commandHelp: String,
) : CliktCommand(name) {
    protected val globalOptions by CliGlobalOptions()
    protected val presentation: CliPresentation
        get() = root.presentation

    override fun help(context: Context): String = commandHelp

    final override fun run() {
        try {
            executeCommand()
        } catch (failure: CliFailureException) {
            fail(failure)
        }
    }

    protected abstract fun executeCommand()

    protected fun resolveGlobals(): ResolvedGlobalOptions = globalOptions.resolve(root.globalOptions)

    protected fun runRequests(
        requests: List<InspectionRequest>,
        globals: ResolvedGlobalOptions,
        transformResult: (QueryResult) -> QueryResult = { result -> result },
    ) {
        requests.forEach(::validateBackendTargetCompatibility)
        requests.forEach { request -> executor.ensureAvailable(request.backend) }
        val queryCount = requests.sumOf { request -> request.queries.size }
        val reports =
            presentation.withProgress(progressMessage(queryCount, requests.size), globals) {
                executor.executeAll(requests, globals.jobs)
            }
        val transformedReports =
            reports.map { report ->
                report.copy(results = report.results.map(transformResult))
            }
        val plans =
            requests.zip(transformedReports).map { (request, report) ->
                ExecutedPlan(request, report)
            }
        val exitCode = exitCodeFor(plans)
        val rendered =
            if (globals.output == OutputFormat.JSON) {
                presentation.renderText(renderOutput(plans, OutputFormat.JSON, exitCode), globals)
            } else {
                presentation.renderResults(plans.flatMap { plan -> plan.report.results }, globals)
            }
        if (rendered.isNotEmpty()) {
            echo(rendered)
        }
        if (exitCode != ExitCode.SUCCESS &&
            globals.output == OutputFormat.TEXT &&
            presentation.separatesDiagnostics(globals)
        ) {
            val diagnostics = plans.flatMap { plan -> plan.report.diagnostics }
            val renderedDiagnostics = presentation.renderDiagnostics(diagnostics, globals)
            if (renderedDiagnostics.isNotEmpty()) {
                echo(renderedDiagnostics, err = true)
            }
        }
        if (exitCode != ExitCode.SUCCESS) {
            throw ProgramResult(exitCode.code)
        }
    }

    protected fun progressMessage(
        queryCount: Int,
        planCount: Int = 1,
    ): String {
        val queryLabel = if (queryCount == 1) "1 query" else "$queryCount queries"
        val planLabel = if (planCount > 1) " ($planCount plans)" else ""
        return "Inspecting $queryLabel$planLabel..."
    }

    protected fun fail(failure: CliFailureException): Nothing {
        echo(failure.message, err = true)
        throw ProgramResult(failure.exitCode.code)
    }

    protected fun rejectInspectionSessionOptions() {
        if (root.preParsed.events.isNotEmpty()) {
            usageError("Inspection session options are not valid for this command.")
        }
    }
}

internal abstract class InspectionCommand(
    name: String,
    root: CartoucheCli,
    executor: InspectionExecutor,
    commandHelp: String,
    preParsed: PreParsedPackageOptions,
) : CartoucheCommand(name, root, executor, commandHelp) {
    private val sessionOptions by SessionOptions(preParsed)

    protected abstract fun buildQueries(): List<Query<*>>

    protected open fun transformResult(result: QueryResult): QueryResult = result

    final override fun executeCommand() {
        val globals = resolveGlobals()
        val session = sessionOptions.toSession()
        val queries =
            try {
                buildQueries()
            } catch (invalid: IllegalArgumentException) {
                usageError(invalid.message ?: "The inspection query is invalid.")
            }
        val request =
            try {
                InspectionRequest(globals.backend, session, queries)
            } catch (invalid: IllegalArgumentException) {
                usageError(invalid.message ?: "The inspection request is invalid.")
            }
        runRequests(listOf(request), globals) { result -> transformResult(result) }
    }
}

internal abstract class MultiNameInspectionCommand(
    name: String,
    root: CartoucheCli,
    executor: InspectionExecutor,
    commandHelp: String,
    preParsed: PreParsedPackageOptions,
) : InspectionCommand(name, root, executor, commandHelp, preParsed) {
    protected val names by argument("NAME", help = "One or more names.").multiple(required = true)

    final override fun buildQueries(): List<Query<*>> = names.map(::buildQuery)

    protected abstract fun buildQuery(name: String): Query<*>
}

internal class InspectCommand(
    root: CartoucheCli,
    executor: InspectionExecutor,
    preParsed: PreParsedPackageOptions,
) : MultiNameInspectionCommand(
        name = "inspect",
        root = root,
        executor = executor,
        commandHelp = "Shows all applicable facts about one or more control sequences.",
        preParsed = preParsed,
    ) {
    override fun buildQuery(name: String): Query<*> = Query.Inspect(ControlSequence(name))
}

internal class MeaningCommand(
    root: CartoucheCli,
    executor: InspectionExecutor,
    preParsed: PreParsedPackageOptions,
) : MultiNameInspectionCommand(
        name = "meaning",
        root = root,
        executor = executor,
        commandHelp = "Shows the meaning of one or more control sequences.",
        preParsed = preParsed,
    ) {
    override fun buildQuery(name: String): Query<*> = Query.Meaning(ControlSequence(name))
}

internal class ValueCommand(
    root: CartoucheCli,
    executor: InspectionExecutor,
    preParsed: PreParsedPackageOptions,
) : MultiNameInspectionCommand(
        name = "value",
        root = root,
        executor = executor,
        commandHelp = "Shows the value of one or more control sequences.",
        preParsed = preParsed,
    ) {
    override fun buildQuery(name: String): Query<*> = Query.Value(ControlSequence(name))
}

internal class OriginCommand(
    root: CartoucheCli,
    executor: InspectionExecutor,
    preParsed: PreParsedPackageOptions,
) : MultiNameInspectionCommand(
        name = "origin",
        root = root,
        executor = executor,
        commandHelp = "Shows the file where one or more control sequences were first defined.",
        preParsed = preParsed,
    ) {
    override fun buildQuery(name: String): Query<*> = Query.Origin(ControlSequence(name))
}

internal class SourceCommand(
    root: CartoucheCli,
    executor: InspectionExecutor,
    preParsed: PreParsedPackageOptions,
) : MultiNameInspectionCommand(
        name = "source",
        root = root,
        executor = executor,
        commandHelp = "Shows the source excerpt defining one or more control sequences.",
        preParsed = preParsed,
    ) {
    override fun buildQuery(name: String): Query<*> = Query.Source(ControlSequence(name))
}

internal class DefinitionsCommand(
    root: CartoucheCli,
    executor: InspectionExecutor,
    preParsed: PreParsedPackageOptions,
) : InspectionCommand(
        name = "definitions",
        root = root,
        executor = executor,
        commandHelp = "Shows a catalog of definitions.",
        preParsed = preParsed,
    ) {
    private val scopeValues by option(
        "--scope",
        help = "Selects selected components or the whole session.",
        metavar = "SCOPE",
    ).multiple(default = listOf("selected-components"))

    private val visibilityValues by option(
        "--visibility",
        help = "Selects user-level or complete visibility.",
        metavar = "LEVEL",
    ).multiple(default = listOf("user"))

    private val detailValues by option(
        "--detail",
        help = "Selects names, meanings, or full definition details.",
        metavar = "DETAIL",
    ).multiple(default = listOf("meanings"))

    private val ignoredCommands by option(
        "--ignore-command",
        help = "Omits one exact control sequence from the catalog.",
        metavar = "NAME",
    ).multiple()

    private val ignoredPatterns by option(
        "--ignore-pattern",
        help = "Omits control sequences matching one regular expression.",
        metavar = "REGEX",
    ).multiple()

    private val searchValues by option(
        "--search",
        help = "Keeps definitions whose canonical names match the search pattern.",
        metavar = "PATTERN",
    ).multiple()

    private val searchModeValues by option(
        "--search-mode",
        help = "Selects literal or regular-expression search matching.",
        metavar = "MODE",
    ).multiple()

    private var searchFilter: ((String) -> Boolean)? = null

    override fun buildQueries(): List<Query<*>> {
        val scope =
            scopeValues.singleChoice(
                "--scope",
                mapOf(
                    "selected-components" to DefinitionCatalogScope.SELECTED_COMPONENTS,
                    "session" to DefinitionCatalogScope.SESSION,
                ),
            )
        val visibility =
            visibilityValues.singleChoice(
                "--visibility",
                mapOf(
                    "user" to DefinitionVisibility.USER_LEVEL,
                    "complete" to DefinitionVisibility.COMPLETE,
                ),
            )
        val detail =
            detailValues.singleChoice(
                "--detail",
                mapOf(
                    "names" to DefinitionCatalogDetail.NAMES,
                    "meanings" to DefinitionCatalogDetail.MEANINGS,
                    "full" to DefinitionCatalogDetail.FULL,
                ),
            )
        configureSearch()
        return listOf(
            Query.DefinitionCatalog(
                scope = scope,
                visibility = visibility,
                detail = detail,
                ignoredCommands = ignoredCommands.map { ControlSequence(it) }.toSet(),
                ignoredPatterns = ignoredPatterns,
            ),
        )
    }

    override fun transformResult(result: QueryResult): QueryResult {
        val filter = searchFilter
        if (filter == null || result !is QueryResult.DefinitionCatalog) {
            return result
        }
        val files =
            result.files.mapNotNull { file ->
                val definitions =
                    file.definitions.filter { entry -> filter(entry.controlSequence.name) }
                if (definitions.isEmpty()) {
                    null
                } else {
                    QueryResult.DefinitionFile(file.origin, definitions)
                }
            }
        return QueryResult.DefinitionCatalog(result.query, files)
    }

    private fun configureSearch() {
        val pattern = searchValues.singleOptionOrNull("--search")
        val modeValues = searchModeValues.toList()
        if (pattern == null && modeValues.isNotEmpty()) {
            usageError("The --search-mode option requires --search.")
        }
        val mode =
            if (modeValues.isEmpty()) {
                "literal"
            } else {
                modeValues.singleChoice(
                    "--search-mode",
                    mapOf("literal" to "literal", "regex" to "regex"),
                )
            }
        searchFilter =
            pattern?.let { value ->
                searchMatcher(value, mode)
            }
    }

    private fun searchMatcher(
        pattern: String,
        mode: String,
    ): (String) -> Boolean {
        when (mode) {
            "literal" -> {
                return { name -> name.contains(pattern, ignoreCase = true) }
            }

            "regex" -> {
                val regex =
                    try {
                        Regex(pattern)
                    } catch (failure: IllegalArgumentException) {
                        usageError(
                            "Invalid regular expression for --search: '$pattern'. " +
                                (failure.message ?: "Invalid pattern."),
                        )
                    }
                return { name -> regex.containsMatchIn(name) }
            }

            else -> {
                error("Unreachable search mode: $mode")
            }
        }
    }
}

internal class ComponentsCommand(
    root: CartoucheCli,
    executor: InspectionExecutor,
    preParsed: PreParsedPackageOptions,
) : CartoucheCommand(
        name = "components",
        root = root,
        executor = executor,
        commandHelp = "Reports the declared target and component selections of an inspection session.",
    ) {
    private val sessionOptions by SessionOptions(preParsed, componentOnly = true)

    override fun executeCommand() {
        val globals = resolveGlobals()
        val session = sessionOptions.toComponentSession()
        val rendered =
            when (globals.output) {
                OutputFormat.TEXT -> {
                    presentation.renderPanel(
                        "Components",
                        componentsTextRows(session),
                        globals,
                    )
                }

                OutputFormat.JSON -> {
                    renderComponentsJson(session)
                }
            }
        echo(rendered)
    }
}

internal class ReplCommand(
    root: CartoucheCli,
    executor: InspectionExecutor,
) : CartoucheCommand(
        name = "repl",
        root = root,
        executor = executor,
        commandHelp = "Reads and executes Cartouche commands line by line.",
    ) {
    override val hiddenFromHelp: Boolean
        get() = root.insideRepl

    override fun executeCommand() {
        rejectInspectionSessionOptions()
        if (root.insideRepl) {
            usageError("The repl command cannot be invoked inside a repl.")
        }
        if (globalOptions.hasExplicitOptions() || root.globalOptions.hasExplicitOptions()) {
            usageError("The repl command does not accept invocation-level options.")
        }
        val input = root.replInput
        val interactive = input.interactive
        val outcome =
            ReplSession(
                input = input,
                executeLine = ::executeReplLine,
                banner =
                    if (interactive) {
                        {
                            echo("Cartouche REPL. Enter commands without the `cartouche` prefix.")
                            echo("Type `help` for commands, or `exit`/`quit` to leave.")
                            echo("")
                        }
                    } else {
                        null
                    },
                prompt =
                    if (interactive) {
                        { echo(REPL_PROMPT_TEXT, trailingNewline = false) }
                    } else {
                        null
                    },
                promptText = REPL_PROMPT_TEXT,
            ).run()
        when (outcome) {
            is ReplOutcome.Fatal -> {
                fail(CliFailureException(ExitCode.USAGE, outcome.message))
            }

            is ReplOutcome.Completed -> {
                if (outcome.exitCode != ExitCode.SUCCESS.code) {
                    throw ProgramResult(outcome.exitCode)
                }
            }
        }
    }

    private fun executeReplLine(line: String): Int {
        val rawTokens =
            try {
                CommandLineParser.tokenize(line)
            } catch (failure: CliktError) {
                val message = failure.message ?: "The repl line could not be parsed."
                echo(if (interactive) formatInteractiveMessage(message) else message, true)
                return ExitCode.USAGE.code
            }
        val tokens =
            if (interactive && rawTokens.firstOrNull()?.let { it in INTERACTIVE_HELP_ALIASES } == true) {
                when {
                    rawTokens.size == 1 -> {
                        listOf("--help")
                    }

                    rawTokens[1] in root.registeredSubcommandNames() -> {
                        rawTokens.drop(1) + "--help"
                    }

                    else -> {
                        rawTokens.drop(1)
                    }
                }
            } else {
                rawTokens
            }
        val preParsed = PreParsedPackageOptions()
        val remaining = preprocessArguments(tokens, preParsed)
        val lineCommand = root.createLineCommand(preParsed)
        lineCommand.configureContext {
            echoMessage = { _, message, err, trailingNewline ->
                if (message != null) {
                    val text = message.toString()
                    val formatted = if (interactive) formatInteractiveMessage(text) else text
                    this@ReplCommand.echo(formatted, err, trailingNewline)
                }
            }
        }
        return if (interactive) {
            executeInteractiveCliCommand(lineCommand, remaining)
        } else {
            executeCliCommand(lineCommand, remaining)
        }
    }

    private val interactive: Boolean
        get() = root.replInput.interactive

    private fun formatInteractiveMessage(message: String): String {
        val lines = message.lines()
        val usageIndex =
            lines.indexOfFirst { line ->
                TerminalText.visibleText(line).startsWith("Usage: cartouche ")
            }
        if (usageIndex < 0) {
            return message
        }
        val start = "Usage: ".length
        val end = start + "cartouche ".length
        return lines
            .mapIndexed { index, line ->
                if (index == usageIndex) {
                    TerminalText.removeVisibleRange(line, start, end)
                } else {
                    line
                }
            }.joinToString("\n")
    }

    private companion object {
        val INTERACTIVE_HELP_ALIASES: Set<String> = setOf("help", "?")
    }
}

internal class EnvironmentCommand(
    root: CartoucheCli,
    executor: InspectionExecutor,
    preParsed: PreParsedPackageOptions,
) : InspectionCommand(
        name = "environment",
        root = root,
        executor = executor,
        commandHelp = "Shows the begin and end endpoints of an environment.",
        preParsed = preParsed,
    ) {
    private val environmentName by argument("NAME")

    override fun buildQueries(): List<Query<*>> = listOf(Query.EnvironmentEndpoints(environmentName))
}

internal class PgfCommand(
    root: CartoucheCli,
    executor: InspectionExecutor,
    preParsed: PreParsedPackageOptions,
) : CliktCommand("pgf") {
    init {
        subcommands(PgfResolveCommand(root = root, executor = executor, preParsed = preParsed))
    }

    override fun help(context: Context): String = "Resolves PGF key paths."

    override fun run() {
        // The resolve subcommand performs the work.
    }
}

internal class PgfResolveCommand(
    root: CartoucheCli,
    executor: InspectionExecutor,
    preParsed: PreParsedPackageOptions,
) : InspectionCommand(
        name = "resolve",
        root = root,
        executor = executor,
        commandHelp = "Resolves a PGF key path to its handler.",
        preParsed = preParsed,
    ) {
    private val path by argument("PATH")

    private val modeValues by option(
        "--mode",
        help = "Selects common or exact handler resolution.",
        metavar = "MODE",
    ).multiple(default = listOf("common"))

    override fun buildQueries(): List<Query<*>> {
        val mode =
            modeValues.singleChoice(
                "--mode",
                mapOf(
                    "common" to PGFKeyMode.COMMON,
                    "exact" to PGFKeyMode.EXACT,
                ),
            )
        return listOf(Query.PGFKey(path, mode))
    }
}

internal class MetadataCommand(
    root: CartoucheCli,
    executor: InspectionExecutor,
    preParsed: PreParsedPackageOptions,
) : CliktCommand("metadata") {
    init {
        subcommands(
            MetadataPackageCommand(root = root, executor = executor, preParsed = preParsed),
            MetadataClassCommand(root = root, executor = executor, preParsed = preParsed),
            MetadataProductCommand(root = root, executor = executor, preParsed = preParsed),
            MetadataComponentCommand(root = root, executor = executor, preParsed = preParsed),
        )
    }

    override fun help(context: Context): String = "Inspects package, class, product, or component metadata."

    override fun run() {
        // The package and class subcommands perform the work.
    }
}

internal class MetadataPackageCommand(
    root: CartoucheCli,
    executor: InspectionExecutor,
    preParsed: PreParsedPackageOptions,
) : MultiNameInspectionCommand(
        name = "package",
        root = root,
        executor = executor,
        commandHelp = "Shows metadata for one or more LaTeX packages.",
        preParsed = preParsed,
    ) {
    override fun buildQuery(name: String): Query<*> = Query.ComponentMetadata(name, ComponentKind.PACKAGE)
}

internal class MetadataClassCommand(
    root: CartoucheCli,
    executor: InspectionExecutor,
    preParsed: PreParsedPackageOptions,
) : MultiNameInspectionCommand(
        name = "class",
        root = root,
        executor = executor,
        commandHelp = "Shows metadata for one or more LaTeX document classes.",
        preParsed = preParsed,
    ) {
    override fun buildQuery(name: String): Query<*> = Query.ComponentMetadata(name, ComponentKind.CLASS)
}

internal class MetadataProductCommand(
    root: CartoucheCli,
    executor: InspectionExecutor,
    preParsed: PreParsedPackageOptions,
) : MultiNameInspectionCommand(
        name = "product",
        root = root,
        executor = executor,
        commandHelp = "Shows metadata for one or more ConTeXt products.",
        preParsed = preParsed,
    ) {
    override fun buildQuery(name: String): Query<*> = Query.ComponentMetadata(name, ComponentKind.PRODUCT)
}

internal class MetadataComponentCommand(
    root: CartoucheCli,
    executor: InspectionExecutor,
    preParsed: PreParsedPackageOptions,
) : MultiNameInspectionCommand(
        name = "component",
        root = root,
        executor = executor,
        commandHelp = "Shows metadata for one or more ConTeXt components.",
        preParsed = preParsed,
    ) {
    override fun buildQuery(name: String): Query<*> = Query.ComponentMetadata(name, ComponentKind.COMPONENT)
}

internal class RequestCommand(
    root: CartoucheCli,
    executor: InspectionExecutor,
    private val requestLoader: RequestLoader,
) : CartoucheCommand(
        name = "request",
        root = root,
        executor = executor,
        commandHelp = "Executes a versioned JSON request document.",
    ) {
    private val path by argument("FILE")

    override fun executeCommand() {
        rejectInspectionSessionOptions()
        if (path == "-" && root.insideRepl) {
            usageError("The request command cannot read standard input inside a repl.")
        }
        val globals = resolveGlobals()
        if (globalOptions.explicitBackend() != null || root.globalOptions.explicitBackend() != null) {
            usageError("The request document selects its backend per plan; do not pass --backend.")
        }
        val text =
            try {
                requestLoader.load(path)
            } catch (failure: CliFailureException) {
                fail(failure)
            }
        val requests =
            try {
                RequestDocumentCodec.decode(text)
            } catch (failure: MalformedRequestException) {
                fail(CliFailureException(ExitCode.USAGE, failure.message, failure))
            }
        runRequests(requests, globals)
    }
}

internal class CapabilitiesCommand(
    root: CartoucheCli,
    executor: InspectionExecutor,
) : CartoucheCommand(
        name = "capabilities",
        root = root,
        executor = executor,
        commandHelp = "Reports the selected backend's capabilities.",
    ) {
    override fun executeCommand() {
        rejectInspectionSessionOptions()
        val globals = resolveGlobals()
        val capabilities = executor.capabilities(globals.backend)
        val rendered =
            when (globals.output) {
                OutputFormat.TEXT -> {
                    presentation.renderPanel("Capabilities", capabilitiesTextRows(capabilities), globals)
                }

                OutputFormat.JSON -> {
                    renderCapabilitiesJson(capabilities)
                }
            }
        echo(rendered)
    }
}

internal class CacheCommand(
    root: CartoucheCli,
    executor: InspectionExecutor,
) : CliktCommand("cache") {
    init {
        subcommands(
            CacheStatusCommand(root = root, executor = executor),
            CacheClearCommand(root = root, executor = executor),
            CachePruneCommand(root = root, executor = executor),
        )
    }

    override fun help(context: Context): String = "Inspects, clears, or prunes the persistent inspection cache."

    override fun run() {
        // The cache subcommands perform the work.
    }
}

internal class CacheStatusCommand(
    root: CartoucheCli,
    executor: InspectionExecutor,
) : CartoucheCommand(
        name = "status",
        root = root,
        executor = executor,
        commandHelp = "Shows the persistent cache location and size.",
    ) {
    override fun executeCommand() {
        rejectInspectionSessionOptions()
        val globals = resolveGlobals()
        val status =
            presentation.withProgress("Reading cache...", globals) {
                root.cacheOperations.status()
            }
        val rendered =
            when (globals.output) {
                OutputFormat.TEXT -> {
                    presentation.renderPanel("Cache", cacheStatusTextRows(status), globals)
                }

                OutputFormat.JSON -> {
                    renderCacheStatusJson(status)
                }
            }
        echo(rendered)
    }
}

internal class CacheClearCommand(
    root: CartoucheCli,
    executor: InspectionExecutor,
) : CartoucheCommand(
        name = "clear",
        root = root,
        executor = executor,
        commandHelp = "Removes every persistent cache entry.",
    ) {
    override fun executeCommand() {
        rejectInspectionSessionOptions()
        val globals = resolveGlobals()
        val (status, cleared) =
            presentation.withProgress("Clearing cache...", globals) {
                val status = root.cacheOperations.status()
                status to root.cacheOperations.clear()
            }
        val rendered =
            when (globals.output) {
                OutputFormat.TEXT -> {
                    presentation.renderPanel(
                        "Cache",
                        cacheActionResultTextRows(status, "cleared", cleared),
                        globals,
                    )
                }

                OutputFormat.JSON -> {
                    renderCacheActionJson("clear", status, "cleared", cleared)
                }
            }
        echo(rendered)
    }
}

internal class CachePruneCommand(
    root: CartoucheCli,
    executor: InspectionExecutor,
) : CartoucheCommand(
        name = "prune",
        root = root,
        executor = executor,
        commandHelp = "Removes stale or invalid persistent cache entries.",
    ) {
    override fun executeCommand() {
        rejectInspectionSessionOptions()
        val globals = resolveGlobals()
        val (status, pruned) =
            presentation.withProgress("Pruning cache...", globals) {
                val status = root.cacheOperations.status()
                status to root.cacheOperations.prune()
            }
        val rendered =
            when (globals.output) {
                OutputFormat.TEXT -> {
                    presentation.renderPanel(
                        "Cache",
                        cacheActionResultTextRows(status, "pruned", pruned),
                        globals,
                    )
                }

                OutputFormat.JSON -> {
                    renderCacheActionJson("prune", status, "pruned", pruned)
                }
            }
        echo(rendered)
    }
}

internal class VersionCommand(
    root: CartoucheCli,
    executor: InspectionExecutor,
) : CartoucheCommand(
        name = "version",
        root = root,
        executor = executor,
        commandHelp = "Reports CLI, backend, target, and engine versions.",
    ) {
    private val targetValues by option(
        "--target",
        help = "Selects plain TeX, LaTeX, or ConTeXt.",
        metavar = "FORMAT",
    ).multiple(default = listOf("plain"))

    private val engineValues by option(
        "--engine",
        help = "Selects the TeX engine.",
        metavar = "ENGINE",
    ).multiple(default = listOf("pdf"))

    private val developmentCount by option(
        "--development",
        help = "Selects the LaTeX development format.",
    ).counted()

    override fun executeCommand() {
        rejectInspectionSessionOptions()
        val globals = resolveGlobals()
        val targetFormat = targetValues.singleTargetFormat()
        val engine = engineValues.singleEngine()
        if (developmentCount > 1) {
            usageError("The --development option may be specified only once.")
        }
        if (developmentCount == 1 && targetFormat != TeXFormat.LATEX) {
            usageError("The development format is available only for LaTeX targets.")
        }
        val target = buildTeXTarget(targetFormat, engine, developmentCount == 1)
        val capabilities = executor.capabilities(globals.backend)
        val rendered =
            when (globals.output) {
                OutputFormat.TEXT -> {
                    presentation.renderPanel(
                        "Version",
                        versionTextRows(root.cliVersion, target, capabilities),
                        globals,
                    )
                }

                OutputFormat.JSON -> {
                    renderVersionJson(root.cliVersion, target, capabilities)
                }
            }
        echo(rendered)
    }
}

internal class EditCommand(
    root: CartoucheCli,
    executor: InspectionExecutor,
    preParsed: PreParsedPackageOptions,
    private val editorLauncher: EditorLauncher,
    private val environment: CliEnvironment,
) : CartoucheCommand(
        name = "edit",
        root = root,
        executor = executor,
        commandHelp = "Opens the defining source of one or more control sequences in an editor.",
    ) {
    private val names by argument("NAME", help = "One or more names.").multiple(required = true)
    private val sessionOptions by SessionOptions(preParsed)

    private val editorValues by option(
        "--editor",
        help = "Selects the editor executable.",
        metavar = "EXECUTABLE",
    ).multiple()

    private val editorArguments by option(
        "--editor-argument",
        help = "Adds one ordered argument passed to the editor before the file path.",
        metavar = "ARGUMENT",
    ).multiple()

    override fun executeCommand() {
        val globals = resolveGlobals()
        val session = sessionOptions.toSession()
        if (session.target !is TeXTarget.SourceCapable) {
            usageError("The edit command requires a source-capable target (plain TeX, LaTeX, or ConTeXt).")
        }
        val editor =
            editorValues.singleOptionOrNull("--editor")
                ?: environment.variable("VISUAL")?.takeIf { it.isNotBlank() }
                ?: environment.variable("EDITOR")?.takeIf { it.isNotBlank() }
                ?: usageError("No editor is configured; use --editor or set VISUAL or EDITOR.")
        val queries =
            try {
                names.flatMap { name ->
                    val sequence = ControlSequence(name)
                    listOf(Query.Origin(sequence), Query.Source(sequence))
                }
            } catch (invalid: IllegalArgumentException) {
                usageError(invalid.message ?: "The edit request is invalid.")
            }
        val request =
            try {
                InspectionRequest(globals.backend, session, queries)
            } catch (invalid: IllegalArgumentException) {
                usageError(invalid.message ?: "The edit request is invalid.")
            }
        validateBackendTargetCompatibility(request)
        executor.ensureAvailable(request.backend)
        val report =
            presentation.withProgress(progressMessage(queries.size), globals) {
                executor.execute(request)
            }
        names.forEachIndexed { index, name ->
            val origin = report.results[index * 2] as? QueryResult.Origin
            val source = report.results[index * 2 + 1] as? QueryResult.Source
            val path = origin?.origin?.path ?: source?.excerpt?.location?.file
            if (path == null) {
                val failure =
                    listOfNotNull(
                        report.results[index * 2],
                        report.results[index * 2 + 1],
                    ).filterIsInstance<QueryResult.Failure>().firstOrNull()
                val diagnostic = failure?.diagnostic
                if (diagnostic != null) {
                    fail(CliFailureException(ExitCode.fromDiagnostics(listOf(diagnostic)), diagnostic.message))
                }
                fail(CliFailureException(ExitCode.SEMANTIC_FAILURE, "No source location was found for '$name'."))
            }
            val status = editorLauncher.launch(editor, editorArguments + path)
            if (status != 0) {
                fail(
                    CliFailureException(
                        ExitCode.TOOL_FAILURE,
                        "The editor '$editor' exited with status $status.",
                    ),
                )
            }
        }
    }
}
