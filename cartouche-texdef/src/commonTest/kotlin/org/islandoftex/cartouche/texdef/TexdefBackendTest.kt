// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.texdef

import org.islandoftex.cartouche.BackendFeature
import org.islandoftex.cartouche.ComponentKind
import org.islandoftex.cartouche.ControlSequence
import org.islandoftex.cartouche.DefinitionCatalogScope
import org.islandoftex.cartouche.DocumentClass
import org.islandoftex.cartouche.FactResult
import org.islandoftex.cartouche.InputDependency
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
import org.islandoftex.cartouche.TeXEngine
import org.islandoftex.cartouche.TeXFormat
import org.islandoftex.cartouche.TeXTarget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class TexdefBackendTest {
    @Test
    fun `a plain origin reports unsupported before running texdef`() {
        val runner = RecordingRunner()
        val backend = TexdefBackend(runner)

        val result =
            backend.execute(
                session(TeXTarget.Plain()),
                Query.Origin(ControlSequence("section")),
            )

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.UNSUPPORTED, failure.diagnostic.kind)
        assertTrue(failure.diagnostic.message.contains("first-party engine"))
        assertEquals(0, runner.callCount)
    }

    @Test
    fun `a ConTeXt session is rejected without running texdef`() {
        val runner = RecordingRunner()
        val backend = TexdefBackend(runner)

        val failure =
            assertFailsWith<InvalidRequestException> {
                backend.execute(
                    session(TeXTarget.Context()),
                    Query.Meaning(ControlSequence("section")),
                )
            }

        assertTrue(failure.message.orEmpty().contains("does not support ConTeXt"))
        assertEquals(0, runner.callCount)
    }

    @Test
    fun `LaTeX sessions reject ConTeXt metadata kinds before running texdef`() {
        val runner = RecordingRunner()
        val backend = TexdefBackend(runner)

        listOf(ComponentKind.PRODUCT, ComponentKind.COMPONENT).forEach { kind ->
            assertFailsWith<InvalidRequestException> {
                backend.execute(
                    session(TeXTarget.LaTeX()),
                    Query.ComponentMetadata("example", kind),
                )
            }
        }
        assertEquals(0, runner.callCount)
    }

    @Test
    fun `a direct backend call invokes texdef and parses its answer`() {
        val runner = RecordingRunner()
        val backend = TexdefBackend(runner)

        val result =
            backend.execute(
                session(TeXTarget.LaTeX()),
                Query.Meaning(ControlSequence("section")),
            )

        val meaning = assertIs<QueryResult.Meaning>(result)
        assertEquals("macro:->section", meaning.text)
        assertEquals(
            listOf("--tex=pdflatex", "--", "section"),
            runner.lastCommand?.arguments,
        )
    }

    @Test
    fun `an inspect query preserves partial facts`() {
        val runner = RecordingRunner()
        val backend = TexdefBackend(runner)

        val result =
            backend.execute(
                session(TeXTarget.Plain()),
                Query.Inspect(ControlSequence("section")),
            )

        val inspect = assertIs<QueryResult.Inspect>(result)
        assertTrue(inspect.meaning is org.islandoftex.cartouche.FactResult.Success)
        assertTrue(inspect.origin is org.islandoftex.cartouche.FactResult.Unsupported)
        assertTrue(inspect.source is org.islandoftex.cartouche.FactResult.Unsupported)
        assertEquals(2, runner.callCount)
    }

    @Test
    fun `a plain source reports unsupported before running texdef`() {
        val runner = RecordingRunner()
        val backend = TexdefBackend(runner)

        val result =
            backend.execute(
                session(TeXTarget.Plain()),
                Query.Source(ControlSequence("section")),
            )

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.UNSUPPORTED, failure.diagnostic.kind)
        assertTrue(failure.diagnostic.message.contains("first-party engine"))
        assertEquals(0, runner.callCount)
    }

    @Test
    fun `a LaTeX inspect query retrieves every supported fact`() {
        val runner =
            ProcessRunner { command ->
                val output =
                    when {
                        "--value" in command.arguments -> {
                            "\\the\\section:\n1pt"
                        }

                        "--Find" in command.arguments -> {
                            "\\section first defined in \"/tex/base/article.cls\"."
                        }

                        "--source" in command.arguments -> {
                            "% /tex/base/article.cls, line 10:\n\\newcommand\\section{}"
                        }

                        else -> {
                            "\\section:\nmacro:->section"
                        }
                    }
                ProcessResult(0, output, "")
            }
        val backend = TexdefBackend(runner)

        val inspect =
            assertIs<QueryResult.Inspect>(
                backend.execute(
                    session(TeXTarget.LaTeX()),
                    Query.Inspect(ControlSequence("section")),
                ),
            )

        assertEquals("macro:->section", assertIs<FactResult.Success<String>>(inspect.meaning).value)
        assertEquals("1pt", assertIs<FactResult.Success<String>>(inspect.value).value)
        assertEquals(
            "/tex/base/article.cls",
            assertIs<FactResult.Success<org.islandoftex.cartouche.DefinitionOrigin>>(inspect.origin)
                .value.path,
        )
        assertEquals(
            "\\newcommand\\section{}",
            assertIs<FactResult.Success<org.islandoftex.cartouche.SourceExcerpt>>(inspect.source).value.text,
        )
        assertFalse(inspect.hasFailure)
    }

    @Test
    fun `inspect reports a not-applicable value while direct value remains not found`() {
        val runner =
            ProcessRunner { command ->
                when {
                    "--value" in command.arguments -> {
                        ProcessResult(
                            0,
                            "\\the\\section:\n",
                            "\n\\the\\section:\nError: Given command sequence does not contain a value.\n\n",
                        )
                    }

                    "--Find" in command.arguments -> {
                        ProcessResult(0, "\\section first defined in \"/tex/base/article.cls\".", "")
                    }

                    "--source" in command.arguments -> {
                        ProcessResult(
                            0,
                            "% /tex/base/article.cls, line 10:\n\\newcommand\\section{}",
                            "",
                        )
                    }

                    else -> {
                        ProcessResult(0, "\\section:\nmacro:->section", "")
                    }
                }
            }
        val backend = TexdefBackend(runner)
        val session = session(TeXTarget.LaTeX())

        val inspect =
            assertIs<QueryResult.Inspect>(
                backend.execute(session, Query.Inspect(ControlSequence("section"))),
            )

        assertEquals("macro:->section", assertIs<FactResult.Success<String>>(inspect.meaning).value)
        assertEquals(
            FactResult.NotApplicable("control sequence does not define a value."),
            inspect.value,
        )
        assertIs<FactResult.Success<org.islandoftex.cartouche.DefinitionOrigin>>(inspect.origin)
        assertIs<FactResult.Success<org.islandoftex.cartouche.SourceExcerpt>>(inspect.source)
        assertFalse(inspect.hasFailure)

        val value =
            assertIs<QueryResult.Failure>(
                backend.execute(session, Query.Value(ControlSequence("section"))),
            )
        assertEquals(InspectionFailureKind.NOT_FOUND, value.diagnostic.kind)
        assertTrue(value.diagnostic.message.contains("does not contain a value"))
    }

    @Test
    fun `an inspect query retains an actual fact failure`() {
        val runner =
            ProcessRunner { command ->
                if ("--value" in command.arguments) {
                    ProcessResult(0, "\\the\\section:\n1pt", "")
                } else {
                    ProcessResult(0, "", "Error: the meaning failed")
                }
            }
        val backend = TexdefBackend(runner)

        val inspect =
            assertIs<QueryResult.Inspect>(
                backend.execute(
                    session(TeXTarget.LaTeX()),
                    Query.Inspect(ControlSequence("section")),
                ),
            )

        val failure = assertIs<FactResult.Failure>(inspect.meaning)
        assertEquals(InspectionFailureKind.TOOL_ERROR, failure.diagnostic.kind)
        assertTrue(inspect.hasFailure)
    }

    @Test
    fun `catalog modes outside texdef's grammar are typed unsupported failures`() {
        val runner = RecordingRunner()
        val backend = TexdefBackend(runner)

        val plain =
            assertIs<QueryResult.Failure>(
                backend.execute(
                    session(TeXTarget.Plain()),
                    Query.DefinitionCatalog(),
                ),
            )
        val sessionWide =
            assertIs<QueryResult.Failure>(
                backend.execute(
                    session(TeXTarget.LaTeX()),
                    Query.DefinitionCatalog(scope = DefinitionCatalogScope.SESSION),
                ),
            )

        assertEquals(InspectionFailureKind.UNSUPPORTED, plain.diagnostic.kind)
        assertEquals(InspectionFailureKind.UNSUPPORTED, sessionWide.diagnostic.kind)
        assertEquals(0, runner.callCount)
    }

    @Test
    fun `backend status reports versions and unavailable tools`() {
        val stderr =
            TexdefBackend(
                ProcessRunner {
                    ProcessResult(0, "", "texdef: Version 1.10")
                },
            )
        val stdout =
            TexdefBackend(
                ProcessRunner {
                    ProcessResult(0, "texdef: Version 1.10", "")
                },
            )
        val failed =
            TexdefBackend(
                ProcessRunner {
                    ProcessResult(1, "", "")
                },
            )
        val missing =
            TexdefBackend(
                ProcessRunner {
                    throw ProcessUnavailableException("missing")
                },
            )
        val brokenBoundary =
            TexdefBackend(
                ProcessRunner {
                    throw ProcessException("the boundary broke")
                },
            )

        assertEquals("texdef: Version 1.10", stderr.version())
        assertEquals("texdef: Version 1.10", stdout.version())
        assertTrue(stderr.isAvailable())
        assertTrue(stdout.isAvailable())
        assertFalse(failed.isAvailable())
        assertFailsWith<ProcessUnavailableException> {
            missing.isAvailable()
        }
        assertFailsWith<ProcessException> {
            brokenBoundary.isAvailable()
        }
    }

    @Test
    fun `capability probing distinguishes completed failures from boundary failures`() {
        val failed =
            TexdefBackend(
                ProcessRunner {
                    ProcessResult(1, "", "the version probe failed")
                },
            )
        val blank =
            TexdefBackend(
                ProcessRunner {
                    ProcessResult(0, "", "")
                },
            )
        val brokenBoundary =
            TexdefBackend(
                ProcessRunner {
                    throw ProcessException("the boundary broke")
                },
            )
        val missing =
            TexdefBackend(
                ProcessRunner {
                    throw ProcessUnavailableException("missing")
                },
            )

        val failedCapabilities = failed.capabilities()
        val blankCapabilities = blank.capabilities()
        assertFalse(failedCapabilities.available)
        assertFalse(blankCapabilities.available)
        assertEquals("unavailable", blankCapabilities.backendVersion)
        assertFailsWith<ProcessException> {
            brokenBoundary.capabilities()
        }
        assertFailsWith<ProcessUnavailableException> {
            missing.capabilities()
        }
    }

    @Test
    fun `a missing selected package is a missing asset failure`() {
        val backend =
            TexdefBackend(
                ProcessRunner {
                    ProcessResult(
                        1,
                        "",
                        "! LaTeX Error: File `missing.sty' not found.",
                    )
                },
            )
        val session =
            InspectionSession(
                target = TeXTarget.LaTeX(),
                dependencies = listOf(PackageDependency("missing")),
            )

        val result = backend.execute(session, Query.Meaning(ControlSequence("section")))

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.MISSING_ASSET, failure.diagnostic.kind)
    }

    @Test
    fun `a missing selected document class is a missing asset failure`() {
        val backend =
            TexdefBackend(
                ProcessRunner {
                    ProcessResult(
                        1,
                        "",
                        "! LaTeX Error: File `missing.cls' not found.",
                    )
                },
            )
        val session =
            InspectionSession(
                target = TeXTarget.LaTeX(),
                documentClass = DocumentClass("missing"),
            )

        val result = backend.execute(session, Query.Meaning(ControlSequence("section")))

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.MISSING_ASSET, failure.diagnostic.kind)
    }

    @Test
    fun `a missing selected input is a missing asset failure`() {
        val backend =
            TexdefBackend(
                ProcessRunner {
                    ProcessResult(
                        1,
                        "",
                        "! LaTeX Error: File `missing.tex' not found.",
                    )
                },
            )
        val session =
            InspectionSession(
                target = TeXTarget.Plain(),
                dependencies = listOf(InputDependency("missing")),
            )

        val result = backend.execute(session, Query.Meaning(ControlSequence("section")))

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.MISSING_ASSET, failure.diagnostic.kind)
    }

    @Test
    fun `the implicit LaTeX class is a missing asset failure`() {
        val backend =
            TexdefBackend(
                ProcessRunner {
                    ProcessResult(
                        1,
                        "",
                        "! LaTeX Error: File `article.cls' not found.",
                    )
                },
            )

        val result =
            backend.execute(
                session(TeXTarget.LaTeX()),
                Query.Meaning(ControlSequence("section")),
            )

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.MISSING_ASSET, failure.diagnostic.kind)
    }

    @Test
    fun `the implicit PGF key package is a missing asset failure`() {
        val backend =
            TexdefBackend(
                ProcessRunner {
                    ProcessResult(
                        1,
                        "",
                        "! LaTeX Error: File `pgfkeys.sty' not found.",
                    )
                },
            )

        val result =
            backend.execute(
                session(TeXTarget.LaTeX()),
                Query.PGFKey("draw/color"),
            )

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.MISSING_ASSET, failure.diagnostic.kind)
    }

    @Test
    fun `a kind-mismatched metadata file remains a tool failure`() {
        val backend =
            TexdefBackend(
                ProcessRunner {
                    ProcessResult(
                        1,
                        "",
                        "! LaTeX Error: File `missing.cls' not found.",
                    )
                },
            )

        val result =
            backend.execute(
                session(TeXTarget.LaTeX()),
                Query.ComponentMetadata("missing", ComponentKind.PACKAGE),
            )

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.TOOL_ERROR, failure.diagnostic.kind)
    }

    @Test
    fun `a missing selected metadata target is a missing asset failure`() {
        val backend =
            TexdefBackend(
                ProcessRunner {
                    ProcessResult(1, "", "Package missing not found")
                },
            )
        val session =
            InspectionSession(
                target = TeXTarget.LaTeX(),
                dependencies = listOf(PackageDependency("missing")),
            )

        val result =
            backend.execute(
                session,
                Query.ComponentMetadata("missing", ComponentKind.PACKAGE),
            )

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.MISSING_ASSET, failure.diagnostic.kind)
    }

    @Test
    fun `a missing metadata target is a semantic not found failure`() {
        val backend =
            TexdefBackend(
                ProcessRunner {
                    ProcessResult(1, "", "Package missing not found")
                },
            )

        val result =
            backend.execute(
                session(TeXTarget.LaTeX()),
                Query.ComponentMetadata("missing", ComponentKind.PACKAGE),
            )

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.NOT_FOUND, failure.diagnostic.kind)
    }

    @Test
    fun `a temporary directory outside texdef's semantics is unsupported`() {
        val runner = RecordingRunner()
        val backend = TexdefBackend(runner)
        val session =
            InspectionSession(
                target = TeXTarget.LaTeX(),
                temporaryDirectory = "/tmp/cartouche",
            )

        val result = backend.execute(session, Query.Meaning(ControlSequence("section")))

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.UNSUPPORTED, failure.diagnostic.kind)
        assertEquals(0, runner.callCount)
    }

    @Test
    fun `exact TeX options outside texdef's grammar are a typed unsupported failure`() {
        val runner = RecordingRunner()
        val backend = TexdefBackend(runner)

        val multiple =
            assertIs<QueryResult.Failure>(
                backend.execute(
                    session(TeXTarget.LaTeX(), texOptions = listOf("-recorder", "-file-line-error")),
                    Query.Meaning(ControlSequence("section")),
                ),
            )
        val whitespace =
            assertIs<QueryResult.Failure>(
                backend.execute(
                    session(TeXTarget.LaTeX(), texOptions = listOf("two words")),
                    Query.Meaning(ControlSequence("section")),
                ),
            )

        assertEquals(InspectionFailureKind.UNSUPPORTED, multiple.diagnostic.kind)
        assertEquals(InspectionFailureKind.UNSUPPORTED, whitespace.diagnostic.kind)
        assertEquals(0, runner.callCount)
    }

    @Test
    fun `resolved stamp paths batch candidate lookups and degrade on failures`() {
        val commands = mutableListOf<ProcessCommand>()
        val foundNames = setOf("report.cls", "amsmath.sty", "pgfkeys.sty", "article.cls")
        val runner =
            ProcessRunner { command ->
                commands += command
                val requested = command.arguments.dropWhile { argument -> argument != "--" }.drop(1)
                val paths =
                    requested
                        .filter { name -> name in foundNames }
                        .joinToString("\n") { name -> "/tex/$name" }
                ProcessResult(0, paths, "")
            }
        val backend = TexdefBackend(runner)
        val session =
            session(TeXTarget.LaTeX()).copy(
                documentClass = org.islandoftex.cartouche.DocumentClass("report"),
                dependencies = listOf(PackageDependency("amsmath")),
            )

        val meaning = backend.resolvedStampPaths(session, Query.Meaning(ControlSequence("section")))
        assertEquals(listOf("/tex/report.cls", "/tex/amsmath.sty"), meaning)
        assertEquals("kpsewhich", commands.last().executable)
        assertEquals(
            listOf("--format=tex", "--", "report.cls", "amsmath.sty"),
            commands.last().arguments,
        )

        val pgf = backend.resolvedStampPaths(session, Query.PGFKey("/key"))
        assertEquals(listOf("/tex/report.cls", "/tex/amsmath.sty", "/tex/pgfkeys.sty"), pgf)

        val metadata =
            backend.resolvedStampPaths(
                session,
                Query.ComponentMetadata("article", ComponentKind.CLASS),
            )
        assertEquals(listOf("/tex/report.cls", "/tex/amsmath.sty", "/tex/article.cls"), metadata)

        val plain = TexdefBackend(RecordingRunner())
        assertTrue(plain.resolvedStampPaths(session(TeXTarget.Plain()), Query.Meaning(ControlSequence("x"))).isEmpty())

        val failing =
            TexdefBackend(
                ProcessRunner {
                    throw ProcessException("boundary failed")
                },
            )
        assertTrue(failing.resolvedStampPaths(session, Query.Meaning(ControlSequence("section"))).isEmpty())
    }

    @Test
    fun `the backend reports its capabilities`() {
        val backend = TexdefBackend(RecordingRunner())

        val capabilities = backend.capabilities()

        assertEquals("texdef", capabilities.backendName)
        assertEquals("texdef 1.10", capabilities.backendVersion)
        assertTrue(capabilities.available)
        assertTrue(TeXFormat.CONTEXT !in capabilities.formats)
        assertTrue(TeXEngine.LUAMETATEX !in capabilities.engines)
        assertTrue(QueryKind.INSPECT in capabilities.queries)
        assertTrue(QueryKind.COMPONENT_METADATA in capabilities.queries)
        assertTrue(BackendFeature.EXACT_TEX_OPTIONS !in capabilities.features)
        assertTrue(BackendFeature.TEMPORARY_DIRECTORY !in capabilities.features)
    }

    private fun session(
        target: TeXTarget,
        texOptions: List<String> = emptyList(),
    ): InspectionSession =
        InspectionSession(
            target = target,
            texOptions = texOptions,
        )

    private class RecordingRunner : ProcessRunner {
        var callCount: Int = 0
        var lastCommand: ProcessCommand? = null

        override fun run(command: ProcessCommand): ProcessResult {
            callCount += 1
            lastCommand = command
            return if ("--version" in command.arguments) {
                ProcessResult(
                    exitCode = 0,
                    standardOutput = "texdef 1.10",
                    standardError = "",
                )
            } else {
                ProcessResult(
                    exitCode = 0,
                    standardOutput = "\\section:\nmacro:->section",
                    standardError = "",
                )
            }
        }
    }
}
