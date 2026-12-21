// SPDX-License-Identifier: BSD-3-Clause
@file:Suppress("LargeClass")

package org.islandoftex.cartouche.cli

import org.islandoftex.cartouche.BackendCapabilities
import org.islandoftex.cartouche.BackendFeature
import org.islandoftex.cartouche.ComponentDependency
import org.islandoftex.cartouche.ComponentKind
import org.islandoftex.cartouche.ControlSequence
import org.islandoftex.cartouche.DefinitionCatalogDetail
import org.islandoftex.cartouche.DefinitionCatalogScope
import org.islandoftex.cartouche.DefinitionOrigin
import org.islandoftex.cartouche.DefinitionVisibility
import org.islandoftex.cartouche.DocumentClass
import org.islandoftex.cartouche.EnvironmentFileDependency
import org.islandoftex.cartouche.FactResult
import org.islandoftex.cartouche.InputDependency
import org.islandoftex.cartouche.InspectionContext
import org.islandoftex.cartouche.InspectionDiagnostic
import org.islandoftex.cartouche.InspectionFailureKind
import org.islandoftex.cartouche.InspectionSession
import org.islandoftex.cartouche.ModuleDependency
import org.islandoftex.cartouche.PGFKeyMode
import org.islandoftex.cartouche.PackageDependency
import org.islandoftex.cartouche.ProductDependency
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.QueryKind
import org.islandoftex.cartouche.QueryReport
import org.islandoftex.cartouche.QueryResult
import org.islandoftex.cartouche.SourceExcerpt
import org.islandoftex.cartouche.SourceLocation
import org.islandoftex.cartouche.TeXEngine
import org.islandoftex.cartouche.TeXFormat
import org.islandoftex.cartouche.TeXTarget
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RenderingTest {
    private val plainSession = InspectionSession(TeXTarget.Plain())
    private val latexSession =
        InspectionSession(
            target = TeXTarget.LaTeX(TeXEngine.LUA, development = true),
            documentClass = DocumentClass("article", listOf("11pt")),
            dependencies = listOf(PackageDependency("amsmath", listOf("proof"))),
            contexts =
                listOf(
                    InspectionContext.Environment("itemize"),
                    InspectionContext.Before("\\before"),
                    InspectionContext.After("\\after"),
                    InspectionContext.OtherCode("\\other"),
                    InspectionContext.Preamble,
                    InspectionContext.BeforeClass,
                ),
            texOptions = listOf("-recorder"),
            temporaryDirectory = "/tmp/cartouche",
        )
    private val contextSession =
        InspectionSession(
            target = TeXTarget.Context(),
            dependencies =
                listOf(
                    ModuleDependency("mymodule"),
                    EnvironmentFileDependency("myenv.tex"),
                    ProductDependency("myproduct.tex"),
                    ComponentDependency("mycomponent.tex"),
                ),
            contexts =
                listOf(
                    InspectionContext.Environment("itemize"),
                    InspectionContext.Before("\\before"),
                    InspectionContext.After("\\after"),
                    InspectionContext.OtherCode("\\other"),
                ),
            texOptions = listOf("--compact"),
            temporaryDirectory = "/tmp/cartouche",
        )

    @Test
    fun `simple results render as stable text`() {
        val meaning = QueryResult.Meaning(Query.Meaning(ControlSequence("section")), "macro:->section")
        val value = QueryResult.Value(Query.Value(ControlSequence("textwidth")), "345.0pt")
        val origin =
            QueryResult.Origin(
                Query.Origin(ControlSequence("section")),
                DefinitionOrigin("article.cls", "/tex/article.cls"),
            )
        val source =
            QueryResult.Source(
                Query.Source(ControlSequence("section")),
                SourceExcerpt("\\newcommand\\section{}", SourceLocation("/tex/article.cls", 3)),
            )
        val sourceWithoutLocation =
            QueryResult.Source(
                Query.Source(ControlSequence("section")),
                SourceExcerpt("\\def\\section{}"),
            )

        assertEquals(
            "meaning: \\section -> macro:->section\n\n" +
                "value: 345.0pt\n\n" +
                "origin: /tex/article.cls\n\n" +
                "source (/tex/article.cls:3):\n\\newcommand\\section{}\n\n" +
                "source:\n\\def\\section{}",
            renderOutput(
                listOf(
                    plan(latexSession, meaning.query, meaning),
                    plan(latexSession, value.query, value),
                    plan(latexSession, origin.query, origin),
                    plan(latexSession, source.query, source),
                    plan(latexSession, sourceWithoutLocation.query, sourceWithoutLocation),
                ),
                OutputFormat.TEXT,
                ExitCode.SUCCESS,
            ),
        )
    }

    @Test
    fun `ConTeXt origin and source results render like other targets`() {
        val origin =
            QueryResult.Origin(
                Query.Origin(ControlSequence("section")),
                DefinitionOrigin("t-module.mkxl", "/tex/t-module.mkxl"),
            )
        val source =
            QueryResult.Source(
                Query.Source(ControlSequence("section")),
                SourceExcerpt("\\def\\section{body}", SourceLocation("/tex/t-module.mkxl", 2)),
            )

        val text =
            renderOutput(
                listOf(
                    plan(contextSession, origin.query, origin),
                    plan(contextSession, source.query, source),
                ),
                OutputFormat.TEXT,
                ExitCode.SUCCESS,
            )
        assertEquals(
            "origin: /tex/t-module.mkxl\n\n" +
                "source (/tex/t-module.mkxl:2):\n\\def\\section{body}",
            text,
        )
        val json =
            renderOutput(
                listOf(plan(contextSession, source.query, source)),
                OutputFormat.JSON,
                ExitCode.SUCCESS,
            )
        assertContains(json, "\"format\":\"context\"")
        assertContains(json, "\"kind\":\"source\"")
        assertContains(json, "\"location\":{\"file\":\"/tex/t-module.mkxl\",\"line\":2}")
    }

    @Test
    @Suppress("LongMethod")
    fun `inspect facts render success unsupported and failure states`() {
        val query = Query.Inspect(ControlSequence("section"))
        val result =
            QueryResult.Inspect(
                query = query,
                meaning = FactResult.Success("meaning"),
                value = FactResult.Unsupported("value unavailable"),
                origin = FactResult.Failure(InspectionDiagnostic(InspectionFailureKind.NOT_FOUND, "origin absent", 2)),
                source = FactResult.Success(SourceExcerpt("source")),
            )

        val text = renderOutput(listOf(plan(plainSession, query, result)), OutputFormat.TEXT, ExitCode.SEMANTIC_FAILURE)
        assertContains(text, "meaning: meaning")
        assertContains(text, "value: unsupported (value unavailable)")
        assertContains(text, "origin: failure (not-found): origin absent")
        assertContains(text, "source:\nsource")

        val unsupportedSource =
            QueryResult.Inspect(
                query = query,
                meaning = FactResult.Success("meaning"),
                value = FactResult.Success("value"),
                origin = FactResult.Success(definitionOrigin()),
                source = FactResult.Unsupported("source unavailable"),
            )
        val unsupportedText =
            renderOutput(
                listOf(plan(plainSession, query, unsupportedSource)),
                OutputFormat.TEXT,
                ExitCode.SUCCESS,
            )
        assertContains(unsupportedText, "source: unsupported (source unavailable)")

        val notApplicable =
            QueryResult.Inspect(
                query = query,
                meaning = FactResult.Success("meaning"),
                value = FactResult.NotApplicable("control sequence does not define a value."),
                origin = FactResult.Success(definitionOrigin()),
                source = FactResult.Success(SourceExcerpt("source")),
            )
        val notApplicableText =
            renderOutput(
                listOf(plan(plainSession, query, notApplicable)),
                OutputFormat.TEXT,
                ExitCode.SUCCESS,
            )
        assertContains(
            notApplicableText,
            "value: not applicable (control sequence does not define a value.)",
        )
        val notApplicableJson =
            renderOutput(
                listOf(plan(plainSession, query, notApplicable)),
                OutputFormat.JSON,
                ExitCode.SUCCESS,
            )
        assertContains(
            notApplicableJson,
            "\"value\":{\"status\":\"not-applicable\",\"message\":\"control sequence does not define a value.\"}",
        )

        val json = renderOutput(listOf(plan(plainSession, query, result)), OutputFormat.JSON, ExitCode.SEMANTIC_FAILURE)
        assertContains(json, "\"status\":\"failure\"")
        assertContains(json, "\"value\":{\"status\":\"unsupported\",\"message\":\"value unavailable\"}")
        assertContains(
            json,
            "\"origin\":{\"status\":\"failure\",\"failure\":{\"kind\":\"not-found\"," +
                "\"message\":\"origin absent\",\"exitCode\":2}}",
        )
        assertContains(json, "\"source\":{\"status\":\"success\",\"value\":{\"text\":\"source\",\"location\":null}}")
    }

    @Test
    fun `capabilities and version rows retain the stable text order`() {
        val capabilities =
            BackendCapabilities(
                backendName = "texdef",
                backendVersion = "1.10",
                available = true,
                formats = setOf(TeXFormat.PLAIN),
                engines = setOf(TeXEngine.PDF),
                queries = setOf(QueryKind.MEANING),
                features = setOf(BackendFeature.SESSION_CATALOG),
            )
        val rows = capabilitiesTextRows(capabilities)

        assertEquals(
            listOf("backend", "version", "available", "formats", "engines", "queries", "features"),
            rows.map { (key, _) -> key },
        )
        assertEquals(renderCapabilitiesText(capabilities), formatKeyValues(rows))

        val versionRows =
            versionTextRows(
                cliVersion = "1.2.3",
                target = TeXTarget.LaTeX(TeXEngine.LUA, development = true),
                capabilities = capabilities,
            )
        assertEquals(
            listOf("version", "backend", "backend-version", "available", "target", "engine"),
            versionRows.map { (key, _) -> key },
        )
        assertEquals(
            renderVersionText("1.2.3", TeXTarget.LaTeX(TeXEngine.LUA, development = true), capabilities),
            formatKeyValues(versionRows),
        )
    }

    @Test
    fun `environment endpoints render both endpoints and partial status`() {
        val query = Query.EnvironmentEndpoints("quote")
        val result =
            QueryResult.EnvironmentEndpoints(
                query = query,
                begin =
                    QueryResult.EnvironmentEndpoint(
                        controlSequence = ControlSequence("quote"),
                        meaning = FactResult.Success("begin"),
                        origin = FactResult.Unsupported("no origin"),
                        source = FactResult.Success(SourceExcerpt("src", SourceLocation("/file.tex", 1))),
                    ),
                end =
                    QueryResult.EnvironmentEndpoint(
                        controlSequence = ControlSequence("endquote"),
                        meaning =
                            FactResult.Failure(
                                InspectionDiagnostic(
                                    InspectionFailureKind.TOOL_ERROR,
                                    "bad",
                                    null,
                                ),
                            ),
                        origin = FactResult.Success(definitionOrigin()),
                        source = FactResult.Success(sourceExcerpt()),
                    ),
            )

        val text = renderOutput(listOf(plan(plainSession, query, result)), OutputFormat.TEXT, ExitCode.SUCCESS)
        assertContains(text, "begin (\\quote):")
        assertContains(text, "  meaning: begin")
        assertContains(text, "  origin: unsupported (no origin)")
        assertContains(text, "  source (/file.tex:1):\n  src")
        assertContains(text, "end (\\endquote):")
        assertContains(text, "  meaning: failure (tool-error): bad")
        assertContains(text, "  origin: /tmp/definitions.tex")

        val json = renderOutput(listOf(plan(plainSession, query, result)), OutputFormat.JSON, ExitCode.SUCCESS)
        assertContains(json, "\"status\":\"failure\"")
        assertContains(json, "\"kind\":\"environment-endpoints\"")
        assertContains(json, "\"begin\":{\"controlSequence\":\"\\\\quote\"")
        assertContains(json, "\"exitCode\":null")
    }

    @Test
    fun `components rows and JSON mirror declared session selections`() {
        val latex =
            InspectionSession(
                target = TeXTarget.LaTeX(),
                documentClass = DocumentClass("article", listOf("11pt")),
                dependencies = listOf(PackageDependency("amsmath", listOf("fleqn"))),
            )
        assertEquals(
            listOf(
                "target" to "latex",
                "engine" to "pdf",
                "development" to "false",
                "class" to "article",
                "class-option" to "11pt",
                "package" to "amsmath",
                "package-option" to "fleqn",
            ),
            componentsTextRows(latex),
        )
        val latexJson = renderComponentsJson(latex)
        assertContains(latexJson, "\"schemaVersion\":1")
        assertContains(latexJson, "\"target\":{\"format\":\"latex\",\"engine\":\"pdf\",\"development\":false}")
        assertContains(latexJson, "\"documentClass\":{\"name\":\"article\",\"options\":[\"11pt\"]}")
        assertContains(
            latexJson,
            "\"dependencies\":[{\"kind\":\"package\",\"name\":\"amsmath\",\"options\":[\"fleqn\"]}]",
        )
        val plainJson = renderComponentsJson(InspectionSession(TeXTarget.Plain()))
        assertContains(plainJson, "\"documentClass\":null")
        assertContains(plainJson, "\"dependencies\":[]")
    }

    @Test
    fun `PGF results render handler and facts`() {
        val query = Query.PGFKey("/key", PGFKeyMode.EXACT)
        val result =
            QueryResult.PGFKey(
                query = query,
                handler = ControlSequence("handler"),
                meaning = FactResult.Success("meaning"),
                origin = FactResult.Unsupported("no origin"),
                source = FactResult.Failure(InspectionDiagnostic(InspectionFailureKind.UNSUPPORTED, "no source", null)),
            )

        val text = renderOutput(listOf(plan(latexSession, query, result)), OutputFormat.TEXT, ExitCode.SEMANTIC_FAILURE)
        assertContains(text, "handler: \\handler")
        assertContains(text, "origin: unsupported (no origin)")
        assertContains(text, "source: failure (unsupported): no source")

        val json = renderOutput(listOf(plan(latexSession, query, result)), OutputFormat.JSON, ExitCode.SEMANTIC_FAILURE)
        assertContains(json, "\"kind\":\"pgf-key\"")
        assertContains(json, "\"handler\":\"\\\\handler\"")
        assertContains(json, "\"path\":\"/key\"")
        assertContains(json, "\"mode\":\"exact\"")
    }

    @Test
    fun `definition catalogs render names meanings full and empty forms`() {
        val origin = DefinitionOrigin("defs.sty", "/tex/defs.sty")
        val definitions =
            listOf(
                QueryResult.DefinitionEntry(
                    ControlSequence("alpha"),
                    "meaning",
                    SourceExcerpt(
                        "src",
                        SourceLocation("/tex/defs.sty", 5),
                    ),
                ),
                QueryResult.DefinitionEntry(ControlSequence("beta"), null, null),
            )
        listOf(
            DefinitionCatalogDetail.NAMES to "  \\alpha\n  \\beta",
            DefinitionCatalogDetail.MEANINGS to "  \\alpha: meaning\n  \\beta: <unknown>",
            DefinitionCatalogDetail.FULL to
                "  \\alpha: meaning\n  source (/tex/defs.sty:5):\n  src\n  \\beta: <unknown>",
        ).forEach { (detail, expected) ->
            val query =
                Query.DefinitionCatalog(
                    scope = DefinitionCatalogScope.SELECTED_COMPONENTS,
                    visibility = DefinitionVisibility.COMPLETE,
                    detail = detail,
                )
            val result =
                QueryResult.DefinitionCatalog(
                    query = query,
                    files = listOf(QueryResult.DefinitionFile(origin, definitions)),
                )
            val text = renderOutput(listOf(plan(latexSession, query, result)), OutputFormat.TEXT, ExitCode.SUCCESS)
            assertContains(text, "file: /tex/defs.sty")
            assertContains(text, expected)
            val json = renderOutput(listOf(plan(latexSession, query, result)), OutputFormat.JSON, ExitCode.SUCCESS)
            assertContains(json, "\"kind\":\"definition-catalog\"")
            assertContains(json, "\"controlSequence\":\"\\\\alpha\"")
            assertContains(json, "\"meaning\":\"meaning\"")
            assertContains(json, "\"meaning\":null")
        }

        val query = Query.DefinitionCatalog()
        val empty = QueryResult.DefinitionCatalog(query, emptyList())
        val emptyText =
            renderOutput(
                listOf(plan(plainSession, query, empty)),
                OutputFormat.TEXT,
                ExitCode.SUCCESS,
            )
        assertContains(emptyText, "catalog: <empty>")
        val emptyJson =
            renderOutput(
                listOf(plan(plainSession, query, empty)),
                OutputFormat.JSON,
                ExitCode.SUCCESS,
            )
        assertContains(emptyJson, "\"files\":[]")
    }

    @Test
    fun `component metadata renders optional facts and nulls`() {
        val query = Query.ComponentMetadata("x", ComponentKind.PACKAGE)
        val populated = QueryResult.ComponentMetadata(query, "1.0", "2026-01-01", "desc", definitionOrigin())
        val empty = QueryResult.ComponentMetadata(query, null, null, null, null)

        val populatedText =
            renderOutput(
                listOf(plan(latexSession, query, populated)),
                OutputFormat.TEXT,
                ExitCode.SUCCESS,
            )
        assertContains(populatedText, "name: x")
        assertContains(populatedText, "kind: package")
        assertContains(populatedText, "version: 1.0")
        assertContains(populatedText, "file: /tmp/definitions.tex")
        assertContains(populatedText, "description: desc")
        val emptyText = renderOutput(listOf(plan(latexSession, query, empty)), OutputFormat.TEXT, ExitCode.SUCCESS)
        assertContains(emptyText, "version: <unknown>")
        assertContains(emptyText, "date: <unknown>")
        assertContains(emptyText, "description: <unknown>")
        assertContains(emptyText, "file: <unknown>")
        val json = renderOutput(listOf(plan(latexSession, query, empty)), OutputFormat.JSON, ExitCode.SUCCESS)
        assertContains(json, "\"version\":null")
        assertContains(json, "\"file\":null")
        assertContains(json, "\"componentKind\":\"package\"")
        val populatedJson =
            renderOutput(
                listOf(plan(latexSession, query, populated)),
                OutputFormat.JSON,
                ExitCode.SUCCESS,
            )
        assertContains(populatedJson, "\"version\":\"1.0\"")
        assertContains(populatedJson, "\"file\":{\"fileName\":\"definitions.tex\"")

        listOf(ComponentKind.PRODUCT to "product", ComponentKind.COMPONENT to "component").forEach { (kind, label) ->
            val contextQuery = Query.ComponentMetadata("x", kind)
            val contextResult =
                QueryResult.ComponentMetadata(
                    contextQuery,
                    null,
                    null,
                    null,
                    definitionOrigin(),
                )
            val contextText =
                renderOutput(
                    listOf(plan(contextSession, contextQuery, contextResult)),
                    OutputFormat.TEXT,
                    ExitCode.SUCCESS,
                )
            assertContains(contextText, "kind: $label")
            assertContains(contextText, "file: /tmp/definitions.tex")
            val contextJson =
                renderOutput(
                    listOf(plan(contextSession, contextQuery, contextResult)),
                    OutputFormat.JSON,
                    ExitCode.SUCCESS,
                )
            assertContains(contextJson, "\"componentKind\":\"$label\"")
        }
    }

    @Test
    fun `failure results render text and JSON diagnostics`() {
        val query = Query.Meaning(ControlSequence("missing"))
        val failure = failureResult(query, InspectionFailureKind.MISSING_ASSET, "missing file", 1)
        val text = renderOutput(listOf(plan(plainSession, query, failure)), OutputFormat.TEXT, ExitCode.MISSING_ASSET)
        assertContains(text, "failure (missing-asset): missing file")
        val json = renderOutput(listOf(plan(plainSession, query, failure)), OutputFormat.JSON, ExitCode.MISSING_ASSET)
        assertContains(json, "\"kind\":\"failure\"")
        assertContains(json, "\"failure\":{\"kind\":\"missing-asset\",\"message\":\"missing file\",\"exitCode\":1}")
        assertContains(json, "\"exitCode\":3")
    }

    @Test
    fun `JSON session serialization covers dependencies contexts and targets`() {
        val query = Query.Meaning(ControlSequence("section"))
        val result = QueryResult.Meaning(query, "meaning")
        val json = renderOutput(listOf(plan(latexSession, query, result)), OutputFormat.JSON, ExitCode.SUCCESS)
        assertContains(json, "\"format\":\"latex\"")
        assertContains(json, "\"engine\":\"lua\"")
        assertContains(json, "\"development\":true")
        assertContains(json, "\"name\":\"article\"")
        assertContains(json, "\"options\":[\"11pt\"]")
        assertContains(json, "\"kind\":\"package\"")
        assertContains(json, "\"kind\":\"environment\"")
        assertContains(json, "\"kind\":\"before\"")
        assertContains(json, "\"kind\":\"after\"")
        assertContains(json, "\"kind\":\"other\"")
        assertContains(json, "\"kind\":\"preamble\"")
        assertContains(json, "\"kind\":\"before-class\"")
        assertContains(json, "\"temporaryDirectory\":\"/tmp/cartouche\"")

        val plain =
            InspectionSession(
                target = TeXTarget.Plain(),
                dependencies = listOf(InputDependency("answers.tex")),
            )
        val plainJson = renderOutput(listOf(plan(plain, query, result)), OutputFormat.JSON, ExitCode.SUCCESS)
        assertContains(plainJson, "\"format\":\"plain\"")
        assertContains(plainJson, "\"kind\":\"input\"")
        assertContains(plainJson, "\"path\":\"answers.tex\"")
        assertContains(plainJson, "\"documentClass\":null")
        assertContains(plainJson, "\"temporaryDirectory\":null")

        val contextJson =
            renderOutput(listOf(plan(contextSession, query, result)), OutputFormat.JSON, ExitCode.SUCCESS)
        assertContains(contextJson, "\"format\":\"context\"")
        assertContains(contextJson, "\"engine\":\"luametatex\"")
        assertContains(contextJson, "\"development\":false")
        assertContains(contextJson, "\"documentClass\":null")
        assertContains(contextJson, "\"kind\":\"module\"")
        assertContains(contextJson, "\"name\":\"mymodule\"")
        assertContains(contextJson, "\"kind\":\"environment-file\"")
        assertContains(contextJson, "\"name\":\"myenv.tex\"")
        assertContains(contextJson, "\"kind\":\"product\"")
        assertContains(contextJson, "\"name\":\"myproduct.tex\"")
        assertContains(contextJson, "\"kind\":\"component\"")
        assertContains(contextJson, "\"name\":\"mycomponent.tex\"")
        assertContains(contextJson, "\"texOptions\":[\"--compact\"]")
    }

    @Test
    fun `query JSON covers every query kind and sorted ignores`() {
        val queries =
            listOf(
                Query.Inspect(ControlSequence("a")),
                Query.Meaning(ControlSequence("b")),
                Query.Value(ControlSequence("c")),
                Query.Origin(ControlSequence("d")),
                Query.Source(ControlSequence("e")),
                Query.EnvironmentEndpoints("quote"),
                Query.PGFKey("/x", PGFKeyMode.EXACT),
                Query.DefinitionCatalog(
                    ignoredCommands = setOf(ControlSequence("z"), ControlSequence("a")),
                    ignoredPatterns = listOf("p.*"),
                ),
                Query.ComponentMetadata("article", ComponentKind.CLASS),
            )
        queries.forEach { query ->
            val result = successfulResult(query)
            val json = renderOutput(listOf(plan(latexSession, query, result)), OutputFormat.JSON, ExitCode.SUCCESS)
            assertContains(json, "\"kind\":\"${resultKindFor(query)}\"")
            assertContains(json, "\"query\":{")
        }
        val catalog =
            Query.DefinitionCatalog(
                ignoredCommands = setOf(ControlSequence("z"), ControlSequence("a")),
                ignoredPatterns = listOf("p.*"),
            )
        val catalogJson =
            renderOutput(
                listOf(plan(latexSession, catalog, successfulResult(catalog))),
                OutputFormat.JSON,
                ExitCode.SUCCESS,
            )
        assertContains(catalogJson, "\"ignoredCommands\":[\"\\\\a\",\"\\\\z\"]")
        val sessionCatalog = Query.DefinitionCatalog(scope = DefinitionCatalogScope.SESSION)
        val sessionCatalogJson =
            renderOutput(
                listOf(plan(latexSession, sessionCatalog, successfulResult(sessionCatalog))),
                OutputFormat.JSON,
                ExitCode.SUCCESS,
            )
        assertContains(sessionCatalogJson, "\"scope\":\"session\"")
    }

    @Test
    fun `overall status distinguishes success partial and failure`() {
        val query = Query.Meaning(ControlSequence("section"))
        val success = QueryResult.Meaning(query, "meaning")
        assertContains(
            renderOutput(listOf(plan(plainSession, query, success)), OutputFormat.JSON, ExitCode.SUCCESS),
            "\"status\":\"success\"",
        )

        val partial =
            QueryResult.Inspect(
                query = Query.Inspect(ControlSequence("section")),
                meaning = FactResult.Success("meaning"),
                value = FactResult.Unsupported("no value"),
                origin = FactResult.Success(definitionOrigin()),
                source = FactResult.Success(sourceExcerpt()),
            )
        assertContains(
            renderOutput(listOf(plan(plainSession, partial.query, partial)), OutputFormat.JSON, ExitCode.SUCCESS),
            "\"status\":\"partial\"",
        )

        val failed = failureResult(query)
        assertContains(
            renderOutput(listOf(plan(plainSession, query, failed)), OutputFormat.JSON, ExitCode.SEMANTIC_FAILURE),
            "\"status\":\"failure\"",
        )
    }

    @Test
    fun `capabilities and version render text and JSON`() {
        val capabilities =
            BackendCapabilities(
                backendName = "engine",
                backendVersion = "1.2",
                available = true,
                formats = setOf(TeXFormat.PLAIN, TeXFormat.LATEX, TeXFormat.CONTEXT),
                engines = setOf(TeXEngine.PDF, TeXEngine.LUA, TeXEngine.XE, TeXEngine.LUAMETATEX),
                queries = QueryKind.entries.toSet(),
                features =
                    setOf(
                        BackendFeature.SESSION_CATALOG,
                        BackendFeature.EXACT_TEX_OPTIONS,
                        BackendFeature.TEMPORARY_DIRECTORY,
                        BackendFeature.SHELL_ESCAPE,
                    ),
            )
        val text = renderCapabilitiesText(capabilities)
        assertTrue(text.contains("backend: engine"))
        assertTrue(text.contains("formats: plain, latex, context"))
        assertTrue(text.contains("engines: pdf, lua, xe, luametatex"))
        assertTrue(text.contains("features: session-catalog, exact-tex-options, temporary-directory, shell-escape"))
        val json = renderCapabilitiesJson(capabilities)
        assertContains(json, "\"backendName\":\"engine\"")
        assertContains(json, "\"formats\":[\"plain\",\"latex\",\"context\"]")
        assertContains(json, "\"engines\":[\"pdf\",\"lua\",\"xe\",\"luametatex\"]")
        assertContains(
            json,
            "\"queries\":[\"inspect\",\"meaning\",\"value\",\"origin\",\"source\"," +
                "\"environment-endpoints\",\"pgf-key\",\"definition-catalog\",\"component-metadata\"]",
        )

        val versionText = renderVersionText("1.2.3", TeXTarget.LaTeX(TeXEngine.XE, true), capabilities)
        assertContains(versionText, "version: 1.2.3")
        assertContains(versionText, "target: latex")
        assertContains(versionText, "engine: xe")
        val versionJson = renderVersionJson("1.2.3", TeXTarget.Plain(TeXEngine.PDF), capabilities)
        assertContains(versionJson, "\"version\":\"1.2.3\"")
        assertContains(versionJson, "\"target\":\"plain\"")
        val contextVersion = renderVersionText("1.2.3", TeXTarget.Context(), capabilities)
        assertContains(contextVersion, "target: context")
        assertContains(contextVersion, "engine: luametatex")
    }

    @Test
    fun `cache rendering helpers cover unavailable and populated directories`() {
        val unavailable = CacheStatus(directory = null, available = false, entries = 0, bytes = 0, schema = 1)
        assertContains(
            cacheActionResultTextRows(unavailable, "pruned", 0).joinToString { row -> row.second },
            "<unavailable>",
        )
        assertContains(renderCacheStatusJson(unavailable), "\"directory\":null")
        assertContains(renderCacheActionJson("clear", unavailable, "cleared", 0), "\"directory\":null")

        val available = CacheStatus(directory = "/cache", available = true, entries = 2, bytes = 10, schema = 1)
        assertContains(
            cacheActionResultTextRows(available, "cleared", 2).joinToString { row -> row.second },
            "/cache",
        )
        assertContains(renderCacheStatusJson(available), "\"directory\":\"/cache\"")
        assertContains(renderCacheActionJson("clear", available, "cleared", 2), "\"directory\":\"/cache\"")
    }

    @Test
    fun `cache byte sizes stay raw below threshold and append decimal units above`() {
        assertEquals("0", cacheByteSizeText(0))
        assertEquals("9999", cacheByteSizeText(9_999))
        assertEquals("10000 (10.00 KB)", cacheByteSizeText(10_000))
        assertEquals("1200000 (1.20 MB)", cacheByteSizeText(1_200_000))
        assertEquals("5746474 (5.75 MB)", cacheByteSizeText(5_746_474))
        assertEquals("3200000000 (3.20 GB)", cacheByteSizeText(3_200_000_000))
        assertEquals(
            "2000000000000000000 (2000.00 PB)",
            cacheByteSizeText(2_000_000_000_000_000_000L),
        )
        assertNull(humanByteSize(9_999))
        assertEquals("10.00 KB", humanByteSize(10_000))
    }

    @Test
    fun `definition and source JSON cover absent sources and diagnostics without exit codes`() {
        val query = Query.DefinitionCatalog()
        val origin = DefinitionOrigin("defs.sty", "/tex/defs.sty")
        val result =
            QueryResult.DefinitionCatalog(
                query,
                listOf(
                    QueryResult.DefinitionFile(
                        origin,
                        listOf(
                            QueryResult.DefinitionEntry(ControlSequence("a"), null, SourceExcerpt("plain")),
                            QueryResult.DefinitionEntry(ControlSequence("b"), null, null),
                        ),
                    ),
                ),
            )
        val json = renderOutput(listOf(plan(latexSession, query, result)), OutputFormat.JSON, ExitCode.SUCCESS)
        assertContains(json, "\"location\":null")
        assertContains(json, "\"source\":null")

        val diagnosticQuery = Query.Meaning(ControlSequence("missing"))
        val failure =
            QueryResult.Failure(
                diagnosticQuery,
                InspectionDiagnostic(InspectionFailureKind.NOT_FOUND, "absent", null),
            )
        val failureJson =
            renderOutput(
                listOf(plan(plainSession, diagnosticQuery, failure)),
                OutputFormat.JSON,
                ExitCode.SEMANTIC_FAILURE,
            )
        assertContains(failureJson, "\"exitCode\":null")
    }

    @Test
    fun `diagnostic summary line uses stable failure kind names`() {
        InspectionFailureKind.entries.forEach { kind ->
            val line = diagnosticSummaryLine(InspectionDiagnostic(kind, "message", null))
            assertContains(line, "failure (${kind.cliName}): message")
        }
        val line = diagnosticSummaryLine(InspectionDiagnostic(InspectionFailureKind.NOT_FOUND, "x", 1))
        assertFalse(line.contains("null"))
    }

    private fun plan(
        session: InspectionSession,
        query: Query<*>,
        result: QueryResult,
    ): ExecutedPlan =
        ExecutedPlan(
            request = InspectionRequest(BackendChoice.TEXDEF, session, listOf(query)),
            report = QueryReport(session, listOf(result)),
        )

    private fun resultKindFor(query: Query<*>): String =
        when (query) {
            is Query.Inspect -> "inspect"
            is Query.Meaning -> "meaning"
            is Query.Value -> "value"
            is Query.Origin -> "origin"
            is Query.Source -> "source"
            is Query.EnvironmentEndpoints -> "environment-endpoints"
            is Query.PGFKey -> "pgf-key"
            is Query.DefinitionCatalog -> "definition-catalog"
            is Query.ComponentMetadata -> "component-metadata"
        }
}
