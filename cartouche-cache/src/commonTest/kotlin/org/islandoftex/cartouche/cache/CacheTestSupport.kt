// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cache

import org.islandoftex.cartouche.BackendCapabilities
import org.islandoftex.cartouche.ComponentDependency
import org.islandoftex.cartouche.ComponentKind
import org.islandoftex.cartouche.ControlSequence
import org.islandoftex.cartouche.DefinitionCatalogDetail
import org.islandoftex.cartouche.DefinitionCatalogScope
import org.islandoftex.cartouche.DefinitionOrigin
import org.islandoftex.cartouche.DefinitionVisibility
import org.islandoftex.cartouche.DocumentClass
import org.islandoftex.cartouche.FactResult
import org.islandoftex.cartouche.InspectionDiagnostic
import org.islandoftex.cartouche.InspectionFailureKind
import org.islandoftex.cartouche.InspectionSession
import org.islandoftex.cartouche.ModuleDependency
import org.islandoftex.cartouche.PGFKeyMode
import org.islandoftex.cartouche.PackageDependency
import org.islandoftex.cartouche.ProductDependency
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.QueryKind
import org.islandoftex.cartouche.QueryResult
import org.islandoftex.cartouche.SourceExcerpt
import org.islandoftex.cartouche.SourceLocation
import org.islandoftex.cartouche.TeXEngine
import org.islandoftex.cartouche.TeXFormat
import org.islandoftex.cartouche.TeXTarget
import org.islandoftex.cartouche.spi.InspectionBackend
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Instant
import kotlin.time.TimeMark
import kotlin.time.TimeSource

internal fun plainSession(): InspectionSession = InspectionSession(target = TeXTarget.Plain())

internal fun latexSession(): InspectionSession =
    InspectionSession(
        target = TeXTarget.LaTeX(TeXEngine.LUA, development = true),
        documentClass = DocumentClass("article", listOf("11pt")),
        dependencies = listOf(PackageDependency("amsmath", listOf("fleqn"))),
        contexts =
            listOf(
                org.islandoftex.cartouche.InspectionContext
                    .Environment("itemize"),
                org.islandoftex.cartouche.InspectionContext
                    .Before("\\before"),
                org.islandoftex.cartouche.InspectionContext
                    .After("\\after"),
                org.islandoftex.cartouche.InspectionContext
                    .OtherCode("\\other"),
                org.islandoftex.cartouche.InspectionContext.Preamble,
                org.islandoftex.cartouche.InspectionContext.BeforeClass,
            ),
        texOptions = listOf("-file-line-error", "-recorder"),
        temporaryDirectory = "/tmp/cartouche",
    )

internal fun contextSession(): InspectionSession =
    InspectionSession(
        target = TeXTarget.Context(),
        dependencies =
            listOf(
                ModuleDependency("mymodule"),
                org.islandoftex.cartouche.EnvironmentFileDependency("myenv.tex"),
                ProductDependency("myproduct.tex"),
                ComponentDependency("mycomponent.tex"),
            ),
        contexts =
            listOf(
                org.islandoftex.cartouche.InspectionContext
                    .Environment("itemize"),
            ),
        texOptions = listOf("--compact"),
    )

@Suppress("LongMethod")
internal fun allQueryResults(): List<QueryResult> {
    val sequence = ControlSequence("section")
    val diagnostic = InspectionDiagnostic(InspectionFailureKind.NOT_FOUND, "absent", 2)
    val origin = DefinitionOrigin("defs.tex", "/tex/defs.tex")
    val excerpt = SourceExcerpt("\\def\\section{}", SourceLocation("/tex/defs.tex", 3))
    val inspectQuery = Query.Inspect(sequence)
    val environmentQuery = Query.EnvironmentEndpoints("itemize")
    val pgfQuery = Query.PGFKey("/key", PGFKeyMode.EXACT)
    val catalogQuery =
        Query.DefinitionCatalog(
            scope = DefinitionCatalogScope.SESSION,
            visibility = DefinitionVisibility.COMPLETE,
            detail = DefinitionCatalogDetail.FULL,
            ignoredCommands = setOf(ControlSequence("ignored")),
            ignoredPatterns = listOf("private.*"),
        )
    val metadataQuery = Query.ComponentMetadata("amsmath", ComponentKind.PACKAGE)
    val productMetadataQuery = Query.ComponentMetadata("myproduct", ComponentKind.PRODUCT)
    val originQuery = Query.Origin(sequence)
    val sourceQuery = Query.Source(sequence)
    return listOf(
        QueryResult.Meaning(Query.Meaning(sequence), "macro:->section"),
        QueryResult.Value(Query.Value(sequence), "12pt"),
        QueryResult.Origin(originQuery, origin),
        QueryResult.Source(sourceQuery, excerpt),
        QueryResult.Source(Query.Source(sequence), SourceExcerpt("plain")),
        QueryResult.Inspect(
            inspectQuery,
            FactResult.Success("meaning"),
            FactResult.Unsupported("value unavailable"),
            FactResult.Failure(diagnostic),
            FactResult.Success(excerpt),
        ),
        QueryResult.Inspect(
            inspectQuery,
            FactResult.Success("meaning"),
            FactResult.NotApplicable("value not applicable"),
            FactResult.NotApplicable("origin not applicable"),
            FactResult.NotApplicable("source not applicable"),
        ),
        QueryResult.EnvironmentEndpoints(
            environmentQuery,
            QueryResult.EnvironmentEndpoint(
                sequence,
                FactResult.Success("begin"),
                FactResult.Success(origin),
                FactResult.Unsupported("source unavailable"),
            ),
            QueryResult.EnvironmentEndpoint(
                ControlSequence("endsection"),
                FactResult.Failure(diagnostic),
                FactResult.Unsupported("origin unavailable"),
                FactResult.Failure(diagnostic),
            ),
        ),
        QueryResult.PGFKey(
            pgfQuery,
            ControlSequence("pgfk@/key"),
            FactResult.Success("handler"),
            FactResult.Failure(diagnostic),
            FactResult.Unsupported("source unavailable"),
        ),
        QueryResult.DefinitionCatalog(
            catalogQuery,
            listOf(
                QueryResult.DefinitionFile(
                    origin,
                    listOf(
                        QueryResult.DefinitionEntry(sequence, "macro:->section", excerpt),
                        QueryResult.DefinitionEntry(ControlSequence("other"), null, null),
                    ),
                ),
            ),
        ),
        QueryResult.ComponentMetadata(metadataQuery, "1.0", "2026-01-01", "desc", origin),
        QueryResult.ComponentMetadata(metadataQuery, null, null, null, null),
        QueryResult.ComponentMetadata(productMetadataQuery, null, null, null, origin),
        QueryResult.Failure(Query.Meaning(sequence), diagnostic),
        QueryResult.Failure(
            Query.Value(sequence),
            InspectionDiagnostic(InspectionFailureKind.TOOL_ERROR, "failed", null),
        ),
    )
}

