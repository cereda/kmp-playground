// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.texdef

import org.islandoftex.cartouche.BackendCapabilities
import org.islandoftex.cartouche.ComponentKind
import org.islandoftex.cartouche.DefinitionOrigin
import org.islandoftex.cartouche.FactResult
import org.islandoftex.cartouche.InputDependency
import org.islandoftex.cartouche.InspectionDiagnostic
import org.islandoftex.cartouche.InspectionEvent
import org.islandoftex.cartouche.InspectionEventSink
import org.islandoftex.cartouche.InspectionFailureKind
import org.islandoftex.cartouche.InspectionSession
import org.islandoftex.cartouche.InvalidRequestException
import org.islandoftex.cartouche.PackageDependency
import org.islandoftex.cartouche.ProcessCommand
import org.islandoftex.cartouche.ProcessException
import org.islandoftex.cartouche.ProcessResult
import org.islandoftex.cartouche.ProcessRunner
import org.islandoftex.cartouche.ProcessUnavailableException
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.QueryKind
import org.islandoftex.cartouche.QueryResult
import org.islandoftex.cartouche.SourceExcerpt
import org.islandoftex.cartouche.TeXEngine
import org.islandoftex.cartouche.TeXFormat
import org.islandoftex.cartouche.TeXTarget
import org.islandoftex.cartouche.internal.TexdefCommandBuilder
import org.islandoftex.cartouche.internal.TexdefOutputParser
import org.islandoftex.cartouche.spi.InspectionBackend
import kotlin.time.Duration.Companion.seconds

/**
 * The transitional backend implemented by the external `texdef` tool.
 *
 * @property runner the process boundary used to invoke `texdef`.
 */
