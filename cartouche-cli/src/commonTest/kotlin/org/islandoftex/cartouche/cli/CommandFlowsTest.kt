// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cli

import org.islandoftex.cartouche.ComponentDependency
import org.islandoftex.cartouche.ComponentKind
import org.islandoftex.cartouche.ControlSequence
import org.islandoftex.cartouche.EnvironmentFileDependency
import org.islandoftex.cartouche.InspectionFailureKind
import org.islandoftex.cartouche.ModuleDependency
import org.islandoftex.cartouche.ProductDependency
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.QueryResult
import org.islandoftex.cartouche.TeXTarget
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CommandFlowsTest {
    @Test
    fun `request documents select backend and plans without backend flag`() {
        val executor = RecordingExecutor()
        val json =
            """
            {
              "schemaVersion": 1,
              "plans": [
                {
                  "backend": "texdef",
                  "session": {"target": {"format": "plain", "engine": "pdf"}},
                  "queries": [{"kind": "meaning", "controlSequence": "foo"}]
                },
                {
                  "backend": "engine",
                  "session": {"target": {"format": "latex", "engine": "lua"}},
                  "queries": [{"kind": "value", "controlSequence": "bar"}]
                }
              ]
            }
            """.trimIndent()
        val loader =
            object : RequestLoader {
                override fun load(path: String): String {
                    assertEquals("plan.json", path)
                    return json
                }
            }

        val result = testCli("request plan.json --output json", executor = executor, requestLoader = loader)

        result.requireStatus(0)
        assertEquals(listOf(BackendChoice.TEXDEF, BackendChoice.ENGINE), executor.ensuredBackends)
        assertEquals(
            listOf(BackendChoice.TEXDEF, BackendChoice.ENGINE),
            executor.requests.map { it.backend },
        )
        assertEquals(Query.Meaning(ControlSequence("foo")), executor.requests[0].queries.single())
        assertEquals(Query.Value(ControlSequence("bar")), executor.requests[1].queries.single())
        assertContains(result.stdout, "\"plans\":[")
    }

    @Test
    fun `request documents reject texdef ConTeXt plans before probing`() {
        val executor = RecordingExecutor()
        val json =
            """
            {
              "schemaVersion": 1,
              "plans": [{
                "backend": "texdef",
                "session": {"target": {"format": "context", "engine": "luametatex"}},
                "queries": [{"kind": "meaning", "controlSequence": "section"}]
              }]
            }
            """.trimIndent()

        val result =
            testCli(
                "request plan.json",
                executor = executor,
                requestLoader = RequestLoader { path -> json },
            )

        result.requireStatus(2)
        assertTrue(executor.ensuredBackends.isEmpty())
        assertTrue(executor.requests.isEmpty())
    }

    @Test
    @Suppress("LongMethod")
    fun `request documents decode ConTeXt plans with the engine backend`() {
        val executor = RecordingExecutor()
        val json =
            """
            {
              "schemaVersion": 1,
              "plans": [{
                "backend": "engine",
                "session": {
                  "target": {"format": "context", "engine": "luametatex"},
                  "dependencies": [
                    {"kind": "module", "name": "mymodule"},
                    {"kind": "environment-file", "name": "myenv.tex"},
                    {"kind": "product", "name": "myproduct.tex"},
                    {"kind": "component", "name": "mycomponent.tex"}
                  ],
                  "contexts": [
                    {"kind": "environment", "name": "itemize"},
                    {"kind": "before", "code": "\\before"},
                    {"kind": "after", "code": "\\after"},
                    {"kind": "other", "code": "\\other"}
                  ]
                },
                "queries": [
                  {"kind": "meaning", "controlSequence": "section"},
                  {"kind": "environment-endpoints", "environmentName": "itemize"},
                  {"kind": "component-metadata", "componentKind": "product", "name": "myproduct"},
                  {"kind": "component-metadata", "componentKind": "component", "name": "mycomponent"}
                ]
              }]
            }
            """.trimIndent()

        val result =
            testCli(
                "request plan.json --output json",
                executor = executor,
                requestLoader =
                    RequestLoader { path ->
                        assertEquals("plan.json", path)
                        json
                    },
            )

        result.requireStatus(0)
        val request = executor.requests.single()
        assertEquals(BackendChoice.ENGINE, request.backend)
        assertEquals(TeXTarget.Context(), request.session.target)
        assertEquals(
            listOf(
                ModuleDependency("mymodule"),
                EnvironmentFileDependency("myenv.tex"),
                ProductDependency("myproduct.tex"),
                ComponentDependency("mycomponent.tex"),
            ),
            request.session.dependencies,
        )
        assertContains(result.stdout, "\"format\":\"context\"")
        assertContains(result.stdout, "\"engine\":\"luametatex\"")
        assertEquals(
            listOf(
                Query.Meaning(ControlSequence("section")),
                Query.EnvironmentEndpoints("itemize"),
                Query.ComponentMetadata("myproduct", ComponentKind.PRODUCT),
                Query.ComponentMetadata("mycomponent", ComponentKind.COMPONENT),
            ),
            request.queries,
        )
        assertContains(result.stdout, "\"kind\":\"module\"")
        assertContains(result.stdout, "\"kind\":\"environment-file\"")
        assertContains(result.stdout, "\"kind\":\"product\"")
        assertContains(result.stdout, "\"kind\":\"component\"")
    }

    @Test
    fun `request rejects a global backend flag and propagates loader failures`() {
        testCli("--backend texdef request file.json").requireStatus(2)
        testCli("request --package amsmath file.json").requireStatus(2)
        val loaderFailure =
            RequestLoader {
                throw CliFailureException(
                    ExitCode.MISSING_ASSET,
                    "The request document could not be read.",
                )
            }
        val missing = testCli("request file.json", requestLoader = loaderFailure)
        missing.requireStatus(3)
        assertContains(missing.stderr, "could not be read")

        val malformed = testCli("request file.json", requestLoader = RequestLoader { "{not json" })
        malformed.requireStatus(2)
        assertContains(malformed.stderr, "not valid JSON")
    }

    @Test
    fun `request validates backend availability after document decoding`() {
        val executor = RecordingExecutor(available = false)
        val valid =
            """
            {"schemaVersion":1,"plans":[{"backend":"engine",
            "session":{"target":{"format":"plain","engine":"pdf"}},
            "queries":[{"kind":"meaning","controlSequence":"foo"}]}]}
            """.trimIndent()
        val result = testCli("request file.json", executor = executor, requestLoader = RequestLoader { valid })
        result.requireStatus(3)
        assertContains(result.stderr, "unavailable")

        val malformedWithUnavailable =
            testCli("request file.json", executor = executor, requestLoader = RequestLoader { "{}" })
        malformedWithUnavailable.requireStatus(2)
    }

    @Test
    fun `edit supports ConTeXt source-capable targets`() {
        val executor = RecordingExecutor()
        val launcher = RecordingEditorLauncher()

        val result =
            testCli(
                "edit --backend engine --target context --engine luametatex --editor ed foo",
                executor = executor,
                editorLauncher = launcher,
            )

        result.requireStatus(0)
        assertEquals(
            listOf(
                Query.Origin(ControlSequence("foo")),
                Query.Source(ControlSequence("foo")),
            ),
            executor.requests.single().queries,
        )
        assertEquals(
            "/tmp/definitions.tex",
            launcher.invocations
                .single()
                .second
                .last(),
        )
    }

    @Test
    fun `edit launches the selected editor with source path and arguments`() {
        val executor = RecordingExecutor()
        val launcher = RecordingEditorLauncher()
        val result =
            testCli(
                "edit --target latex --editor vim --editor-argument -p --editor-argument=--wait first second",
                executor = executor,
                editorLauncher = launcher,
            )

        result.requireStatus(0)
        assertEquals(
            listOf(
                "vim" to listOf("-p", "--wait", "/tmp/definitions.tex"),
                "vim" to listOf("-p", "--wait", "/tmp/definitions.tex"),
            ),
            launcher.invocations,
        )
        assertEquals(
            4,
            executor.requests
                .single()
                .queries.size,
        )
    }

    @Test
    fun `edit preserves editor arguments that look like package flags`() {
        val executor = RecordingExecutor()
        val launcher = RecordingEditorLauncher()
        val result =
            testCli(
                "edit --target latex --editor vim --editor-argument --package=x first",
                executor = executor,
                editorLauncher = launcher,
            )

        result.requireStatus(0)
        assertEquals(
            listOf("--package=x", "/tmp/definitions.tex"),
            launcher.invocations.single().second,
        )
        assertTrue(
            executor.requests
                .single()
                .session.dependencies
                .isEmpty(),
        )
    }

    @Test
    fun `edit uses VISUAL then EDITOR and reports errors`() {
        val executor = RecordingExecutor()
        val visualLauncher = RecordingEditorLauncher()
        testCli(
            "edit --target latex foo",
            executor = executor,
            editorLauncher = visualLauncher,
            environment = MapCliEnvironment(mapOf("VISUAL" to "vis", "EDITOR" to "ed")),
        ).requireStatus(0)
        assertEquals("vis", visualLauncher.invocations.single().first)

        val editorLauncher = RecordingEditorLauncher()
        testCli(
            "edit --target latex foo",
            executor = executor,
            editorLauncher = editorLauncher,
            environment = MapCliEnvironment(mapOf("EDITOR" to "ed")),
        ).requireStatus(0)
        assertEquals("ed", editorLauncher.invocations.single().first)

        val blankVisualLauncher = RecordingEditorLauncher()
        testCli(
            "edit --target latex foo",
            executor = executor,
            editorLauncher = blankVisualLauncher,
            environment = MapCliEnvironment(mapOf("VISUAL" to "  ", "EDITOR" to "ed")),
        ).requireStatus(0)
        assertEquals("ed", blankVisualLauncher.invocations.single().first)

        val noEditorExecutor = RecordingExecutor()
        val noEditor =
            testCli(
                "edit --target latex foo",
                executor = noEditorExecutor,
                environment = EmptyCliEnvironment,
            )
        noEditor.requireStatus(2)
        assertContains(noEditor.stderr, "No editor")
        assertTrue(noEditorExecutor.ensuredBackends.isEmpty())
        assertTrue(noEditorExecutor.requests.isEmpty())

        val duplicateEditorExecutor = RecordingExecutor()
        val duplicateEditor =
            testCli(
                "edit --target latex --editor one --editor two foo",
                executor = duplicateEditorExecutor,
                environment = MapCliEnvironment(mapOf("EDITOR" to "ed")),
            )
        duplicateEditor.requireStatus(2)
        assertTrue(duplicateEditorExecutor.ensuredBackends.isEmpty())
        assertTrue(duplicateEditorExecutor.requests.isEmpty())

        val plainLauncher = RecordingEditorLauncher()
        testCli(
            "edit foo",
            executor = executor,
            editorLauncher = plainLauncher,
            environment = MapCliEnvironment(mapOf("EDITOR" to "ed")),
        ).requireStatus(0)
        assertEquals("ed", plainLauncher.invocations.single().first)
        testCli("edit --target latex --editor ed #foo").requireStatus(2)
    }

    @Test
    fun `edit reports editor failure and missing source location`() {
        val failingLauncher = RecordingEditorLauncher(exitCode = 9)
        val failing =
            testCli(
                "edit --target latex --editor ed foo",
                executor = RecordingExecutor(),
                editorLauncher = failingLauncher,
            )
        failing.requireStatus(4)
        assertContains(failing.stderr, "exited with status 9")

        val noSourceExecutor =
            RecordingExecutor(
                responder = { query ->
                    if (query is Query.Origin || query is Query.Source) {
                        failureResult(query)
                    } else {
                        successfulResult(query)
                    }
                },
            )
        val noSource =
            testCli(
                "edit --target latex --editor ed foo",
                executor = noSourceExecutor,
                editorLauncher = RecordingEditorLauncher(),
                environment = MapCliEnvironment(mapOf("EDITOR" to "ed")),
            )
        noSource.requireStatus(1)
        assertContains(noSource.stderr, "absent")

        val nonFailureExecutor =
            RecordingExecutor(
                responder = { query ->
                    if (query is Query.Origin || query is Query.Source) {
                        QueryResult.Meaning(Query.Meaning(ControlSequence("foo")), "meaning")
                    } else {
                        successfulResult(query)
                    }
                },
            )
        val semanticFailure =
            testCli(
                "edit --target latex --editor ed foo",
                executor = nonFailureExecutor,
                editorLauncher = RecordingEditorLauncher(),
                environment = MapCliEnvironment(mapOf("EDITOR" to "ed")),
            )
        semanticFailure.requireStatus(1)
        assertContains(semanticFailure.stderr, "No source location was found")
    }

    @Test
    fun `edit falls back to source location`() {
        val sourcePathExecutor =
            RecordingExecutor(
                responder = { query ->
                    when (query) {
                        is Query.Origin -> {
                            failureResult(query)
                        }

                        is Query.Source -> {
                            QueryResult.Source(
                                query,
                                org.islandoftex.cartouche.SourceExcerpt(
                                    text = "source",
                                    location =
                                        org.islandoftex.cartouche.SourceLocation(
                                            "/tmp/from-source.tex",
                                            3,
                                        ),
                                ),
                            )
                        }

                        else -> {
                            successfulResult(query)
                        }
                    }
                },
            )
        val sourcePathLauncher = RecordingEditorLauncher()
        testCli(
            "edit --target latex --editor ed foo",
            executor = sourcePathExecutor,
            editorLauncher = sourcePathLauncher,
            environment = MapCliEnvironment(mapOf("EDITOR" to "ed")),
        ).requireStatus(0)
        assertEquals(
            "/tmp/from-source.tex",
            sourcePathLauncher.invocations
                .single()
                .second
                .last(),
        )
    }

    @Test
    fun `edit preserves diagnostic exit codes`() {
        val diagnosticExecutor =
            RecordingExecutor(
                responder = { query ->
                    when (query) {
                        is Query.Origin -> {
                            failureResult(query, InspectionFailureKind.MISSING_ASSET, "missing", 1)
                        }

                        is Query.Source -> {
                            failureResult(query, InspectionFailureKind.NOT_FOUND, "absent")
                        }

                        else -> {
                            successfulResult(query)
                        }
                    }
                },
            )
        val diagnostic =
            testCli(
                "edit --target latex --editor ed foo",
                executor = diagnosticExecutor,
                editorLauncher = RecordingEditorLauncher(),
                environment = MapCliEnvironment(mapOf("EDITOR" to "ed")),
            )
        diagnostic.requireStatus(3)
        assertContains(diagnostic.stderr, "missing")
    }
}
