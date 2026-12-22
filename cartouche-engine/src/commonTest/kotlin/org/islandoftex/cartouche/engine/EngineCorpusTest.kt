// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine

import org.islandoftex.cartouche.ComponentDependency
import org.islandoftex.cartouche.EnvironmentFileDependency
import org.islandoftex.cartouche.InputDependency
import org.islandoftex.cartouche.InspectionContext
import org.islandoftex.cartouche.InspectionSession
import org.islandoftex.cartouche.ModuleDependency
import org.islandoftex.cartouche.PackageDependency
import org.islandoftex.cartouche.ProcessCommand
import org.islandoftex.cartouche.ProcessResult
import org.islandoftex.cartouche.ProductDependency
import org.islandoftex.cartouche.QueryKind
import org.islandoftex.cartouche.QueryResult
import org.islandoftex.cartouche.TeXEngine
import org.islandoftex.cartouche.TeXTarget
import org.islandoftex.cartouche.engine.internal.EngineValueClassifier
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Exercises the engine backend against a large, resource-backed corpus. */
class EngineCorpusTest {
    private val documentAssertions = EngineCorpusDocumentAssertions()

    @Test
    fun `the corpus manifest is deterministic and complete`() {
        val cases = EngineCorpus.load()
        val identifiers = cases.map { it.id }

        assertTrue(cases.size >= MINIMUM_CASES, "Expected at least $MINIMUM_CASES corpus cases.")
        assertEquals(cases.size, identifiers.distinct().size, "Corpus IDs must be unique.")
        assertEquals(identifiers.sorted(), identifiers, "Corpus IDs must be sorted.")
    }

    @Test
    fun `the corpus covers every engine target and semantic axis`() {
        val cases = EngineCorpus.load()

        TeXEngine.entries.filter { engine -> engine != TeXEngine.LUAMETATEX }.forEach { engine ->
            listOf(
                TeXTarget.Plain(engine),
                TeXTarget.LaTeX(engine),
            ).forEach { target ->
                assertControlSequenceCoverage(cases, target)
                assertContextCoverage(cases, target)
            }
            assertLatexCoverage(cases, engine)
        }
        val context = TeXTarget.Context()
        assertControlSequenceCoverage(cases, context)
        assertContextCoverage(cases, context)
        assertTrue(
            cases.any { case ->
                case.target == context &&
                    case.dependencies.any { dependency -> dependency is ModuleDependency }
            },
            "Missing ConTeXt module coverage.",
        )
        assertTrue(
            cases.any { case ->
                case.target == context &&
                    case.dependencies.any { dependency -> dependency is EnvironmentFileDependency }
            },
            "Missing ConTeXt environment-file coverage.",
        )
        assertTrue(
            cases.any { case ->
                case.target == context &&
                    case.dependencies.any { dependency -> dependency is ProductDependency }
            },
            "Missing ConTeXt product coverage.",
        )
        assertTrue(
            cases.any { case ->
                case.target == context &&
                    case.dependencies.any { dependency -> dependency is ComponentDependency }
            },
            "Missing ConTeXt component coverage.",
        )
    }

    private fun assertControlSequenceCoverage(
        cases: List<EngineCorpusCase>,
        target: TeXTarget,
    ) {
        val kinds =
            if (target is TeXTarget.SourceCapable) {
                listOf(
                    QueryKind.MEANING,
                    QueryKind.VALUE,
                    QueryKind.ORIGIN,
                    QueryKind.SOURCE,
                )
            } else {
                listOf(QueryKind.MEANING, QueryKind.VALUE)
            }
        kinds.forEach { kind ->
            assertTrue(
                cases.any { case ->
                    case.target == target && case.query.kind == kind
                },
                "Missing $kind coverage for $target.",
            )
        }
    }

