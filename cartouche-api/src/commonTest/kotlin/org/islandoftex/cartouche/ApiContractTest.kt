// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ApiContractTest {
    @Test
    fun `every query exposes its stable kind and target requirement`() {
        val sequence = ControlSequence("section")
        val queries =
            listOf(
                Query.Inspect(sequence) to QueryKind.INSPECT,
                Query.Meaning(sequence) to QueryKind.MEANING,
                Query.Value(sequence) to QueryKind.VALUE,
                Query.Origin(sequence) to QueryKind.ORIGIN,
                Query.Source(sequence) to QueryKind.SOURCE,
                Query.EnvironmentEndpoints("quote") to QueryKind.ENVIRONMENT_ENDPOINTS,
                Query.PGFKey("/tikz/draw") to QueryKind.PGF_KEY,
                Query.DefinitionCatalog() to QueryKind.DEFINITION_CATALOG,
                Query.ComponentMetadata("amsmath", ComponentKind.PACKAGE) to
                    QueryKind.COMPONENT_METADATA,
            )

        queries.forEach { (query, kind) ->
            assertEquals(kind, query.kind)
            assertTrue(query.kindName.isNotBlank())
            assertEquals(
                query.requiresLaTeX,
                query is Query.PGFKey,
            )
        }
    }

    @Test
    fun `all supported targets are source capable`() {
        val origin: Query<TeXTarget.SourceCapable> = Query.Origin(ControlSequence("section"))
        val source: Query<TeXTarget.SourceCapable> = Query.Source(ControlSequence("section"))

        assertFalse(origin.requiresLaTeX)
        assertFalse(source.requiresLaTeX)
        val targets: List<TeXTarget> =
            listOf(
                TeXTarget.LaTeX(),
                TeXTarget.Context(),
                TeXTarget.Plain(),
            )
        targets.forEach { target -> assertIs<TeXTarget.SourceCapable>(target) }
    }

    @Test
    fun `query inputs reject blank and control-bearing values`() {
        assertFailsWith<IllegalArgumentException> {
            Query.EnvironmentEndpoints(" ")
        }
        assertFailsWith<IllegalArgumentException> {
            Query.PGFKey("path\u0000value")
        }
        assertFailsWith<IllegalArgumentException> {
            Query.DefinitionCatalog(ignoredPatterns = listOf(""))
        }
        assertFailsWith<InvalidRequestException> {
            Query.DefinitionCatalog(ignoredPatterns = listOf("["))
        }
    }

    @Test
    fun `source locations and origins require usable values`() {
        val location = SourceLocation("article.cls", 12)
        val origin = DefinitionOrigin("article.cls", "/tex/article.cls")

        assertEquals("article.cls", location.file)
        assertEquals(12, location.line)
        assertEquals("article.cls", origin.fileName)
        assertEquals("/tex/article.cls", origin.path)
        assertFailsWith<IllegalArgumentException> { SourceLocation("", 1) }
        assertFailsWith<IllegalArgumentException> { SourceLocation("article.cls", 0) }
        assertFailsWith<IllegalArgumentException> { DefinitionOrigin("", "/tex/article.cls") }
        assertFailsWith<IllegalArgumentException> { DefinitionOrigin("article.cls", " ") }
    }

    @Test
    fun `successful query results do not report failures`() {
        val meaningQuery = Query.Meaning(ControlSequence("section"))
        val valueQuery = Query.Value(ControlSequence("section"))
        val originQuery = Query.Origin(ControlSequence("section"))
        val sourceQuery = Query.Source(ControlSequence("section"))
        val catalogQuery = Query.DefinitionCatalog()
        val metadataQuery = Query.ComponentMetadata("amsmath", ComponentKind.PACKAGE)

        val results =
            listOf(
                QueryResult.Meaning(meaningQuery, "macro:->section"),
                QueryResult.Value(valueQuery, "1pt"),
                QueryResult.Origin(
                    originQuery,
                    DefinitionOrigin("article.cls", "/tex/article.cls"),
                ),
                QueryResult.Source(sourceQuery, SourceExcerpt("\\section{}", null)),
                QueryResult.DefinitionCatalog(catalogQuery, emptyList()),
                QueryResult.ComponentMetadata(metadataQuery, "1.0", null, null, null),
            )

        results.forEach { assertFalse(it.hasFailure) }
    }

    @Test
    fun `composite query results distinguish unsupported facts from failures`() {
        val diagnostic =
            InspectionDiagnostic(
                InspectionFailureKind.TOOL_ERROR,
                "the tool failed",
                2,
            )
        val inspect =
            QueryResult.Inspect(
                query = Query.Inspect(ControlSequence("section")),
                meaning = FactResult.Unsupported("not available"),
                value = FactResult.Failure(diagnostic),
                origin = FactResult.Unsupported("not available"),
                source = FactResult.Success(SourceExcerpt("source", null)),
            )
        val unsupported =
            QueryResult.Inspect(
                query = Query.Inspect(ControlSequence("other")),
                meaning = FactResult.Unsupported("not available"),
                value = FactResult.Unsupported("not available"),
                origin = FactResult.Unsupported("not available"),
                source = FactResult.Unsupported("not available"),
            )

        val notApplicable =
            QueryResult.Inspect(
                query = Query.Inspect(ControlSequence("par")),
                meaning = FactResult.Success("macro:->..."),
                value = FactResult.NotApplicable("control sequence does not define a value."),
                origin = FactResult.Unsupported("not available"),
                source = FactResult.Success(SourceExcerpt("source", null)),
            )

        assertTrue(inspect.hasFailure)
        assertFalse(unsupported.hasFailure)
        assertFalse(notApplicable.hasFailure)
        assertTrue(
            QueryResult
                .Failure(
                    Query.Meaning(ControlSequence("section")),
                    diagnostic,
                ).hasFailure,
        )
        assertTrue(
            QueryResult
                .Failure(
                    Query.Meaning(ControlSequence("section")),
                    InspectionDiagnostic(
                        InspectionFailureKind.UNSUPPORTED,
                        "unsupported query",
                        null,
                    ),
                ).hasFailure,
        )
    }

    @Test
    fun `environment and PGF results retain partial endpoint facts`() {
        val diagnostic =
            InspectionDiagnostic(
                InspectionFailureKind.NOT_FOUND,
                "not found",
                null,
            )
        val endpoint =
            QueryResult.EnvironmentEndpoint(
                controlSequence = ControlSequence("itemize"),
                meaning = FactResult.Success("environment"),
                origin = FactResult.Failure(diagnostic),
                source = FactResult.Unsupported("not available"),
            )
        val environments =
            QueryResult.EnvironmentEndpoints(
                query = Query.EnvironmentEndpoints("itemize"),
                begin = endpoint,
                end =
                    QueryResult.EnvironmentEndpoint(
                        controlSequence = ControlSequence("enditemize"),
                        meaning = FactResult.Success("environment"),
                        origin = FactResult.Unsupported("not available"),
                        source = FactResult.Unsupported("not available"),
                    ),
            )
        val pgf =
            QueryResult.PGFKey(
                query = Query.PGFKey("/tikz/draw"),
                handler = ControlSequence("pgfk@/tikz/draw/.@cmd"),
                meaning = FactResult.Success("handler"),
                origin = FactResult.Failure(diagnostic),
                source = FactResult.Unsupported("not available"),
            )

        assertTrue(endpoint.hasFailure)
        assertTrue(environments.hasFailure)
        assertTrue(pgf.hasFailure)
    }

    @Test
    fun `query reports expose top-level failures and inspect diagnostics in result order`() {
        val topLevel =
            InspectionDiagnostic(
                InspectionFailureKind.TOOL_ERROR,
                "top-level",
                1,
            )
        val inspect =
            InspectionDiagnostic(
                InspectionFailureKind.NOT_FOUND,
                "inspect",
                null,
            )
        val topLevelFailure =
            QueryResult.Failure(
                Query.Meaning(ControlSequence("failed")),
                topLevel,
            )
        val report =
            QueryReport(
                session = InspectionSession(TeXTarget.Plain()),
                results =
                    listOf(
                        topLevelFailure,
                        QueryResult.Inspect(
                            query = Query.Inspect(ControlSequence("section")),
                            meaning = FactResult.Failure(inspect),
                            value = FactResult.Unsupported("not available"),
                            origin = FactResult.Unsupported("not available"),
                            source = FactResult.Unsupported("not available"),
                        ),
                    ),
            )

        assertEquals(listOf(topLevelFailure), report.failures)
        assertEquals(listOf(topLevel, inspect), report.diagnostics)
        assertTrue(report.hasFailure)
    }

    @Test
    fun `query reports expose nested environment and PGF diagnostics`() {
        val begin =
            InspectionDiagnostic(
                InspectionFailureKind.MALFORMED_OUTPUT,
                "begin",
                null,
            )
        val end =
            InspectionDiagnostic(
                InspectionFailureKind.MISSING_ASSET,
                "end",
                null,
            )
        val pgf =
            InspectionDiagnostic(
                InspectionFailureKind.COMPILE_ERROR,
                "PGF",
                3,
            )
        val environment =
            QueryResult.EnvironmentEndpoints(
                query = Query.EnvironmentEndpoints("quote"),
                begin =
                    QueryResult.EnvironmentEndpoint(
                        ControlSequence("quote"),
                        FactResult.Failure(begin),
                        FactResult.Unsupported("not available"),
                        FactResult.Unsupported("not available"),
                    ),
                end =
                    QueryResult.EnvironmentEndpoint(
                        ControlSequence("endquote"),
                        FactResult.Failure(end),
                        FactResult.Unsupported("not available"),
                        FactResult.Unsupported("not available"),
                    ),
            )
        val pgfResult =
            QueryResult.PGFKey(
                query = Query.PGFKey("/tikz/draw"),
                handler = ControlSequence("pgfk@/tikz/draw/.@cmd"),
                meaning = FactResult.Failure(pgf),
                origin = FactResult.Unsupported("not available"),
                source = FactResult.Unsupported("not available"),
            )
        val report =
            QueryReport(
                session = InspectionSession(TeXTarget.Plain()),
                results = listOf(environment, pgfResult),
            )

        assertEquals(listOf(begin, end, pgf), report.diagnostics)
        assertTrue(report.hasFailure)
    }

    @Test
    fun `process boundary values preserve their complete configuration`() {
        val cause = IllegalStateException("cause")
        val command =
            ProcessCommand(
                arguments = listOf("--one", "two words"),
                executable = "tool",
                standardInput = "input",
                workingDirectory = "/tmp",
            )
        val result = ProcessResult(0, "output", "error")
        val failure = ProcessException("failed", cause)

        assertEquals(listOf("--one", "two words"), command.arguments)
        assertEquals("tool", command.executable)
        assertEquals("input", command.standardInput)
        assertEquals("/tmp", command.workingDirectory)
        assertNull(command.timeout)
        assertEquals(0, result.exitCode)
        assertEquals("output", result.standardOutput)
        assertEquals("error", result.standardError)
        assertEquals("failed", failure.message)
        assertSame(cause, failure.cause)
    }

    @Test
    fun `an unavailable process is distinguished from a boundary failure`() {
        val cause = IllegalStateException("cause")

        val unavailable = ProcessUnavailableException("missing", cause)
        val boundary = ProcessException("failed", cause)

        assertSame(cause, unavailable.cause)
        assertSame(cause, boundary.cause)
        assertIs<ProcessException>(unavailable)
        assertIs<RuntimeException>(boundary)
        assertFalse(boundary is ProcessUnavailableException)
    }

    @Test
    fun `structured inspection events expose only narrow typed outcomes`() {
        val events = mutableListOf<InspectionEvent>()
        val sink = InspectionEventSink { event -> events += event }

        sink.emit(InspectionEvent.Process(InspectionEvent.Process.Phase.STARTED))
        sink.emit(
            InspectionEvent.Process(
                phase = InspectionEvent.Process.Phase.COMPLETED,
                exitCode = 0,
            ),
        )
        sink.emit(
            InspectionEvent.Asset(
                kind = InspectionEvent.Asset.Kind.PACKAGE,
                phase = InspectionEvent.Asset.Phase.MISSING,
            ),
        )
        sink.emit(InspectionEvent.Protocol(InspectionEvent.Protocol.Phase.PARSED))
        sink.emit(InspectionEvent.Cleanup(InspectionEvent.Cleanup.Phase.COMPLETED))

        assertEquals(
            listOf(
                InspectionEvent.Process(InspectionEvent.Process.Phase.STARTED),
                InspectionEvent.Process(
                    phase = InspectionEvent.Process.Phase.COMPLETED,
                    exitCode = 0,
                ),
                InspectionEvent.Asset(
                    kind = InspectionEvent.Asset.Kind.PACKAGE,
                    phase = InspectionEvent.Asset.Phase.MISSING,
                ),
                InspectionEvent.Protocol(InspectionEvent.Protocol.Phase.PARSED),
                InspectionEvent.Cleanup(InspectionEvent.Cleanup.Phase.COMPLETED),
            ),
            events,
        )
    }

    @Test
    fun `backend capabilities describe formats engines queries and features`() {
        val capabilities =
            BackendCapabilities(
                backendName = "custom",
                backendVersion = "1.0",
                available = true,
                formats = setOf(TeXFormat.PLAIN, TeXFormat.LATEX),
                engines = setOf(TeXEngine.PDF),
                queries = setOf(QueryKind.INSPECT),
                features =
                    setOf(
                        BackendFeature.SESSION_CATALOG,
                        BackendFeature.EXACT_TEX_OPTIONS,
                        BackendFeature.TEMPORARY_DIRECTORY,
                        BackendFeature.SHELL_ESCAPE,
                    ),
            )

        assertEquals("custom", capabilities.backendName)
        assertEquals("1.0", capabilities.backendVersion)
        assertTrue(capabilities.available)
        assertEquals(2, capabilities.formats.size)
        assertEquals(1, capabilities.engines.size)
        assertEquals(1, capabilities.queries.size)
        assertEquals(4, capabilities.features.size)
    }
}