public class TexdefBackend(
    private val runner: ProcessRunner,
    private val eventSink: InspectionEventSink,
) : InspectionBackend {
    /**
     * Creates a transitional backend without structured lifecycle events.
     *
     * @param runner the process boundary used to invoke `texdef`.
     */
    public constructor(runner: ProcessRunner) : this(runner, NoOpTexdefEventSink)

    /** The backend's stable name. */
    override val name: String = "texdef"

    /**
     * Executes one query by invoking `texdef`.
     *
     * @param session the complete inspection session.
     * @param query the query to execute.
     * @return the typed query answer.
     * @throws InvalidRequestException when the query is incompatible with
     *   the selected target.
     * @throws ProcessUnavailableException when the command cannot be launched.
     * @throws ProcessException when the process boundary itself fails.
     */
    override fun execute(
        session: InspectionSession,
        query: Query<*>,
    ): QueryResult {
        session.validate(query)
        if (session.target is TeXTarget.Context) {
            throw InvalidRequestException(
                "The transitional texdef backend does not support ConTeXt targets. " +
                    "Use the first-party engine backend for ConTeXt.",
            )
        }
        unsupported(query, session)?.let { return it }
        return if (query is Query.Inspect) {
            executeInspect(session, query)
        } else {
            executeFacet(session, query)
        }
    }

    /**
     * Reports the version of the available `texdef` executable.
     *
     * @return the first non-blank version line reported by `texdef`.
     * @throws ProcessUnavailableException when the command cannot be launched.
     * @throws ProcessException when the process boundary itself fails.
     */
    override fun version(): String = versionText(versionResult)

    /**
     * Reports whether the configured `texdef` executable can be reached.
     *
     * @return `true` when the version command succeeds and reports a
     *   version; `false` when it exits unsuccessfully or reports no
     *   version.
     * @throws ProcessUnavailableException when the command cannot be launched.
     * @throws ProcessException when the process boundary itself fails.
     */
    override fun isAvailable(): Boolean {
        val result = versionResult
        return result.exitCode == 0 && versionText(result).isNotBlank()
    }

    /**
     * Reports the transitional backend's capabilities.
     *
     * @return the probed capabilities. A completed but unsuccessful version
     *   probe is represented by [BackendCapabilities.available] being
     *   `false`.
     * @throws ProcessUnavailableException when the version probe cannot be
     *   launched.
     * @throws ProcessException when the process boundary itself fails.
     */
    override fun capabilities(): BackendCapabilities {
        val result = versionResult
        val backendVersion = versionText(result)
        return BackendCapabilities(
            backendName = name,
            backendVersion = backendVersion.ifBlank { "unavailable" },
            available = result.exitCode == 0 && backendVersion.isNotBlank(),
            formats = setOf(TeXFormat.PLAIN, TeXFormat.LATEX),
            engines = setOf(TeXEngine.PDF, TeXEngine.LUA, TeXEngine.XE),
            queries =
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
            features = emptySet(),
        )
    }

    /**
     * Supplies best-effort resolved dependency and format paths for cache
     * invalidation using one batched Kpathsea lookup.
     *
     * @param session the complete inspection session.
     * @param query the query whose cached answer is being stored.
     * @return resolved host paths to stamp, or an empty list when unavailable.
     */
    override fun resolvedStampPaths(
        session: InspectionSession,
        query: Query<*>,
    ): List<String> {
        val names = stampCandidateNames(session, query)
        if (names.isEmpty()) {
            return emptyList()
        }
        return try {
            val result =
                runner.run(
                    ProcessCommand(
                        arguments = listOf("--format=tex", "--") + names,
                        executable = KPSETOOL,
                        timeout = RESOLVED_STAMP_TIMEOUT,
                    ),
                )
            result.standardOutput
                .split('\n')
                .map { line -> line.trimEnd('\r').trim() }
                .filter { line -> line.isNotEmpty() }
                .distinct()
        } catch (_: ProcessException) {
            emptyList()
        }
    }

    private fun stampCandidateNames(
        session: InspectionSession,
        query: Query<*>,
    ): List<String> =
        buildSet {
            if (session.target is TeXTarget.LaTeX) {
                add((session.documentClass?.name ?: "article") + ".cls")
            }
            session.dependencies.forEach { dependency ->
                when (dependency) {
                    is PackageDependency -> {
                        add("${dependency.name}.sty")
                    }

                    is InputDependency -> {
                        if (dependency.name.endsWith(".tex")) {
                            add(dependency.name)
                        } else {
                            add(dependency.name)
                            add("${dependency.name}.tex")
                        }
                    }

                    else -> {}
                }
            }
            when (query) {
                is Query.PGFKey -> {
                    add("pgfkeys.sty")
                }

                is Query.ComponentMetadata -> {
                    when (query.componentKind) {
                        ComponentKind.PACKAGE -> {
                            add("${query.name}.sty")
                        }

                        ComponentKind.CLASS -> {
                            add("${query.name}.cls")
                        }

                        else -> {}
                    }
                }

                else -> {}
            }
        }.toList()

    private fun executeFacet(
        session: InspectionSession,
        query: Query<*>,
    ): QueryResult {
        val command = TexdefCommandBuilder.build(session, query)
        val result = run(command)
        val parsed = TexdefOutputParser.parse(session, query, result)
        eventSink.emit(
            InspectionEvent.Protocol(
                phase = parsed.protocolPhase(),
            ),
        )
        return parsed
    }

    private fun executeInspect(
        session: InspectionSession,
        query: Query.Inspect,
    ): QueryResult {
        val meaning = inspectMeaning(session, query)
        val value = inspectValue(session, query)
        val origin = inspectOrigin(session, query)
        val source = inspectSource(session, query)
        return QueryResult.Inspect(
            query = query,
            meaning = meaning,
            value = value,
            origin = origin,
            source = source,
        )
    }

    private fun inspectMeaning(
        session: InspectionSession,
        query: Query.Inspect,
    ): FactResult<String> =
        when (
            val result =
                execute(
                    session,
                    Query.Meaning(query.controlSequence),
                )
        ) {
            is QueryResult.Meaning -> FactResult.Success(result.text)
            is QueryResult.Failure -> result.toFactResult()
            else -> malformedFact()
        }

    private fun inspectValue(
        session: InspectionSession,
        query: Query.Inspect,
    ): FactResult<String> =
        when (
            val result =
                execute(
                    session,
                    Query.Value(query.controlSequence),
                )
        ) {
            is QueryResult.Value -> {
                FactResult.Success(result.text)
            }

            is QueryResult.Failure -> {
                if (
                    result.diagnostic.kind == InspectionFailureKind.NOT_FOUND &&
                    result.diagnostic.message.contains(NO_VALUE_DIAGNOSTIC)
                ) {
                    FactResult.NotApplicable(NO_VALUE_APPLICABILITY_MESSAGE)
                } else {
                    result.toFactResult()
                }
            }

            else -> {
                malformedFact()
            }
        }

    private fun inspectOrigin(
        session: InspectionSession,
        query: Query.Inspect,
    ): FactResult<DefinitionOrigin> {
        if (session.target !is TeXTarget.LaTeX) {
            return FactResult.Unsupported(
                "Origin inspection is available only for LaTeX targets with the transitional texdef backend.",
            )
        }
        return when (
            val result =
                execute(
                    session,
                    Query.Origin(query.controlSequence),
                )
        ) {
            is QueryResult.Origin -> FactResult.Success(result.origin)
            is QueryResult.Failure -> result.toFactResult()
            else -> malformedFact()
        }
    }

    private fun inspectSource(
        session: InspectionSession,
        query: Query.Inspect,
    ): FactResult<SourceExcerpt> {
        if (session.target !is TeXTarget.LaTeX) {
            return FactResult.Unsupported(
                "Source inspection is available only for LaTeX targets with the transitional texdef backend.",
            )
        }
        return when (
            val result =
                execute(
                    session,
                    Query.Source(query.controlSequence),
                )
        ) {
            is QueryResult.Source -> FactResult.Success(result.excerpt)
            is QueryResult.Failure -> result.toFactResult()
            else -> malformedFact()
        }
    }

    private fun <T> QueryResult.Failure.toFactResult(): FactResult<T> =
        if (diagnostic.kind == InspectionFailureKind.UNSUPPORTED) {
            FactResult.Unsupported(diagnostic.message)
        } else {
            FactResult.Failure(diagnostic)
        }

    private fun <T> malformedFact(): FactResult<T> =
        FactResult.Failure(
            InspectionDiagnostic(
                kind = InspectionFailureKind.MALFORMED_OUTPUT,
                message = "texdef returned an unexpected answer shape.",
                exitCode = null,
            ),
        )

    private companion object {
        const val NO_VALUE_DIAGNOSTIC = "Given command sequence does not contain a value."
        const val NO_VALUE_APPLICABILITY_MESSAGE = "control sequence does not define a value."
        const val KPSETOOL = "kpsewhich"
        val RESOLVED_STAMP_TIMEOUT = 30.seconds
    }

    private fun unsupported(
        query: Query<*>,
        session: InspectionSession,
    ): QueryResult.Failure? {
        val message =
            when {
                session.target is TeXTarget.Plain &&
                    (query is Query.Origin || query is Query.Source) -> {
                    "The transitional texdef backend does not provide plain-TeX origin or " +
                        "source inspection. Use the first-party engine backend for that capability."
                }

                session.texOptions.size > 1 ||
                    session.texOptions.any { option -> option.any { it.isWhitespace() } } -> {
                    "The transitional texdef backend cannot preserve multiple exact TeX " +
                        "arguments or whitespace inside one argument. Use the first-party " +
                        "engine backend for that capability."
                }

                session.temporaryDirectory != null -> {
                    "The transitional texdef backend cannot place Cartouche's generated " +
                        "inspection files in the requested temporary directory. Use the " +
                        "first-party engine backend for that capability."
                }

                query is Query.DefinitionCatalog &&
                    session.target !is TeXTarget.LaTeX -> {
                    "The transitional texdef backend can list definitions only for LaTeX targets."
                }

                query is Query.DefinitionCatalog &&
                    query.scope ==
                    org.islandoftex.cartouche.DefinitionCatalogScope.SESSION -> {
                    "The transitional texdef backend cannot collect a session-wide definition catalog."
                }

                else -> {
                    null
                }
            }
        return message?.let {
            QueryResult.Failure(
                query,
                InspectionDiagnostic(
                    kind = InspectionFailureKind.UNSUPPORTED,
                    message = it,
                    exitCode = null,
                ),
            )
        }
    }

    private fun versionText(result: ProcessResult): String =
        sequenceOf(result.standardError, result.standardOutput)
            .flatMap { it.lines().asSequence() }
            .firstOrNull { it.isNotBlank() }
            .orEmpty()

    private val versionResult: ProcessResult by lazy {
        run(
            ProcessCommand(
                arguments = listOf("--version"),
            ),
        )
    }

    private fun run(command: ProcessCommand): ProcessResult {
        eventSink.emit(
            InspectionEvent.Process(
                phase = InspectionEvent.Process.Phase.STARTED,
            ),
        )
        val result =
            try {
                runner.run(command)
            } catch (failure: ProcessException) {
                eventSink.emit(
                    InspectionEvent.Process(
                        phase = InspectionEvent.Process.Phase.FAILED,
                    ),
                )
                throw failure
            }
        eventSink.emit(
            InspectionEvent.Process(
                phase = InspectionEvent.Process.Phase.COMPLETED,
                exitCode = result.exitCode,
            ),
        )
        return result
    }
}

private fun QueryResult.protocolPhase(): InspectionEvent.Protocol.Phase =
    if (
        this is QueryResult.Failure &&
        diagnostic.kind != InspectionFailureKind.NOT_FOUND &&
        diagnostic.kind != InspectionFailureKind.UNSUPPORTED
    ) {
        InspectionEvent.Protocol.Phase.FAILED
    } else {
        InspectionEvent.Protocol.Phase.PARSED
    }

private object NoOpTexdefEventSink : InspectionEventSink {
    override fun emit(event: InspectionEvent) = Unit
}
