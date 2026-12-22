// SPDX-License-Identifier: BSD-3-Clause
@file:Suppress("LargeClass")

package org.islandoftex.cartouche.cli

import com.github.ajalt.mordant.rendering.AnsiLevel
import com.github.ajalt.mordant.terminal.TerminalRecorder
import org.islandoftex.cartouche.BackendFeature
import org.islandoftex.cartouche.ComponentDependency
import org.islandoftex.cartouche.ComponentKind
import org.islandoftex.cartouche.ControlSequence
import org.islandoftex.cartouche.DefinitionCatalogDetail
import org.islandoftex.cartouche.DefinitionCatalogScope
import org.islandoftex.cartouche.DefinitionOrigin
import org.islandoftex.cartouche.DefinitionVisibility
import org.islandoftex.cartouche.EnvironmentFileDependency
import org.islandoftex.cartouche.FactResult
import org.islandoftex.cartouche.InspectionContext
import org.islandoftex.cartouche.InspectionFailureKind
import org.islandoftex.cartouche.ModuleDependency
import org.islandoftex.cartouche.PGFKeyMode
import org.islandoftex.cartouche.PackageDependency
import org.islandoftex.cartouche.ProductDependency
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.QueryResult
import org.islandoftex.cartouche.TeXEngine
import org.islandoftex.cartouche.TeXTarget
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class CommandsTest {
    @Test
    fun `the root version option prints the supplied version`() {
        val result = testCli("--version")

        result.requireStatus(0)
        assertEquals("1.2.3", result.stdout.trim())
    }

    @Test
    fun `root help lists the agreed command tree`() {
        val result = testCli("--help")

        result.requireStatus(0)
        listOf(
            "inspect",
            "meaning",
            "value",
            "origin",
            "source",
            "definitions",
            "components",
            "environment",
            "pgf",
            "metadata",
            "request",
            "capabilities",
            "cache",
            "version",
            "repl",
            "edit",
            "completion",
        ).forEach { command -> assertContains(result.stdout, command) }
        assertContains(result.stdout, "--jobs")
        assertContains(result.stdout, "--progress")
        assertContains(result.stdout, "--animation")
        assertContains(result.stdout, "--unicode")
        assertContains(result.stdout, "--wrap")
        assertContains(result.stdout, "--no-wrap-marker")
        val subcommandHelp = testCli("meaning --help")
        subcommandHelp.requireStatus(0)
        assertContains(subcommandHelp.stdout, "--temporary-directory")
        assertFalse(subcommandHelp.stdout.contains("--tempdir"))
    }

    @Test
    fun `meaning defaults to plain TeX and the texdef backend`() {
        val executor = RecordingExecutor()

        val result = testCli("meaning section", executor = executor)

        result.requireStatus(0)
        assertContains(result.stdout, "meaning: \\section -> meaning")
        assertEquals(listOf(BackendChoice.TEXDEF), executor.ensuredBackends)
        val request = executor.requests.single()
        assertEquals(BackendChoice.TEXDEF, request.backend)
        assertEquals(TeXTarget.Plain(TeXEngine.PDF), request.session.target)
        assertEquals(listOf(Query.Meaning(ControlSequence("section"))), request.queries)
    }

    @Test
    fun `global flags work before and after the command`() {
        val before = RecordingExecutor()
        val beforeResult = testCli("--backend engine --output json meaning foo", executor = before)
        beforeResult.requireStatus(0)
        assertContains(beforeResult.stdout, "\"backend\":\"engine\"")
        assertEquals(BackendChoice.ENGINE, before.requests.single().backend)

        val after = RecordingExecutor()
        val afterResult = testCli("meaning foo --backend engine --output json --color never", executor = after)
        afterResult.requireStatus(0)
        assertContains(afterResult.stdout, "\"backend\":\"engine\"")
        assertEquals(BackendChoice.ENGINE, after.requests.single().backend)
    }

    @Test
    fun `invalid global choices and repeated global flags are usage errors`() {
        listOf(
            "--backend other meaning foo",
            "--output yaml meaning foo",
            "--color maybe meaning foo",
            "--progress maybe meaning foo",
            "--animation maybe meaning foo",
            "--unicode maybe meaning foo",
            "--wrap maybe meaning foo",
            "--progress always --progress never meaning foo",
            "--animation never --animation always meaning foo",
            "--unicode never --unicode always meaning foo",
            "--wrap never --wrap always meaning foo",
            "--jobs 0 meaning foo",
            "--jobs -1 meaning foo",
            "--jobs nope meaning foo",
            "--jobs 1 --jobs 2 meaning foo",
            "--cache-directory /tmp/a meaning foo",
            "--backend texdef --backend engine meaning foo",
            "meaning --output json --output text foo",
            "--backend",
            "--color always --color never meaning foo",
        ).forEach { arguments ->
            testCli(arguments).requireStatus(2)
        }
    }

    @Test
    fun `unicode policy flows through global options`() {
        val presentation = RecordingPresentation()
        val result =
            testCli(
                "--unicode never meaning foo",
                executor = RecordingExecutor(),
                presentation = presentation,
            )
        result.requireStatus(0)
        assertEquals(UnicodePolicy.NEVER, presentation.resultOptions.single().unicode)
        assertContains(result.stdout, "meaning: \\foo -> meaning")

        val after = RecordingPresentation()
        testCli(
            "meaning foo --unicode always",
            executor = RecordingExecutor(),
            presentation = after,
        ).requireStatus(0)
        assertEquals(UnicodePolicy.ALWAYS, after.resultOptions.single().unicode)
    }

    @Test
    fun `wrap policy flows through global options`() {
        val never = RecordingPresentation()
        testCli(
            "--wrap never meaning foo",
            executor = RecordingExecutor(),
            presentation = never,
        ).requireStatus(0)
        assertEquals(WrapPolicy.NEVER, never.resultOptions.single().wrap)

        val always = RecordingPresentation()
        testCli(
            "meaning foo --wrap always",
            executor = RecordingExecutor(),
            presentation = always,
        ).requireStatus(0)
        assertEquals(WrapPolicy.ALWAYS, always.resultOptions.single().wrap)

        val byDefault = RecordingPresentation()
        testCli(
            "meaning foo",
            executor = RecordingExecutor(),
            presentation = byDefault,
        ).requireStatus(0)
        assertEquals(WrapPolicy.AUTO, byDefault.resultOptions.single().wrap)
        assertTrue(byDefault.resultOptions.single().wrapMarker)

        val markerBefore = RecordingPresentation()
        testCli(
            "--no-wrap-marker meaning foo",
            executor = RecordingExecutor(),
            presentation = markerBefore,
        ).requireStatus(0)
        assertFalse(markerBefore.resultOptions.single().wrapMarker)

        val markerAfter = RecordingPresentation()
        testCli(
            "meaning foo --no-wrap-marker",
            executor = RecordingExecutor(),
            presentation = markerAfter,
        ).requireStatus(0)
        assertFalse(markerAfter.resultOptions.single().wrapMarker)
    }

    @Test
    fun `progress and animation policies flow through global options`() {
        val presentation = RecordingPresentation()
        val executor = RecordingExecutor()

        val result =
            testCli(
                "--progress always --animation never meaning foo",
                executor = executor,
                presentation = presentation,
            )

        result.requireStatus(0)
        assertContains(result.stdout, "meaning: \\foo -> meaning")
        assertEquals(listOf("Inspecting 1 query..."), presentation.progressMessages)
        val options = presentation.progressOptions.single()
        assertEquals(ProgressPolicy.ALWAYS, options.progress)
        assertEquals(AnimationPolicy.NEVER, options.animation)
        assertEquals(1, presentation.progressRuns)
        assertEquals(1, presentation.progressFinished)

        val afterCommand = RecordingPresentation()
        testCli(
            "meaning foo --progress never --animation always",
            executor = executor,
            presentation = afterCommand,
        ).requireStatus(0)
        assertEquals(ProgressPolicy.NEVER, afterCommand.progressOptions.single().progress)
        assertEquals(AnimationPolicy.ALWAYS, afterCommand.progressOptions.single().animation)
    }

    @Test
    fun `progress defaults to auto and reports the query count`() {
        val presentation = RecordingPresentation()
        testCli("meaning foo bar", executor = RecordingExecutor(), presentation = presentation)
            .requireStatus(0)

        assertEquals(listOf("Inspecting 2 queries..."), presentation.progressMessages)
        assertEquals(ProgressPolicy.AUTO, presentation.progressOptions.single().progress)
        assertEquals(AnimationPolicy.AUTO, presentation.progressOptions.single().animation)
    }

    @Test
    fun `presentation styles report text and cleanup runs on execution failure`() {
        val presentation = RecordingPresentation()
        val executor =
            RecordingExecutor(
                responder = { query -> failureResult(query, InspectionFailureKind.NOT_FOUND, "absent") },
            )

        val result =
            testCli(
                "--progress always meaning foo",
                executor = executor,
                presentation = presentation,
            )

        result.requireStatus(1)
        assertContains(result.stdout, "failure (not-found): absent")
        assertContains(result.stderr, "failure (not-found): absent")
        assertEquals(1, presentation.progressRuns)
        assertEquals(1, presentation.progressFinished)
        assertEquals(1, presentation.renderedResults.size)
        assertEquals(1, presentation.renderedDiagnostics.size)
        assertEquals(1, presentation.renderedDiagnostics.single().size)

        val throwingPresentation = RecordingPresentation()
        val throwingExecutor =
            RecordingExecutor().apply {
                executeFailure = CliFailureException(ExitCode.TOOL_FAILURE, "process broke")
            }
        testCli(
            "--progress always meaning foo",
            executor = throwingExecutor,
            presentation = throwingPresentation,
        ).requireStatus(4)
        assertEquals(1, throwingPresentation.progressRuns)
        assertEquals(1, throwingPresentation.progressFinished)
    }

    @Test
    fun `progress counts queries across all request plans`() {
        val presentation = RecordingPresentation()
        val json =
            """{"schemaVersion":1,"plans":[""" +
                """{"backend":"texdef","session":{"target":{"format":"plain","engine":"pdf"}},""" +
                """"queries":[{"kind":"meaning","controlSequence":"alpha"}]},""" +
                """{"backend":"texdef","session":{"target":{"format":"plain","engine":"pdf"}},""" +
                """"queries":[{"kind":"meaning","controlSequence":"beta"},""" +
                """{"kind":"meaning","controlSequence":"gamma"}]}]}"""
        val result =
            testCli(
                "request file.json",
                executor = RecordingExecutor(),
                requestLoader = RequestLoader { json },
                presentation = presentation,
            )

        result.requireStatus(0)
        assertEquals(listOf("Inspecting 3 queries (2 plans)..."), presentation.progressMessages)
        assertEquals(1, presentation.progressRuns)
        assertEquals(1, presentation.progressFinished)
    }

    @Test
    fun `edit runs its inspection through progress presentation`() {
        val presentation = RecordingPresentation()
        val executor = RecordingExecutor()
        val editor = RecordingEditorLauncher()
        val result =
            testCli(
                "--progress always edit --target latex --editor ed section",
                executor = executor,
                editorLauncher = editor,
                presentation = presentation,
            )

        result.requireStatus(0)
        assertEquals(listOf("Inspecting 2 queries..."), presentation.progressMessages)
        assertEquals(1, presentation.progressRuns)
        assertEquals(1, presentation.progressFinished)
        assertEquals(listOf("/tmp/definitions.tex"), editor.invocations.single().second)
    }

    @Test
    fun `capabilities and version use key-value presentation only for text`() {
        val presentation = RecordingPresentation()
        val executor = RecordingExecutor()
        val capabilities =
            testCli("capabilities", executor = executor, presentation = presentation)
        capabilities.requireStatus(0)
        assertContains(capabilities.stdout, "backend: texdef")
        assertEquals(listOf("Capabilities"), presentation.panelTitles)
        assertEquals(
            listOf("backend" to "texdef", "version" to "1.10", "available" to "true"),
            presentation.keyValueRows.single().take(3),
        )
        assertEquals(OutputFormat.TEXT, presentation.keyValueOptions.single().output)

        val versionPresentation = RecordingPresentation()
        val version =
            testCli(
                "version --target latex --engine lua",
                executor = executor,
                presentation = versionPresentation,
            )
        version.requireStatus(0)
        assertContains(version.stdout, "target: latex")
        assertEquals(listOf("Version"), versionPresentation.panelTitles)
        assertEquals("version" to "1.2.3", versionPresentation.keyValueRows.single().first())

        val jsonPresentation = RecordingPresentation()
        testCli(
            "--output json capabilities",
            executor = executor,
            presentation = jsonPresentation,
        ).requireStatus(0)
        assertTrue(jsonPresentation.keyValueRows.isEmpty())
        assertTrue(jsonPresentation.progressMessages.isEmpty())
    }

    @Test
    fun `completion command generates scripts for supported shells`() {
        listOf("bash", "zsh", "fish").forEach { shell ->
            val presentation = RecordingPresentation()
            val executor = RecordingExecutor()
            val result =
                testCli(
                    "completion $shell",
                    executor = executor,
                    presentation = presentation,
                )

            result.requireStatus(0)
            assertContains(result.stdout, "cartouche")
            assertContains(result.stdout, "progress")
            assertContains(result.stdout, "animation")
            assertContains(result.stdout, "unicode")
            assertContains(result.stdout, "wrap")
            assertContains(result.stdout, "no-wrap-marker")
            assertTrue(result.stdout.isNotBlank())
            assertTrue(executor.requests.isEmpty())
            assertTrue(presentation.progressMessages.isEmpty())
        }

        val help = testCli("completion --help")
        help.requireStatus(0)
        assertContains(help.stdout, "bash")
        assertContains(help.stdout, "zsh")
        assertContains(help.stdout, "fish")

        val outputs =
            listOf("bash", "zsh", "fish").map { shell ->
                testCli("completion $shell").also { result -> result.requireStatus(0) }.stdout
            }
        assertEquals(3, outputs.toSet().size)

        listOf("completion", "completion powershell").forEach { arguments ->
            testCli(arguments).requireStatus(2)
        }
    }

    @Test
    fun `jobs flow through global options`() {
        val executor = RecordingExecutor()
        val result =
            testCli(
                "--jobs 3 meaning foo",
                executor = executor,
            )

        result.requireStatus(0)
        assertEquals(3, executor.lastJobs)
        testCli("meaning --jobs 2 foo", executor = executor).requireStatus(0)
        assertEquals(2, executor.lastJobs)
        testCli("meaning foo", executor = executor).requireStatus(0)
        assertEquals(1, executor.lastJobs)
    }

    @Test
    fun `request commands forward jobs to the executor`() {
        val executor = RecordingExecutor()
        val json =
            """{"schemaVersion":1,"plans":[{"backend":"texdef","session":""" +
                """{"target":{"format":"plain","engine":"pdf"}},"queries":""" +
                """[{"kind":"meaning","controlSequence":"foo"}]}]}"""
        val result =
            testCli(
                "--jobs 2 request file.json",
                executor = executor,
                requestLoader = RequestLoader { json },
            )
        result.requireStatus(0)
        assertEquals(2, executor.lastJobs)
    }

    @Test
    fun `all context types and package options preserve caller order`() {
        val executor = RecordingExecutor()

        val result =
            testCli(
                "meaning --target latex --engine lua --development " +
                    "--class article --class-option 11pt --class-option a4paper " +
                    "--package amsmath --package-option proof --package xparse --package-option quiet " +
                    "--context environment:itemize --context before:\\\\before --context after:\\\\after " +
                    "--context other:\\\\other --context preamble --context before-class " +
                    "--tex-option=-file-line-error --tex-option=-recorder " +
                    "--temporary-directory=/tmp/cartouche foo",
                executor = executor,
            )

        result.requireStatus(0)
        val session = executor.requests.single().session
        assertEquals(TeXTarget.LaTeX(TeXEngine.LUA, development = true), session.target)
        assertEquals("article", session.documentClass?.name)
        assertEquals(listOf("11pt", "a4paper"), session.documentClass?.options)
        assertEquals(
            listOf(
                PackageDependency("amsmath", listOf("proof")),
                PackageDependency("xparse", listOf("quiet")),
            ),
            session.dependencies,
        )
        assertEquals(
            listOf(
                InspectionContext.Environment("itemize"),
                InspectionContext.Before("\\before"),
                InspectionContext.After("\\after"),
                InspectionContext.OtherCode("\\other"),
                InspectionContext.Preamble,
                InspectionContext.BeforeClass,
            ),
            session.contexts,
        )
        assertEquals(listOf("-file-line-error", "-recorder"), session.texOptions)
        assertEquals("/tmp/cartouche", session.temporaryDirectory)
    }

    @Test
    fun `tex option values that look like package flags remain exact argv`() {
        val executor = RecordingExecutor()
        val result =
            testCli(
                "meaning --target latex --tex-option --package=x --tex-option --module=y foo",
                executor = executor,
            )

        result.requireStatus(0)
        val session = executor.requests.single().session
        assertEquals(listOf("--package=x", "--module=y"), session.texOptions)
        assertTrue(session.dependencies.isEmpty())
    }

    @Test
    fun `package option order binds to the most recent package`() {
        val executor = RecordingExecutor()

        val result =
            testCli(
                "meaning --target latex --package a --package-option one " +
                    "--package b --package-option two --package-option three foo",
                executor = executor,
            )

        result.requireStatus(0)
        assertEquals(
            listOf(
                PackageDependency("a", listOf("one")),
                PackageDependency("b", listOf("two", "three")),
            ),
            executor.requests
                .single()
                .session.dependencies,
        )
    }

    @Test
    fun `plain TeX input is repeatable and requires plain target`() {
        val executor = RecordingExecutor()

        val result = testCli("meaning --input one.tex --input two.tex foo", executor = executor)
        result.requireStatus(0)
        assertEquals(
            listOf("one.tex", "two.tex"),
            executor.requests
                .single()
                .session.dependencies
                .map { it.name },
        )
        testCli("meaning --target latex --input one.tex foo").requireStatus(2)
    }

    @Test
    fun `ConTeXt options preserve interleaving and require the context target`() {
        val executor = RecordingExecutor()

        val result =
            testCli(
                "--backend engine meaning --target context --engine luametatex " +
                    "--module mymodule --environment-file myenv.tex " +
                    "--product myproduct.tex --component mycomponent.tex --module other " +
                    "--context environment:itemize --context before:\\\\before " +
                    "--context after:\\\\after --context other:\\\\other " +
                    "--tex-option=--compact --temporary-directory=/tmp/cartouche section",
                executor = executor,
            )

        result.requireStatus(0)
        val session = executor.requests.single().session
        assertEquals(TeXTarget.Context(TeXEngine.LUAMETATEX), session.target)
        assertEquals(
            listOf(
                ModuleDependency("mymodule"),
                EnvironmentFileDependency("myenv.tex"),
                ProductDependency("myproduct.tex"),
                ComponentDependency("mycomponent.tex"),
                ModuleDependency("other"),
            ),
            session.dependencies,
        )
        assertEquals(
            listOf(
                InspectionContext.Environment("itemize"),
                InspectionContext.Before("\\before"),
                InspectionContext.After("\\after"),
                InspectionContext.OtherCode("\\other"),
            ),
            session.contexts,
        )
        assertEquals(listOf("--compact"), session.texOptions)
        assertEquals("/tmp/cartouche", session.temporaryDirectory)
    }

    @Test
    fun `ConTeXt requests reject the default texdef backend before probing`() {
        val executor = RecordingExecutor()

        val result =
            testCli(
                "meaning --target context --engine luametatex foo",
                executor = executor,
            )

        result.requireStatus(2)
        assertTrue(executor.ensuredBackends.isEmpty())
        assertTrue(executor.requests.isEmpty())
    }

    @Test
    fun `invalid session option combinations are usage errors`() {
        listOf(
            "meaning --class-option 11pt foo",
            "meaning --class article foo",
            "meaning --package amsmath foo",
            "meaning --package-option proof foo",
            "meaning --development foo",
            "meaning --target latex --development --development foo",
            "meaning --target latex --package amsmath --package amsmath foo",
            "meaning --target latex --class article --class book foo",
            "meaning --temporary-directory /tmp/a --temporary-directory /tmp/b foo",
            "meaning --target nope foo",
            "meaning --engine nope foo",
            "meaning --context unknown:value foo",
            "meaning --context environment foo",
            "meaning --context before foo",
            "meaning --context after foo",
            "meaning --context other foo",
            "meaning --context preamble:value foo",
            "meaning --context before-class:value foo",
            "meaning --context environment: foo",
            "meaning --context before: foo",
            "meaning --context after: foo",
            "meaning --context other: foo",
            "meaning --target plain --context preamble foo",
            "meaning --target plain --context before-class foo",
            "meaning --temporary-directory= foo",
            "meaning --package foo",
            "meaning --target context foo",
            "meaning --target context --engine pdf foo",
            "meaning --target context --engine lua foo",
            "meaning --target context --engine xe foo",
            "meaning --target context --engine luametatex --development foo",
            "meaning --target context --engine luametatex --class article foo",
            "meaning --target context --engine luametatex --package amsmath foo",
            "meaning --target context --engine luametatex --input answers.tex foo",
            "meaning --target context --engine luametatex --context preamble foo",
            "meaning --target context --engine luametatex --context before-class foo",
            "meaning --target latex --module mymodule foo",
            "meaning --target plain --environment-file myenv.tex foo",
            "meaning --target latex --environment-file myenv.tex foo",
            "meaning --target plain --product myproduct.tex foo",
            "meaning --target latex --product myproduct.tex foo",
            "meaning --target plain --component mycomponent.tex foo",
            "meaning --target latex --component mycomponent.tex foo",
            "meaning --target plain --engine luametatex foo",
            "meaning --target latex --engine luametatex foo",
            "meaning --module mymodule foo",
            "meaning --environment-file myenv.tex foo",
        ).forEach { arguments ->
            testCli(arguments).requireStatus(2)
        }
    }

    @Test
    fun `LaTeX-only commands reject ConTeXt targets`() {
        listOf(
            "pgf resolve --target context --engine luametatex /key",
            "metadata package --target context --engine luametatex amsmath",
            "metadata class --target context --engine luametatex article",
        ).forEach { arguments ->
            val executor = RecordingExecutor()
            testCli(arguments, executor = executor).requireStatus(2)
            assertTrue(executor.requests.isEmpty())
        }
        val editExecutor = RecordingExecutor()
        testCli(
            "edit --target plain --editor ed section",
            executor = editExecutor,
            editorLauncher = RecordingEditorLauncher(),
        ).requireStatus(0)
        assertEquals(
            2,
            editExecutor.requests
                .single()
                .queries.size,
        )
    }

    @Test
    fun `multi-name commands preserve request order`() {
        val executor = RecordingExecutor()

        val result = testCli("inspect first second third", executor = executor)

        result.requireStatus(0)
        assertEquals(
            listOf("first", "second", "third"),
            executor.requests
                .single()
                .queries
                .map { assertIs<Query.Inspect>(it).controlSequence.name },
        )
    }

    @Test
    fun `meaning value origin and source produce their queries`() {
        listOf(
            Triple("meaning foo", Query.Meaning(ControlSequence("foo")), 0),
            Triple("value foo", Query.Value(ControlSequence("foo")), 0),
            Triple("origin foo", Query.Origin(ControlSequence("foo")), 0),
            Triple("source foo", Query.Source(ControlSequence("foo")), 0),
            Triple("origin --target latex foo", Query.Origin(ControlSequence("foo")), 0),
            Triple("source --target latex foo", Query.Source(ControlSequence("foo")), 0),
            Triple(
                "origin --backend engine --target context --engine luametatex foo",
                Query.Origin(ControlSequence("foo")),
                0,
            ),
            Triple(
                "source --backend engine --target context --engine luametatex foo",
                Query.Source(ControlSequence("foo")),
                0,
            ),
        ).forEach { (arguments, expected, status) ->
            val executor = RecordingExecutor()
            testCli(arguments, executor = executor).requireStatus(status)
            if (status == 0) {
                assertEquals(listOf(expected), executor.requests.single().queries)
            } else {
                assertTrue(executor.requests.isEmpty())
            }
        }
    }

    @Test
    fun `definitions options map to catalog axes and filters`() {
        val executor = RecordingExecutor()

        val result =
            testCli(
                "definitions --target latex --scope session --visibility complete --detail full " +
                    "--ignore-command foo --ignore-command bar --ignore-pattern private.*",
                executor = executor,
            )

        result.requireStatus(0)
        val query =
            assertIs<Query.DefinitionCatalog>(
                executor.requests
                    .single()
                    .queries
                    .single(),
            )
        assertEquals(DefinitionCatalogScope.SESSION, query.scope)
        assertEquals(DefinitionVisibility.COMPLETE, query.visibility)
        assertEquals(DefinitionCatalogDetail.FULL, query.detail)
        assertEquals(setOf(ControlSequence("foo"), ControlSequence("bar")), query.ignoredCommands)
        assertEquals(listOf("private.*"), query.ignoredPatterns)
        testCli("definitions --scope nope").requireStatus(2)
        testCli("definitions --visibility nope").requireStatus(2)
        testCli("definitions --detail nope").requireStatus(2)
        testCli("definitions --ignore-pattern [").requireStatus(2)
        testCli("definitions --ignore-command #foo").requireStatus(2)
        testCli("definitions --scope session --scope session").requireStatus(2)
    }

    @Test
    fun `definitions defaults match the agreed catalog defaults`() {
        val executor = RecordingExecutor()
        testCli("definitions", executor = executor).requireStatus(0)
        val query =
            assertIs<Query.DefinitionCatalog>(
                executor.requests
                    .single()
                    .queries
                    .single(),
            )
        assertEquals(DefinitionCatalogScope.SELECTED_COMPONENTS, query.scope)
        assertEquals(DefinitionVisibility.USER_LEVEL, query.visibility)
        assertEquals(DefinitionCatalogDetail.MEANINGS, query.detail)
        assertTrue(query.ignoredCommands.isEmpty())
        assertTrue(query.ignoredPatterns.isEmpty())
    }

    @Test
    fun `definitions literal search filters case-insensitively and preserves order`() {
        val executor = RecordingExecutor(responder = ::searchCatalogResult)

        val result = testCli("definitions --target latex --search ALPH", executor = executor)

        result.requireStatus(0)
        assertContains(result.stdout, "file: /tmp/definitions.tex")
        assertContains(result.stdout, "\\alpha: meaning")
        assertContains(result.stdout, "\\alphabet: meaning")
        assertFalse(result.stdout.contains("\\beta"))
        assertFalse(result.stdout.contains("gamma"))
        assertFalse(result.stdout.contains("/tmp/other.tex"))
        assertTrue(result.stdout.indexOf("\\alpha") < result.stdout.indexOf("\\alphabet"))
        val query =
            assertIs<Query.DefinitionCatalog>(
                executor.requests
                    .single()
                    .queries
                    .single(),
            )
        assertEquals(DefinitionCatalogScope.SELECTED_COMPONENTS, query.scope)
    }

    @Test
    fun `definitions regex search is case-sensitive and validates modes and patterns`() {
        val executor = RecordingExecutor(responder = ::searchCatalogResult)

        val exact = testCli("definitions --search=^alpha$ --search-mode regex", executor = executor)

        exact.requireStatus(0)
        assertContains(exact.stdout, "\\alpha: meaning")
        assertFalse(exact.stdout.contains("\\alphabet"))
        assertFalse(exact.stdout.contains("\\beta"))
        val upper =
            testCli(
                "definitions --search=^ALPHA$ --search-mode regex",
                executor = RecordingExecutor(responder = ::searchCatalogResult),
            )
        upper.requireStatus(0)
        assertContains(upper.stdout, "catalog: <empty>")
        val json =
            testCli(
                "--output json definitions --search zzz",
                executor = RecordingExecutor(responder = ::searchCatalogResult),
            )
        json.requireStatus(0)
        assertContains(json.stdout, "\"files\":[]")
        listOf(
            "definitions --search-mode regex",
            "definitions --search-mode literal",
            "definitions --search [ --search-mode regex",
            "definitions --search a --search b",
            "definitions --search a --search-mode literal --search-mode regex",
            "definitions --search a --search-mode nope",
        ).forEach { arguments ->
            val rejected = RecordingExecutor()
            testCli(arguments, executor = rejected).requireStatus(2)
            assertTrue(rejected.requests.isEmpty())
        }
    }

    @Test
    fun `components help lists only accepted component options`() {
        val help = testCli("components --help")

        help.requireStatus(0)
        listOf(
            "--target",
            "--engine",
            "--development",
            "--class",
            "--class-option",
            "--package",
            "--package-option",
            "--input",
            "--module",
            "--environment-file",
            "--product",
            "--component",
        ).forEach { option -> assertContains(help.stdout, option) }
        listOf(
            "--context",
            "--tex-option",
            "--temporary-directory",
        ).forEach { option -> assertFalse(help.stdout.contains(option)) }
    }

    @Test
    fun `components reports LaTeX selections without executing a backend`() {
        val executor =
            RecordingExecutor(available = false).apply {
                ensureFailure = CliFailureException(ExitCode.MISSING_ASSET, "should not run")
            }
        val result =
            testCli(
                "components --target latex --class article --class-option 11pt " +
                    "--package amsmath --package xparse --package-option log-declarations=false " +
                    "--backend engine --jobs 3",
                executor = executor,
            )

        result.requireStatus(0)
        assertEquals(
            """
            target: latex
            engine: pdf
            development: false
            class: article
            class-option: 11pt
            package: amsmath
            package: xparse
            package-option: log-declarations=false
            """.trimIndent(),
            result.stdout.trim(),
        )
        assertTrue(executor.ensuredBackends.isEmpty())
        assertTrue(executor.requests.isEmpty())
        assertTrue(executor.capabilityRequests.isEmpty())
    }

    @Test
    fun `components JSON mirrors session selections and null fields`() {
        val result =
            testCli(
                "--output json components --target latex --class article --class-option 11pt " +
                    "--package amsmath --package-option fleqn",
                executor = RecordingExecutor(),
            )

        result.requireStatus(0)
        assertContains(result.stdout, "\"schemaVersion\":1")
        assertContains(
            result.stdout,
            "\"target\":{\"format\":\"latex\",\"engine\":\"pdf\",\"development\":false}",
        )
        assertContains(
            result.stdout,
            "\"documentClass\":{\"name\":\"article\",\"options\":[\"11pt\"]}",
        )
        assertContains(
            result.stdout,
            "\"dependencies\":[{\"kind\":\"package\",\"name\":\"amsmath\",\"options\":[\"fleqn\"]}]",
        )
        assertFalse(result.stdout.contains("\"backend\""))
        assertFalse(result.stdout.contains("\"exitCode\""))
    }

    @Test
    fun `components reports plain and ConTeXt selections in declaration order`() {
        val plain = testCli("components --input answers.tex --input more.tex")
        plain.requireStatus(0)
        assertEquals(
            "target: plain\nengine: pdf\ndevelopment: false\ninput: answers.tex\ninput: more.tex",
            plain.stdout.trim(),
        )
        val plainJson = testCli("--output json components --input answers.tex")
        plainJson.requireStatus(0)
        assertContains(plainJson.stdout, "\"documentClass\":null")
        assertContains(
            plainJson.stdout,
            "\"dependencies\":[{\"kind\":\"input\",\"path\":\"answers.tex\"}]",
        )
        val context =
            testCli(
                "components --target context --engine luametatex --module mymodule " +
                    "--environment-file myenv.tex --product myproduct.tex " +
                    "--component mycomponent.tex",
            )
        context.requireStatus(0)
        assertEquals(
            """
            target: context
            engine: luametatex
            development: false
            module: mymodule
            environment-file: myenv.tex
            product: myproduct.tex
            component: mycomponent.tex
            """.trimIndent(),
            context.stdout.trim(),
        )
        val contextJson =
            testCli(
                "--output json components --target context --engine luametatex " +
                    "--module mymodule --environment-file myenv.tex",
            )
        contextJson.requireStatus(0)
        assertContains(contextJson.stdout, "\"kind\":\"module\",\"name\":\"mymodule\"")
        assertContains(contextJson.stdout, "\"kind\":\"environment-file\",\"name\":\"myenv.tex\"")
        val empty = testCli("components")
        empty.requireStatus(0)
        assertEquals("target: plain\nengine: pdf\ndevelopment: false", empty.stdout.trim())
    }

    @Test
    fun `components rejects invalid selections and non-component options`() {
        listOf(
            "components --target plain --class article",
            "components --target plain --package amsmath",
            "components --target latex --input answers.tex",
            "components --target latex --module mymodule",
            "components --target context --module mymodule",
            "components --target context --engine luametatex --development",
            "components --target latex --class-option 11pt",
            "components --target latex --class article --class report",
            "components --target latex --package amsmath --package amsmath",
            "components --target latex --package-option fleqn",
            "components --target latex --context environment:itemize",
            "components --target latex --tex-option=-foo",
            "components --target latex --temporary-directory /tmp/cartouche",
        ).forEach { arguments ->
            val executor = RecordingExecutor()
            testCli(arguments, executor = executor).requireStatus(2)
            assertTrue(executor.ensuredBackends.isEmpty())
            assertTrue(executor.requests.isEmpty())
            assertTrue(executor.capabilityRequests.isEmpty())
        }
    }

    @Test
    fun `components renders through the shared presentation panel`() {
        val presentation = RecordingPresentation()
        val executor = RecordingExecutor()

        val result =
            testCli(
                "components --target latex --package amsmath",
                executor = executor,
                presentation = presentation,
            )

        result.requireStatus(0)
        assertEquals(listOf("Components"), presentation.panelTitles)
        assertEquals(
            listOf(
                "target" to "latex",
                "engine" to "pdf",
                "development" to "false",
                "package" to "amsmath",
            ),
            presentation.keyValueRows.single(),
        )
        assertTrue(presentation.renderedResults.isEmpty())
        assertTrue(presentation.renderedTexts.isEmpty())
    }

    @Test
    fun `environment and PGF resolve build their queries`() {
        val environmentExecutor = RecordingExecutor()
        testCli("environment quote", executor = environmentExecutor).requireStatus(0)
        assertEquals(
            listOf(Query.EnvironmentEndpoints("quote")),
            environmentExecutor.requests.single().queries,
        )

        val pgfExecutor = RecordingExecutor()
        testCli("pgf resolve --target latex --mode exact /tikz/draw", executor = pgfExecutor).requireStatus(0)
        assertEquals(
            listOf(Query.PGFKey("/tikz/draw", PGFKeyMode.EXACT)),
            pgfExecutor.requests.single().queries,
        )
        testCli("pgf resolve /tikz/draw").requireStatus(2)
        testCli("pgf resolve --target latex --mode nope /tikz/draw").requireStatus(2)
        testCli("pgf resolve --target latex --mode common --mode exact /tikz/draw").requireStatus(2)
        testCli("pgf").requireStatus(2)
    }

    @Test
    fun `metadata package and class preserve names and require LaTeX`() {
        val packageExecutor = RecordingExecutor()
        testCli("metadata package --target latex first second", executor = packageExecutor).requireStatus(0)
        assertEquals(
            listOf(
                Query.ComponentMetadata("first", ComponentKind.PACKAGE),
                Query.ComponentMetadata("second", ComponentKind.PACKAGE),
            ),
            packageExecutor.requests.single().queries,
        )

        val classExecutor = RecordingExecutor()
        testCli("metadata class --target latex article book", executor = classExecutor).requireStatus(0)
        assertEquals(
            listOf(
                Query.ComponentMetadata("article", ComponentKind.CLASS),
                Query.ComponentMetadata("book", ComponentKind.CLASS),
            ),
            classExecutor.requests.single().queries,
        )
        testCli("metadata package first").requireStatus(2)
        testCli("metadata class article", executor = classExecutor).requireStatus(2)
        testCli("metadata").requireStatus(2)
    }

    @Test
    fun `metadata product and component preserve names and require ConTeXt`() {
        val productExecutor = RecordingExecutor()
        testCli(
            "metadata product --backend engine --target context --engine luametatex first second",
            executor = productExecutor,
        ).requireStatus(0)
        assertEquals(
            listOf(
                Query.ComponentMetadata("first", ComponentKind.PRODUCT),
                Query.ComponentMetadata("second", ComponentKind.PRODUCT),
            ),
            productExecutor.requests.single().queries,
        )

        val componentExecutor = RecordingExecutor()
        testCli(
            "metadata component --backend engine --target context --engine luametatex one two",
            executor = componentExecutor,
        ).requireStatus(0)
        assertEquals(
            listOf(
                Query.ComponentMetadata("one", ComponentKind.COMPONENT),
                Query.ComponentMetadata("two", ComponentKind.COMPONENT),
            ),
            componentExecutor.requests.single().queries,
        )
        testCli("metadata product first").requireStatus(2)
        testCli("metadata component --target latex first").requireStatus(2)
        testCli("metadata product --backend engine --target context --engine luametatex first").requireStatus(0)
    }

    @Test
    fun `the capabilities command reports API capabilities in text and JSON`() {
        val executor = RecordingExecutor()

        val text = testCli("capabilities", executor = executor)
        text.requireStatus(0)
        assertContains(text.stdout, "backend: texdef")
        assertContains(text.stdout, "features: session-catalog, temporary-directory")
        assertFalse(text.stdout.contains("plain-origin"))

        val json = testCli("--output json capabilities", executor = executor)
        json.requireStatus(0)
        assertContains(json.stdout, "\"backendName\":\"texdef\"")
        assertContains(json.stdout, "\"schemaVersion\":1")
        assertFalse(json.stdout.contains("PLAIN_ORIGIN"))
        assertEquals(listOf(BackendChoice.TEXDEF, BackendChoice.TEXDEF), executor.capabilityRequests)
        testCli("capabilities --package amsmath").requireStatus(2)
    }

    @Test
    fun `the capabilities command handles empty capability sets`() {
        val capabilities =
            defaultCapabilities().copy(
                formats = emptySet(),
                engines = emptySet(),
                queries = emptySet(),
                features = emptySet(),
                available = false,
            )
        val result = testCli("capabilities", executor = RecordingExecutor(capabilities = capabilities))
        result.requireStatus(0)
        assertContains(result.stdout, "available: false")
        assertContains(result.stdout, "formats: <none>")
        assertContains(result.stdout, "engines: <none>")
        assertContains(result.stdout, "queries: <none>")
        assertContains(result.stdout, "features: <none>")
    }

    @Test
    fun `the version command reports version target and backend`() {
        val executor = RecordingExecutor()
        val text = testCli("version --target latex --engine lua --development", executor = executor)
        text.requireStatus(0)
        assertContains(text.stdout, "version: 1.2.3")
        assertContains(text.stdout, "backend: texdef")
        assertContains(text.stdout, "backend-version: 1.10")
        assertContains(text.stdout, "target: latex")
        assertContains(text.stdout, "engine: lua")

        val json = testCli("--output json version", executor = executor)
        json.requireStatus(0)
        assertContains(json.stdout, "\"version\":\"1.2.3\"")
        assertContains(json.stdout, "\"target\":\"plain\"")
        assertContains(json.stdout, "\"engine\":\"pdf\"")

        val contextText = testCli("version --target context --engine luametatex", executor = executor)
        contextText.requireStatus(0)
        assertContains(contextText.stdout, "target: context")
        assertContains(contextText.stdout, "engine: luametatex")

        val contextJson =
            testCli("--output json version --target context --engine luametatex", executor = executor)
        contextJson.requireStatus(0)
        assertContains(contextJson.stdout, "\"target\":\"context\"")
        assertContains(contextJson.stdout, "\"engine\":\"luametatex\"")

        listOf(
            "version --target nope",
            "version --engine nope",
            "version --target plain --development",
            "version --development --development",
            "version --package amsmath",
            "version --target context",
            "version --target context --engine luametatex --development",
        ).forEach { arguments ->
            testCli(arguments).requireStatus(2)
        }
    }

    @Test
    fun `backend availability and execution failures map to exit codes`() {
        val unavailable = RecordingExecutor(available = false)
        val missing = testCli("meaning foo", executor = unavailable)
        missing.requireStatus(3)
        assertContains(missing.stderr, "unavailable")

        val ensureFailure =
            RecordingExecutor().apply {
                ensureFailure = CliFailureException(ExitCode.MISSING_ASSET, "cannot start")
            }
        val ensureResult = testCli("meaning foo", executor = ensureFailure)
        ensureResult.requireStatus(3)
        assertContains(ensureResult.stderr, "cannot start")

        val executeFailure =
            RecordingExecutor().apply {
                executeFailure = CliFailureException(ExitCode.TOOL_FAILURE, "process broke")
            }
        val executeResult = testCli("meaning foo", executor = executeFailure)
        executeResult.requireStatus(4)
        assertContains(executeResult.stderr, "process broke")
    }

    @Test
    fun `semantic failures produce report output and diagnostic summaries`() {
        val executor =
            RecordingExecutor(
                responder = { query -> failureResult(query, InspectionFailureKind.NOT_FOUND, "absent") },
            )
        val text = testCli("meaning foo", executor = executor)
        text.requireStatus(1)
        assertContains(text.stdout, "failure (not-found): absent")
        assertContains(text.stderr, "failure (not-found): absent")

        val json = testCli("--output json meaning foo", executor = executor)
        json.requireStatus(1)
        assertContains(json.stdout, "\"status\":\"failure\"")
        assertContains(json.stdout, "\"exitCode\":1")
        assertFalse(json.stderr.contains("absent"))
    }

    @Test
    fun `interactive semantic failures render once without a duplicate stderr panel`() {
        val recorder =
            TerminalRecorder(
                ansiLevel = AnsiLevel.NONE,
                width = 80,
                height = 24,
                hyperlinks = false,
                outputInteractive = true,
                inputInteractive = true,
                supportsAnsiCursor = false,
            )
        val executor =
            RecordingExecutor(
                responder = { query -> failureResult(query, InspectionFailureKind.NOT_FOUND, "absent") },
            )
        val result =
            testCli(
                "--color never --unicode always --progress never meaning foo",
                executor = executor,
                presentation = MordantCliPresentation(terminalInterface = recorder),
            )

        result.requireStatus(1)
        assertContains(result.stdout, "╭─ ✗ Failure ")
        assertContains(result.stdout, "failure (not-found): absent")
        assertFalse(result.stdout.contains("failure (not-found): absent\nfailure (not-found): absent"))
        assertEquals("", result.stderr)
    }

    @Test
    fun `capabilities failures map to exit codes`() {
        val executor =
            object : InspectionExecutor by RecordingExecutor() {
                override fun capabilities(backend: BackendChoice): org.islandoftex.cartouche.BackendCapabilities =
                    throw CliFailureException(ExitCode.TOOL_FAILURE, "capability failure")
            }
        val result = testCli("capabilities", executor = executor)
        result.requireStatus(4)
        assertContains(result.stderr, "capability failure")
    }

    @Test
    fun `unknown command and missing arguments are usage errors`() {
        testCli("unknown-command").requireStatus(2)
        testCli("meaning").requireStatus(2)
        testCli("environment").requireStatus(2)
        testCli("metadata package --target latex").requireStatus(2)
    }

    @Test
    fun `inspect reports unsupported facts without failing`() {
        val executor =
            RecordingExecutor(
                responder = { query ->
                    val inspect = assertIs<Query.Inspect>(query)
                    QueryResult.Inspect(
                        query = inspect,
                        meaning = FactResult.Success("meaning"),
                        value = FactResult.Unsupported("value unavailable"),
                        origin = FactResult.Unsupported("origin unavailable"),
                        source = FactResult.Success(sourceExcerpt()),
                    )
                },
            )
        val result = testCli("inspect foo", executor = executor)
        result.requireStatus(0)
        assertContains(result.stdout, "value: unsupported (value unavailable)")
        assertContains(result.stdout, "origin: unsupported (origin unavailable)")
    }

    @Test
    fun `inspect reports a not-applicable value without failing`() {
        val executor =
            RecordingExecutor(
                responder = { query ->
                    val inspect = assertIs<Query.Inspect>(query)
                    QueryResult.Inspect(
                        query = inspect,
                        meaning = FactResult.Success("macro:->\\par"),
                        value = FactResult.NotApplicable("control sequence does not define a value."),
                        origin = FactResult.Success(definitionOrigin()),
                        source = FactResult.Success(sourceExcerpt()),
                    )
                },
            )
        val result = testCli("inspect par", executor = executor)
        result.requireStatus(0)
        assertContains(
            result.stdout,
            "value: not applicable (control sequence does not define a value.)",
        )
        assertContains(result.stdout, "meaning: macro:->\\par")

        val json = testCli("--output json inspect par", executor = executor)
        json.requireStatus(0)
        assertContains(json.stdout, "\"status\":\"success\"")
        assertContains(
            json.stdout,
            "\"value\":{\"status\":\"not-applicable\"," +
                "\"message\":\"control sequence does not define a value.\"}",
        )
    }

    @Test
    fun `JSON rendering covers every result type`() {
        val executor = RecordingExecutor()
        val result = testCli("--output json inspect foo", executor = executor)
        result.requireStatus(0)
        assertContains(result.stdout, "\"schemaVersion\":1")
        assertContains(result.stdout, "\"status\":\"success\"")
        assertContains(result.stdout, "\"query\":{\"kind\":\"inspect\",\"controlSequence\":\"\\\\foo\"}")

        val catalog = testCli("--output json definitions --target latex --package x", executor = executor)
        catalog.requireStatus(0)
        assertContains(catalog.stdout, "\"kind\":\"definition-catalog\"")
        assertContains(catalog.stdout, "\"files\":[")

        val metadata = testCli("--output json metadata package --target latex x", executor = executor)
        metadata.requireStatus(0)
        assertContains(metadata.stdout, "\"kind\":\"component-metadata\"")
        assertContains(metadata.stdout, "\"version\":\"1.0\"")

        val pgf = testCli("--output json pgf resolve --target latex /key", executor = executor)
        pgf.requireStatus(0)
        assertContains(pgf.stdout, "\"kind\":\"pgf-key\"")

        val environment = testCli("--output json environment quote", executor = executor)
        environment.requireStatus(0)
        assertContains(environment.stdout, "\"kind\":\"environment-endpoints\"")
    }

    private fun searchCatalogResult(query: Query<*>): QueryResult {
        val catalogQuery = assertIs<Query.DefinitionCatalog>(query)
        return QueryResult.DefinitionCatalog(
            query = catalogQuery,
            files =
                listOf(
                    QueryResult.DefinitionFile(
                        origin = definitionOrigin(),
                        definitions =
                            listOf(
                                QueryResult.DefinitionEntry(
                                    ControlSequence("alpha"),
                                    "meaning",
                                    null,
                                ),
                                QueryResult.DefinitionEntry(
                                    ControlSequence("alphabet"),
                                    "meaning",
                                    null,
                                ),
                                QueryResult.DefinitionEntry(
                                    ControlSequence("beta"),
                                    "meaning",
                                    null,
                                ),
                            ),
                    ),
                    QueryResult.DefinitionFile(
                        origin = DefinitionOrigin("other.tex", "/tmp/other.tex"),
                        definitions =
                            listOf(
                                QueryResult.DefinitionEntry(
                                    ControlSequence("gamma"),
                                    "meaning",
                                    null,
                                ),
                            ),
                    ),
                ),
        )
    }
}