    private fun assertContextCoverage(
        cases: List<EngineCorpusCase>,
        target: TeXTarget,
    ) {
        val contexts =
            listOf(
                "before" to { context: InspectionContext<*> -> context is InspectionContext.Before },
                "after" to { context: InspectionContext<*> -> context is InspectionContext.After },
                "environment" to { context: InspectionContext<*> -> context is InspectionContext.Environment },
                "other-code" to { context: InspectionContext<*> -> context is InspectionContext.OtherCode },
            )
        contexts.forEach { (name, predicate) ->
            assertTrue(
                cases.any { case ->
                    case.target == target &&
                        case.contexts.any { context -> predicate(context) }
                },
                "Missing $name context coverage for $target.",
            )
        }
    }

    private fun assertLatexCoverage(
        cases: List<EngineCorpusCase>,
        engine: TeXEngine,
    ) {
        val latex = TeXTarget.LaTeX(engine)
        listOf(
            InspectionContext.BeforeClass,
            InspectionContext.Preamble,
        ).forEach { context ->
            assertTrue(
                cases.any { case ->
                    case.target == latex && context in case.contexts
                },
                "Missing $context coverage for $latex.",
            )
        }
        assertTrue(
            cases.any { case ->
                case.target == TeXTarget.Plain(engine) &&
                    case.dependencies.any { dependency -> dependency is InputDependency }
            },
            "Missing plain-input coverage for $engine.",
        )
        assertTrue(
            cases.any { case ->
                case.target == latex &&
                    case.dependencies.any { dependency -> dependency is PackageDependency }
            },
            "Missing package coverage for $engine.",
        )
        assertTrue(
            cases.any { case ->
                case.target == latex && !case.documentClass?.options.isNullOrEmpty()
            },
            "Missing class-option coverage for $engine.",
        )
        assertTrue(
            cases.any { case ->
                case.target == latex &&
                    case.dependencies.any { dependency ->
                        dependency is PackageDependency && dependency.options.isNotEmpty()
                    }
            },
            "Missing package-option coverage for $engine.",
        )
        assertTrue(
            cases.any { case ->
                case.target == TeXTarget.LaTeX(engine, development = true)
            },
            "Missing development-format coverage for $engine.",
        )
    }

    @Test
    fun `meaning corpus cases satisfy their expected behavior`() {
        executeGroup("meaning-")
    }

    @Test
    fun `value corpus cases satisfy their expected behavior`() {
        executeGroup("value-")
    }

    @Test
    fun `source corpus cases satisfy their expected behavior`() {
        executeGroup("source-")
    }

    @Test
    fun `origin corpus cases satisfy their expected behavior`() {
        executeGroup("origin-")
    }

    @Test
    fun `failure corpus cases satisfy their expected behavior`() {
        executeGroup("failure-")
    }

    @Test
    fun `target corpus cases satisfy their expected behavior`() {
        executeGroup("target-")
    }

    private fun executeGroup(prefix: String) {
        val cases = EngineCorpus.load().filter { it.id.startsWith(prefix) }
        assertTrue(cases.isNotEmpty(), "No corpus cases found for '$prefix'.")
        cases.forEach { case -> execute(case) }
    }

    private fun execute(case: EngineCorpusCase) {
        val fileSystem = FakeEngineFileSystem()
        val runner = FakeEngineRunner(fileSystem)
        seedFiles(case, fileSystem)
        configureAssets(case, runner)
        runner.recorderInputs = case.recorderInputs
        runner.engineOutputProvider = { command, document ->
            processResult(case, runner, command, document)
        }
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
        val session =
            InspectionSession(
                target = case.target,
                documentClass = case.documentClass,
                dependencies = case.dependencies,
                contexts = case.contexts,
            )

        val result = backend.execute(session, case.query)

        assertResult(case, fileSystem, result)
        documentAssertions.assertGeneratedDocuments(case, runner)
        documentAssertions.assertEngineCommands(case, runner)
    }

    private fun seedFiles(
        case: EngineCorpusCase,
        fileSystem: FakeEngineFileSystem,
    ) {
        case.files.forEach { file ->
            fileSystem.files[file.path] = EngineCorpus.resourceText(file.resource)
        }
    }