internal class RecordingBackend(
    var result: (InspectionSession, Query<*>) -> QueryResult = { session, query ->
        successfulResult(query)
    },
) : InspectionBackend {
    var executions: Int = 0
    var failure: Exception? = null
    var stampPaths: (InspectionSession, Query<*>) -> List<String> = { _, _ -> emptyList() }

    override val name: String = "recording"

    override fun resolvedStampPaths(
        session: InspectionSession,
        query: Query<*>,
    ): List<String> = stampPaths(session, query)

    override fun execute(
        session: InspectionSession,
        query: Query<*>,
    ): QueryResult {
        if (failure != null) {
            throw failure!!
        }
        executions++
        return result(session, query)
    }

    override fun version(): String = "1.2.3"

    override fun isAvailable(): Boolean = true

    override fun capabilities(): BackendCapabilities =
        BackendCapabilities(
            backendName = name,
            backendVersion = version(),
            available = true,
            formats = setOf(TeXFormat.PLAIN, TeXFormat.LATEX, TeXFormat.CONTEXT),
            engines = setOf(TeXEngine.PDF),
            queries = setOf(QueryKind.MEANING),
            features = emptySet(),
        )
}

internal fun successfulResult(query: Query<*>): QueryResult =
    when (query) {
        is Query.Meaning -> {
            QueryResult.Meaning(query, "meaning")
        }

        is Query.Value -> {
            QueryResult.Value(query, "value")
        }

        is Query.Origin -> {
            QueryResult.Origin(query, DefinitionOrigin("defs.tex", "/tex/defs.tex"))
        }

        is Query.Source -> {
            QueryResult.Source(
                query,
                SourceExcerpt("\\def\\x{}", SourceLocation("/tex/defs.tex", 1)),
            )
        }

        is Query.Inspect -> {
            QueryResult.Inspect(
                query,
                FactResult.Success("meaning"),
                FactResult.Success("value"),
                FactResult.Unsupported("origin unavailable"),
                FactResult.Unsupported("source unavailable"),
            )
        }

        is Query.EnvironmentEndpoints -> {
            QueryResult.EnvironmentEndpoints(
                query,
                QueryResult.EnvironmentEndpoint(
                    ControlSequence(query.environmentName),
                    FactResult.Success("begin"),
                    FactResult.Unsupported("origin unavailable"),
                    FactResult.Unsupported("source unavailable"),
                ),
                QueryResult.EnvironmentEndpoint(
                    ControlSequence("end${query.environmentName}"),
                    FactResult.Success("end"),
                    FactResult.Unsupported("origin unavailable"),
                    FactResult.Unsupported("source unavailable"),
                ),
            )
        }

        is Query.PGFKey -> {
            QueryResult.PGFKey(
                query,
                ControlSequence("handler"),
                FactResult.Success("meaning"),
                FactResult.Unsupported("origin unavailable"),
                FactResult.Unsupported("source unavailable"),
            )
        }

        is Query.DefinitionCatalog -> {
            QueryResult.DefinitionCatalog(query, emptyList())
        }

        is Query.ComponentMetadata -> {
            QueryResult.ComponentMetadata(query, null, null, null, null)
        }
    }

internal class FakeTimeSource(
    private var now: Duration = Duration.ZERO,
) : TimeSource {
    fun advance(duration: Duration) {
        now += duration
    }

    override fun markNow(): TimeMark =
        object : TimeMark {
            private val startedAt = now

            override fun elapsedNow(): Duration = now - startedAt

            override fun plus(duration: Duration): TimeMark = this

            override fun minus(duration: Duration): TimeMark = this

            override fun hasPassedNow(): Boolean = elapsedNow() > Duration.ZERO

            override fun hasNotPassedNow(): Boolean = !hasPassedNow()
        }
}

internal class FakeWallClock(
    private var now: Instant = Instant.fromEpochMilliseconds(0L),
) : Clock {
    fun advance(duration: Duration) {
        now += duration
    }

    override fun now(): Instant = now
}