    private fun configureAssets(
        case: EngineCorpusCase,
        runner: FakeEngineRunner,
    ) {
        runner.kpsePaths["pdflatex-dev"] = "/formats/pdflatex-dev.fmt"
        runner.kpsePaths["dvilualatex-dev"] = "/formats/dvilualatex-dev.fmt"
        runner.kpsePaths["xelatex-dev"] = "/formats/xelatex-dev.fmt"
        runner.kpsePaths["plain.tex"] = "/tex/plain.tex"
        runner.kpsePaths["pdftex.tex"] = "/tex/pdftex.tex"
        runner.kpsePaths["luatex.tex"] = "/tex/luatex.tex"
        runner.kpsePaths["xetex.tex"] = "/tex/xetex.tex"
        case.documentClass?.let { documentClass ->
            runner.kpsePaths["${documentClass.name}.cls"] = "/tex/${documentClass.name}.cls"
        }
        case.dependencies.forEach { dependency ->
            when (dependency) {
                is PackageDependency -> {
                    runner.kpsePaths["${dependency.name}.sty"] = "/tex/${dependency.name}.sty"
                }

                is InputDependency -> {
                    runner.kpsePaths[dependency.name] = "/tex/${dependency.name}"
                    runner.kpsePaths["${dependency.name}.tex"] = "/tex/${dependency.name}.tex"
                }

                is ModuleDependency -> {
                    listOf(
                        "t-${dependency.name}.mkxl",
                        "t-${dependency.name}.mkiv",
                        "t-${dependency.name}.tex",
                        "${dependency.name}.mkxl",
                        "${dependency.name}.mkiv",
                        "${dependency.name}.tex",
                    ).forEach { candidate ->
                        runner.kpsePaths[candidate] = "/tex/$candidate"
                    }
                }

                is EnvironmentFileDependency,
                is ProductDependency,
                is ComponentDependency,
                -> {
                    val candidates =
                        if (dependency.name.endsWith(".tex")) {
                            listOf(dependency.name)
                        } else {
                            listOf(dependency.name, dependency.name + ".tex")
                        }
                    candidates.forEach { candidate ->
                        runner.kpsePaths[candidate] = "/tex/$candidate"
                    }
                }
            }
        }
    }

    private fun processResult(
        case: EngineCorpusCase,
        runner: FakeEngineRunner,
        command: ProcessCommand,
        document: String,
    ): ProcessResult {
        val identifier = protocolIdentifier(document)
        runner.writeRecorder(command)
        val combinedValue = "MEANING-BEGIN@@" in document && "VALUE-BEGIN@@" in document
        val valuePhase = "VALUE-BEGIN@@" in document
        val resource =
            when {
                combinedValue -> case.stdoutResource ?: case.valueStdoutResource
                valuePhase -> case.valueStdoutResource ?: case.stdoutResource
                else -> case.stdoutResource
            }
        val stdout =
            if (resource != null) {
                EngineCorpus.resourceText(resource).replace("{{identifier}}", identifier)
            } else {
                defaultOutput(case, identifier, valuePhase, combinedValue)
            }
        val stderr = case.stderrResource?.let(EngineCorpus::resourceText).orEmpty()
        return ProcessResult(
            exitCode = case.processExitCode,
            standardOutput = stdout,
            standardError = stderr,
        )
    }

    private fun defaultOutput(
        case: EngineCorpusCase,
        identifier: String,
        valuePhase: Boolean,
        combinedValue: Boolean,
    ): String {
        val prefix = "@@CARTOUCHE-PROTOCOL/1:$identifier:"
        val output = StringBuilder()
        case.loadedSources.forEachIndexed { index, path ->
            output.appendLine(
                "open source     > level 2, order ${index + 5}, name '$path'",
            )
        }
        if (combinedValue) {
            output.appendLine("${prefix}MEANING-BEGIN@@")
            output.appendLine("${prefix}MEANING-PAYLOAD@@${case.meaning.orEmpty()}")
            output.appendLine("${prefix}MEANING-END@@")
            val emitsValue =
                case.value != null &&
                    EngineValueClassifier.supportsCombinedValue(
                        case.query.controlSequence.name,
                        case.meaning.orEmpty(),
                    )
            if (emitsValue) {
                output.appendLine("${prefix}VALUE-BEGIN@@")
                output.appendLine("${prefix}VALUE-PAYLOAD@@${case.value.orEmpty()}")
                output.appendLine("${prefix}VALUE-END@@")
            }
        } else if (!valuePhase) {
            output.appendLine("${prefix}MEANING-BEGIN@@")
            output.appendLine("${prefix}MEANING-PAYLOAD@@${case.meaning.orEmpty()}")
            output.appendLine("${prefix}MEANING-END@@")
        } else {
            output.appendLine("${prefix}VALUE-BEGIN@@")
            output.appendLine("${prefix}VALUE-PAYLOAD@@${case.value.orEmpty()}")
            output.appendLine("${prefix}VALUE-END@@")
        }
        if (case.query.kind == QueryKind.ORIGIN || case.query.kind == QueryKind.SOURCE) {
            case.origin?.let { origin ->
                output.appendLine("${prefix}ORIGIN-FILE-BEGIN@@")
                output.appendLine("${prefix}ORIGIN-FILE-PAYLOAD@@$origin")
                output.appendLine("${prefix}ORIGIN-FILE-END@@")
            }
        }
        output.appendLine("${prefix}DONE@@")
        return output.toString()
    }

    private fun protocolIdentifier(document: String): String =
        requireNotNull(PROTOCOL_IDENTIFIER.find(document)?.groupValues?.get(1)) {
            "The generated corpus document has no protocol identifier."
        }

    private fun assertResult(
        case: EngineCorpusCase,
        fileSystem: FakeEngineFileSystem,
        result: QueryResult,
    ) {
        val failure = case.failure
        if (failure != null) {
            val actual = assertIs<QueryResult.Failure>(result, case.id)
            assertEquals(failure, actual.diagnostic.kind, case.id)
            case.messageContains?.let { expected ->
                assertTrue(
                    expected in actual.diagnostic.message,
                    "${case.id}: expected '$expected' in '${actual.diagnostic.message}'",
                )
            }
            if (case.diagnosticExitCode != null) {
                assertEquals(case.diagnosticExitCode, actual.diagnostic.exitCode, case.id)
            }
            return
        }
        when (case.query.kind) {
            QueryKind.MEANING -> {
                val actual = assertIs<QueryResult.Meaning>(result, case.id)
                assertEquals(case.meaning, actual.text, case.id)
            }

            QueryKind.VALUE -> {
                val actual = assertIs<QueryResult.Value>(result, case.id)
                assertEquals(case.value, actual.text, case.id)
            }

            QueryKind.ORIGIN -> {
                val actual = assertIs<QueryResult.Origin>(result, case.id)
                val expectedPath = case.expectedOriginPath ?: fileSystem.absolutePath(requireNotNull(case.origin))
                assertEquals(expectedPath, actual.origin.path, case.id)
                assertEquals(expectedPath.substringAfterLast('/'), actual.origin.fileName, case.id)
            }

            QueryKind.SOURCE -> {
                val actual = assertIs<QueryResult.Source>(result, case.id)
                val location = requireNotNull(actual.excerpt.location) { case.id }
                val expectedPath = case.sourcePath ?: case.expectedOriginPath
                if (expectedPath != null) {
                    assertEquals(expectedPath, location.file, case.id)
                } else {
                    val suffix = requireNotNull(case.sourcePathSuffix) { case.id }
                    assertTrue(location.file.endsWith(suffix), "${case.id}: ${location.file}")
                }
                case.sourceLine?.let { expectedLine ->
                    assertEquals(expectedLine, location.line, case.id)
                }
                assertEquals(case.sourceText, actual.excerpt.text, case.id)
            }

            else -> {
                error("${case.id}: unexpected query kind ${case.query.kind}.")
            }
        }
    }

    private companion object {
        const val MINIMUM_CASES = 227
        val PROTOCOL_IDENTIFIER = Regex("@@CARTOUCHE-PROTOCOL/1:([A-Za-z0-9]+):")
    }
}
