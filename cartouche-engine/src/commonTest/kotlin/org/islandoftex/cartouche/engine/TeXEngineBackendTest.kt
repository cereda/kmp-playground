// SPDX-License-Identifier: BSD-3-Clause
@file:Suppress("LargeClass")

package org.islandoftex.cartouche.engine

import org.islandoftex.cartouche.BackendFeature
import org.islandoftex.cartouche.ComponentKind
import org.islandoftex.cartouche.ControlSequence
import org.islandoftex.cartouche.DefinitionOrigin
import org.islandoftex.cartouche.DocumentClass
import org.islandoftex.cartouche.FactResult
import org.islandoftex.cartouche.InputDependency
import org.islandoftex.cartouche.InspectionContext
import org.islandoftex.cartouche.InspectionFailureKind
import org.islandoftex.cartouche.InspectionSession
import org.islandoftex.cartouche.InvalidRequestException
import org.islandoftex.cartouche.PGFKeyMode
import org.islandoftex.cartouche.PackageDependency
import org.islandoftex.cartouche.ProcessException
import org.islandoftex.cartouche.ProcessResult
import org.islandoftex.cartouche.ProcessUnavailableException
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.QueryKind
import org.islandoftex.cartouche.QueryResult
import org.islandoftex.cartouche.SourceExcerpt
import org.islandoftex.cartouche.TeXEngine
import org.islandoftex.cartouche.TeXFormat
import org.islandoftex.cartouche.TeXTarget
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class TeXEngineBackendTest {
    @Test
    fun `LaTeX-only queries are rejected before running TeX for plain TeX`() {
        val fixture = fixture()
        val queries =
            listOf(
                Query.PGFKey("/cartouche/key", PGFKeyMode.EXACT),
                Query.ComponentMetadata("amsmath", ComponentKind.PACKAGE),
            )

        queries.forEach { query ->
            assertFailsWith<InvalidRequestException> {
                fixture.backend.execute(
                    InspectionSession(target = TeXTarget.Plain()),
                    query,
                )
            }
        }
        assertEquals(0, fixture.runner.commands.size)
    }

    @Test
    fun `LaTeX-only queries are rejected before running TeX for a ConTeXt session`() {
        val fixture = fixture()
        val queries =
            listOf(
                Query.PGFKey("/cartouche/key", PGFKeyMode.EXACT),
                Query.ComponentMetadata("amsmath", ComponentKind.PACKAGE),
            )

        queries.forEach { query ->
            assertFailsWith<InvalidRequestException> {
                fixture.backend.execute(
                    InspectionSession(target = TeXTarget.Context()),
                    query,
                )
            }
        }
        assertEquals(0, fixture.runner.commands.size)
    }

    @Test
    fun `a ConTeXt inspection reports origin and source facts from selected dependencies`() {
        val fixture = fixture()
        fixture.runner.meaningText = "\\dimen124"
        fixture.runner.valueText = "345.0pt"
        fixture.runner.kpsePaths["t-mymodule.mkxl"] = "/tex/t-mymodule.mkxl"
        fixture.runner.kpsePaths["myenv.tex"] = "/tex/myenv.tex"
        fixture.fileSystem.files["/tex/t-mymodule.mkxl"] =
            "\\def\\section{module-body}\n"
        fixture.fileSystem.files["/tex/myenv.tex"] =
            "\\def\\section{environment-body}\n"
        val session =
            session(
                TeXTarget.Context(),
                dependencies =
                    listOf(
                        org.islandoftex.cartouche.ModuleDependency("mymodule"),
                        org.islandoftex.cartouche.EnvironmentFileDependency("myenv.tex"),
                    ),
            )

        val result = fixture.backend.execute(session, engineQuery("section", QueryKind.INSPECT))

        val inspection = assertIs<QueryResult.Inspect>(result)
        assertIs<FactResult.Success<String>>(inspection.meaning)
        assertIs<FactResult.Success<String>>(inspection.value)
        val origin = assertIs<FactResult.Success<DefinitionOrigin>>(inspection.origin)
        assertEquals("t-mymodule.mkxl", origin.value.fileName)
        assertEquals("/tex/t-mymodule.mkxl", origin.value.path)
        val source = assertIs<FactResult.Success<SourceExcerpt>>(inspection.source)
        assertEquals("\\def\\section{module-body}", source.value.text)
        assertEquals(1, source.value.location?.line)
        assertFalse(inspection.hasFailure)
        val document = fixture.runner.documents.first()
        assertContains(document, "\\usemodule[mymodule]")
        assertContains(document, "\\environment myenv.tex")
        assertContains(document, "\\starttext")
        assertContains(document, "\\stoptext")
        assertFalse(document.contains("\\documentclass"))
        assertFalse(document.contains("\\RequirePackage"))
        assertTrue(fixture.runner.commands.any { command -> command.executable == "/bin/context" })
    }

    @Test
    fun `ConTeXt product and component dependencies resolve origin and source`() {
        val fixture = fixture()
        fixture.runner.meaningText = "macro:->section"
        fixture.runner.valueText = "0.0pt"
        fixture.runner.kpsePaths["myproduct.tex"] = "/tex/myproduct.tex"
        fixture.runner.kpsePaths["mycomponent.tex"] = "/tex/mycomponent.tex"
        fixture.fileSystem.files["/tex/myproduct.tex"] =
            "\\def\\section{product-body}\n"
        fixture.fileSystem.files["/tex/mycomponent.tex"] =
            "\\def\\other{component-body}\n"
        val session =
            session(
                TeXTarget.Context(),
                dependencies =
                    listOf(
                        org.islandoftex.cartouche.ProductDependency("myproduct.tex"),
                        org.islandoftex.cartouche.ComponentDependency("mycomponent.tex"),
                    ),
            )

        val origin =
            assertIs<QueryResult.Origin>(
                fixture.backend.execute(session, query("section", QueryKind.ORIGIN)),
            )
        val source =
            assertIs<QueryResult.Source>(
                fixture.backend.execute(session, query("section", QueryKind.SOURCE)),
            )

        assertEquals("/tex/myproduct.tex", origin.origin.path)
        assertEquals("/tex/myproduct.tex", source.excerpt.location?.file)
        assertEquals("\\def\\section{product-body}", source.excerpt.text)
        fixture.runner.documents.forEach { document ->
            assertContains(document, "\\product myproduct.tex")
            assertContains(document, "\\component mycomponent.tex")
        }
    }

    @Test
    fun `a ConTeXt source resolves a dynamically loaded file relative to the working directory`() {
        val fixture = fixture()
        fixture.runner.kpsePaths["dynamic.tex"] = "/tex/dynamic.tex"
        fixture.fileSystem.files["/tex/dynamic.tex"] =
            "\\def\\contextdynamicbody{dynamic-body}\n"
        fixture.runner.openedSourceFiles = listOf("dynamic.tex")

        val result =
            fixture.backend.execute(
                session(TeXTarget.Context()),
                query("contextdynamicbody", QueryKind.SOURCE),
            )

        val source = assertIs<QueryResult.Source>(result, result.toString())
        assertEquals("/tex/dynamic.tex", source.excerpt.location?.file)
        assertEquals(1, source.excerpt.location?.line)
        assertEquals("\\def\\contextdynamicbody{dynamic-body}", source.excerpt.text)
        assertTrue(
            fixture.runner.commands.any { command ->
                command.executable == "/bin/kpsewhich" &&
                    "--" in command.arguments &&
                    command.arguments.last() == "dynamic.tex"
            },
        )
    }

    @Test
    fun `a ConTeXt source falls back to preloaded format sources`() {
        val fixture = fixture()
        fixture.runner.formatLogPath = "/cache/cont-en.log"
        fixture.runner.kpsePaths["preloaded.mkxl"] = "/tex/preloaded.mkxl"
        fixture.fileSystem.files["/cache/cont-en.log"] =
            "open source     > level 1, order 1, name 'preloaded.mkxl'\n"
        fixture.fileSystem.files["/tex/preloaded.mkxl"] =
            "\\definehead[\\v!contextpreloaded]\n"

        val result =
            fixture.backend.execute(
                session(TeXTarget.Context()),
                query("contextpreloaded", QueryKind.SOURCE),
            )

        val source = assertIs<QueryResult.Source>(result, result.toString())
        assertEquals("/tex/preloaded.mkxl", source.excerpt.location?.file)
        assertEquals(1, source.excerpt.location?.line)
        assertEquals("\\definehead[\\v!contextpreloaded]", source.excerpt.text)
    }

    @Test
    fun `a ConTeXt origin and source find definitions in caller context code`() {
        val fixture = fixture()
        val code = "\\def\\contextcaller{caller-body}"
        val session =
            InspectionSession(
                target = TeXTarget.Context(),
                contexts = listOf(InspectionContext.OtherCode(code)),
            )

        val origin =
            assertIs<QueryResult.Origin>(
                fixture.backend.execute(session, query("contextcaller", QueryKind.ORIGIN)),
            )
        val source =
            assertIs<QueryResult.Source>(
                fixture.backend.execute(session, query("contextcaller", QueryKind.SOURCE)),
            )

        assertTrue(origin.origin.path.endsWith(".tex"), origin.origin.path)
        assertTrue(origin.origin.path.contains("cartouche-engine-"), origin.origin.path)
        val sourcePath = requireNotNull(source.excerpt.location?.file)
        assertTrue(sourcePath.endsWith(".tex"), sourcePath)
        assertTrue(sourcePath.contains("cartouche-engine-"), sourcePath)
        assertEquals(code, source.excerpt.text)
    }

    @Test
    fun `a ConTeXt source outside the loaded files is not found`() {
        val fixture = fixture()

        val result =
            fixture.backend.execute(
                session(TeXTarget.Context()),
                query("contextmissing", QueryKind.SOURCE),
            )

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.NOT_FOUND, failure.diagnostic.kind)
    }

    @Test
    fun `a plain inspection resolves origin and source from the plain format source`() {
        val fixture = fixture()
        fixture.runner.meaningText = "\\dimen124"
        fixture.runner.valueText = "345.0pt"
        fixture.fileSystem.files["/tex/plain.tex"] =
            "\\def\\section{plain-body}\n"
        val query = engineQuery("section", QueryKind.INSPECT)

        val result =
            fixture.backend.execute(
                InspectionSession(target = TeXTarget.Plain()),
                query,
            )

        val inspection = assertIs<QueryResult.Inspect>(result)
        assertIs<FactResult.Success<String>>(inspection.meaning)
        assertIs<FactResult.Success<String>>(inspection.value)
        val origin = assertIs<FactResult.Success<DefinitionOrigin>>(inspection.origin)
        assertEquals("/tex/plain.tex", origin.value.path)
        val source = assertIs<FactResult.Success<SourceExcerpt>>(inspection.source)
        assertEquals("/tex/plain.tex", source.value.location?.file)
        assertEquals("\\def\\section{plain-body}", source.value.text)
        assertFalse(inspection.hasFailure)
    }

    @Test
    fun `plain origin and source resolve selected inputs and caller context`() {
        val fixture = fixture()
        fixture.fileSystem.files["/tex/answers.tex"] =
            "\\def\\plaininput{input-body}\n"
        fixture.fileSystem.files["/tex/plain.tex"] =
            "\\def\\plainformat{format-body}\n"
        val inputSession =
            InspectionSession(
                target = TeXTarget.Plain(),
                dependencies = listOf(InputDependency("answers.tex")),
            )

        val inputOrigin =
            assertIs<QueryResult.Origin>(
                fixture.backend.execute(
                    inputSession,
                    query("plaininput", QueryKind.ORIGIN),
                ),
            )
        val inputSource =
            assertIs<QueryResult.Source>(
                fixture.backend.execute(
                    inputSession,
                    query("plaininput", QueryKind.SOURCE),
                ),
            )
        assertEquals("/tex/answers.tex", inputOrigin.origin.path)
        assertEquals("/tex/answers.tex", inputSource.excerpt.location?.file)
        assertEquals("\\def\\plaininput{input-body}", inputSource.excerpt.text)

        val contextCode = "\\def\\plaincaller{caller-body}"
        val contextSession =
            InspectionSession(
                target = TeXTarget.Plain(),
                contexts = listOf(InspectionContext.OtherCode(contextCode)),
            )
        val contextOrigin =
            assertIs<QueryResult.Origin>(
                fixture.backend.execute(
                    contextSession,
                    query("plaincaller", QueryKind.ORIGIN),
                ),
            )
        val contextSource =
            assertIs<QueryResult.Source>(
                fixture.backend.execute(
                    contextSession,
                    query("plaincaller", QueryKind.SOURCE),
                ),
            )
        assertTrue(contextOrigin.origin.path.contains("cartouche-engine-"))
        assertEquals(contextCode, contextSource.excerpt.text)
        assertTrue(
            contextSource.excerpt.location
                ?.file
                .orEmpty()
                .contains("cartouche-engine-"),
        )
    }

    @Test
    fun `plain format definitions precede later input and context redefinitions`() {
        val fixture = fixture()
        fixture.fileSystem.files["/tex/plain.tex"] = "\\def\\section{format-body}\n"
        fixture.fileSystem.files["/tex/answers.tex"] = "\\def\\section{input-body}\n"
        val inputSession =
            InspectionSession(
                target = TeXTarget.Plain(),
                dependencies = listOf(InputDependency("answers.tex")),
            )

        val inputOrigin =
            assertIs<QueryResult.Origin>(
                fixture.backend.execute(
                    inputSession,
                    query("section", QueryKind.ORIGIN),
                ),
            )
        val inputSource =
            assertIs<QueryResult.Source>(
                fixture.backend.execute(
                    inputSession,
                    query("section", QueryKind.SOURCE),
                ),
            )
        assertEquals("/tex/plain.tex", inputOrigin.origin.path)
        assertEquals("/tex/plain.tex", inputSource.excerpt.location?.file)
        assertEquals("\\def\\section{format-body}", inputSource.excerpt.text)

        val contextSession =
            InspectionSession(
                target = TeXTarget.Plain(),
                contexts = listOf(InspectionContext.OtherCode("\\def\\section{caller-body}")),
            )
        val contextOrigin =
            assertIs<QueryResult.Origin>(
                fixture.backend.execute(
                    contextSession,
                    query("section", QueryKind.ORIGIN),
                ),
            )
        assertEquals("/tex/plain.tex", contextOrigin.origin.path)
    }

    @Test
    fun `plain origin and source keep strict provenance and missing assets distinct`() {
        val fixture = fixture()
        fixture.fileSystem.files["/tex/plain.tex"] = "\\def\\known{body}\n"

        val notFound =
            assertIs<QueryResult.Failure>(
                fixture.backend.execute(
                    session(TeXTarget.Plain()),
                    query("missingplain", QueryKind.SOURCE),
                ),
            )
        assertEquals(InspectionFailureKind.NOT_FOUND, notFound.diagnostic.kind)

        val missingFixture = fixture()
        missingFixture.fileSystem.files["/tex/plain.tex"] = "\\def\\known{body}\n"
        missingFixture.runner.kpsePaths.remove("plain.tex")
        val missing =
            assertIs<QueryResult.Failure>(
                missingFixture.backend.execute(
                    session(TeXTarget.Plain()),
                    query("known", QueryKind.ORIGIN),
                ),
            )
        assertEquals(InspectionFailureKind.MISSING_ASSET, missing.diagnostic.kind)
    }

    @Test
    fun `an inspection composes the four control-sequence facts`() {
        val fixture = fixture()
        fixture.runner.meaningText = "\\dimen124"
        fixture.runner.valueText = "345.0pt"
        fixture.fileSystem.files["/tex/article.cls"] = "\\newcommand\\section{body}\n"
        val query = query("section", QueryKind.INSPECT)

        val result =
            fixture.backend.execute(
                session(TeXTarget.LaTeX()),
                query,
            )

        val inspection = assertIs<QueryResult.Inspect>(result)
        assertEquals("\\dimen124", assertIs<FactResult.Success<String>>(inspection.meaning).value)
        assertEquals("345.0pt", assertIs<FactResult.Success<String>>(inspection.value).value)
        val origin = assertIs<FactResult.Success<DefinitionOrigin>>(inspection.origin)
        assertEquals("article.cls", origin.value.fileName)
        val source = assertIs<FactResult.Success<SourceExcerpt>>(inspection.source)
        assertContains(source.value.text, "\\newcommand\\section")
        assertFalse(inspection.hasFailure)
    }

    @Test
    fun `an inspection reuses meaning and shares origin and source discovery`() {
        val fixture = fixture()
        fixture.runner.meaningText = "\\dimen124"
        fixture.runner.valueText = "345.0pt"
        fixture.fileSystem.files["/tex/article.cls"] = "\\newcommand\\section{body}\n"

        val result =
            fixture.backend.execute(
                session(TeXTarget.LaTeX()),
                query("section", QueryKind.INSPECT),
            )

        val inspection = assertIs<QueryResult.Inspect>(result)
        assertIs<FactResult.Success<String>>(inspection.meaning)
        assertIs<FactResult.Success<String>>(inspection.value)
        assertIs<FactResult.Success<DefinitionOrigin>>(inspection.origin)
        assertIs<FactResult.Success<SourceExcerpt>>(inspection.source)
        assertFalse(inspection.hasFailure)
        assertEquals(3, fixture.runner.documents.size)
        assertEquals(2, fixture.runner.documents.count { document -> "MEANING-PAYLOAD@@" in document })
        assertEquals(1, fixture.runner.documents.count { document -> "VALUE-PAYLOAD@@" in document })
        assertEquals(1, fixture.runner.documents.count { document -> "ORIGIN-FILE-BEGIN@@" in document })
    }

    @Test
    fun `an inspection of a command without a value avoids a value launch`() {
        val fixture = fixture()
        fixture.runner.meaningText = "macro:->body"
        fixture.fileSystem.files["/tex/article.cls"] = "\\newcommand\\section{body}\n"

        val result =
            fixture.backend.execute(
                session(TeXTarget.LaTeX()),
                query("section", QueryKind.INSPECT),
            )

        val inspection = assertIs<QueryResult.Inspect>(result)
        assertIs<FactResult.Success<String>>(inspection.meaning)
        assertEquals(
            FactResult.NotApplicable("control sequence does not define a value."),
            inspection.value,
        )
        assertIs<FactResult.Success<DefinitionOrigin>>(inspection.origin)
        assertIs<FactResult.Success<SourceExcerpt>>(inspection.source)
        assertFalse(inspection.hasFailure)
        assertEquals(2, fixture.runner.documents.size)
    }

    @Test
    fun `an inspection keeps origin fallback while source stays not found`() {
        val fixture = fixture()
        fixture.runner.meaningText = "\\dimen124"
        fixture.runner.valueText = "345.0pt"
        fixture.fileSystem.files["/tex/article.cls"] = "\\relax\n"

        val result =
            fixture.backend.execute(
                session(TeXTarget.LaTeX()),
                query("section", QueryKind.INSPECT),
            )

        val inspection = assertIs<QueryResult.Inspect>(result)
        val origin = assertIs<FactResult.Success<DefinitionOrigin>>(inspection.origin)
        assertEquals("/tex/article.cls", origin.value.path)
        assertIs<FactResult.Failure>(inspection.source)
        assertEquals(3, fixture.runner.documents.size)
    }

    @Test
    fun `an inspection preserves compile failures for every fact`() {
        val fixture = fixture()
        fixture.runner.engineResult =
            ProcessResult(
                exitCode = 1,
                standardOutput = "! LaTeX Error: bad context.\n",
                standardError = "",
            )

        val result =
            fixture.backend.execute(
                session(TeXTarget.LaTeX()),
                query("section", QueryKind.INSPECT),
            )

        val inspection = assertIs<QueryResult.Inspect>(result)
        listOf(
            inspection.meaning,
            inspection.value,
            inspection.origin,
            inspection.source,
        ).forEach { fact ->
            val failure = assertIs<FactResult.Failure>(fact)
            assertEquals(InspectionFailureKind.COMPILE_ERROR, failure.diagnostic.kind)
            assertEquals(1, failure.diagnostic.exitCode)
        }
    }

    @Test
    fun `an inspection preserves undefined failures for every fact`() {
        val fixture = fixture()
        fixture.runner.meaningText = "undefined"

        val result =
            fixture.backend.execute(
                session(TeXTarget.LaTeX()),
                query("missing", QueryKind.INSPECT),
            )

        val inspection = assertIs<QueryResult.Inspect>(result)
        assertEquals(
            "undefined",
            assertIs<FactResult.Success<String>>(inspection.meaning).value,
        )
        listOf(
            inspection.value,
            inspection.origin,
            inspection.source,
        ).forEach { fact ->
            val failure = assertIs<FactResult.Failure>(fact)
            assertEquals(InspectionFailureKind.NOT_FOUND, failure.diagnostic.kind)
            assertContains(failure.diagnostic.message, "undefined")
        }
        assertEquals(2, fixture.runner.documents.size)
    }

    @Test
    fun `capabilities describe the implemented engine queries and features`() {
        val fixture = fixture()

        val capabilities = fixture.backend.capabilities()

        assertEquals("tex-engine", capabilities.backendName)
        assertTrue(capabilities.available)
        assertEquals(
            setOf(TeXFormat.PLAIN, TeXFormat.LATEX, TeXFormat.CONTEXT),
            capabilities.formats,
        )
        assertEquals(TeXEngine.entries.toSet(), capabilities.engines)
        assertEquals(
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
            capabilities.queries,
        )
        assertEquals(
            setOf(
                BackendFeature.SESSION_CATALOG,
                BackendFeature.EXACT_TEX_OPTIONS,
                BackendFeature.TEMPORARY_DIRECTORY,
            ),
            capabilities.features,
        )
    }

    @Test
    fun `exact TeX options are appended without splitting`() {
        val fixture = fixture()
        val query = query("section", QueryKind.MEANING)
        val options = listOf("-interaction=batchmode", "-D name=value with spaces")
        val session = session(TeXTarget.LaTeX(), texOptions = options)

        fixture.backend.execute(session, query)

        val command = fixture.runner.commands.last()
        assertEquals(options, command.arguments.subList(8, 10))
        assertTrue(command.arguments.last().endsWith(".tex"))
    }

    @Test
    fun `a session temporary directory is separate from the configured working directory`() {
        val fixture = fixture(workingDirectory = "/configured")
        fixture.fileSystem.directories += "/configured"
        fixture.fileSystem.directories += "/temporary"
        val query = query("section", QueryKind.MEANING)
        val session = session(TeXTarget.LaTeX(), temporaryDirectory = "/temporary")

        fixture.backend.execute(session, query)

        val command = fixture.runner.commands.last()
        assertEquals("/configured", command.workingDirectory)
        assertTrue(command.arguments.last().startsWith("/temporary/"))
    }

    @Test
    fun `the recorder remains in the configured working directory for source lookup`() {
        val fixture = fixture(workingDirectory = "/configured")
        fixture.fileSystem.directories += "/configured"
        fixture.fileSystem.directories += "/temporary"
        fixture.fileSystem.files["/tex/article.cls"] = "\\newcommand\\section{body}\n"
        fixture.runner.originFile = "article.cls"
        val query = query("section", QueryKind.SOURCE)
        val session = session(TeXTarget.LaTeX(), temporaryDirectory = "/temporary")

        val result = fixture.backend.execute(session, query)

        val source = assertIs<QueryResult.Source>(result)
        assertEquals("/tex/article.cls", source.excerpt.location?.file)
    }

    @Test
    fun `a caller job name selects the recorder used for source lookup`() {
        val fixture = fixture()
        fixture.fileSystem.files["/tex/article.cls"] = "\\newcommand\\section{body}\n"
        fixture.runner.originFile = "article.cls"
        val query = query("section", QueryKind.SOURCE)
        val session = session(TeXTarget.LaTeX(), texOptions = listOf("-jobname=custom"))

        val result = fixture.backend.execute(session, query)

        val source = assertIs<QueryResult.Source>(result)
        assertEquals("/tex/article.cls", source.excerpt.location?.file)
        assertFalse(
            fixture.fileSystem.files.keys
                .any { path -> path.endsWith("/custom.fls") },
        )
    }

    @Test
    fun `a long caller job name selects the recorder used for source lookup`() {
        val fixture = fixture()
        fixture.fileSystem.files["/tex/article.cls"] = "\\newcommand\\section{body}\n"
        fixture.runner.originFile = "article.cls"
        fixture.runner.recorderJobNameOverride = "custom"
        val query = query("section", QueryKind.SOURCE)
        val session = session(TeXTarget.LaTeX(), texOptions = listOf("--jobname=custom"))

        val result = fixture.backend.execute(session, query)

        val source = assertIs<QueryResult.Source>(result)
        assertEquals("/tex/article.cls", source.excerpt.location?.file)
        assertFalse(
            fixture.fileSystem.files.keys
                .any { path -> path.endsWith("/custom.fls") },
        )
    }

    @Test
    fun `a caller output directory selects the recorder and cleanup location`() {
        val fixture = fixture()
        fixture.fileSystem.files["/tex/article.cls"] = "\\newcommand\\section{body}\n"
        fixture.runner.originFile = "article.cls"
        val query = query("section", QueryKind.SOURCE)
        val session =
            session(
                TeXTarget.LaTeX(),
                texOptions = listOf("-jobname=custom", "-output-directory=/out"),
            )

        val result = fixture.backend.execute(session, query)

        val source = assertIs<QueryResult.Source>(result)
        assertEquals("/tex/article.cls", source.excerpt.location?.file)
        assertFalse(
            fixture.fileSystem.files.keys
                .any { path -> path.startsWith("/out/") },
        )
    }

    @Test
    fun `a caller recorder option is retained and its output is cleaned`() {
        val fixture = fixture()
        val query = query("section", QueryKind.MEANING)
        val session =
            session(
                TeXTarget.LaTeX(),
                texOptions = listOf("-jobname=custom", "-recorder"),
            )

        fixture.backend.execute(session, query)

        val command = fixture.runner.commands.last()
        assertContains(command.arguments, "-recorder")
        assertFalse(
            fixture.fileSystem.files.keys
                .any { path -> path.endsWith("/custom.fls") },
        )
    }

    @Test
    fun `a complete meaning is returned from the protocol answer`() {
        val fixture = fixture()
        fixture.runner.meaningText = "macro:->\\@startsection"
        val query = query("section", QueryKind.MEANING)

        val result = fixture.backend.execute(session(TeXTarget.LaTeX()), query)

        val meaning = assertIs<QueryResult.Meaning>(result)
        assertEquals("macro:->\\@startsection", meaning.text)
        val engineCommand = fixture.runner.commands.last()
        assertEquals("/bin/pdftex", engineCommand.executable)
        assertTrue(engineCommand.arguments.last().endsWith(".tex"))
    }

    @Test
    fun `an undefined command has the successful undefined meaning`() {
        val fixture = fixture()
        fixture.runner.meaningText = "undefined"
        val query = query("missing", QueryKind.MEANING)

        val result = fixture.backend.execute(session(TeXTarget.LaTeX()), query)

        assertEquals("undefined", assertIs<QueryResult.Meaning>(result).text)
    }

    @Test
    fun `a register value is returned from one combined document`() {
        val fixture = fixture()
        fixture.runner.meaningText = "\\dimen124"
        fixture.runner.valueText = "345.0pt"
        val query = query("textwidth", QueryKind.VALUE)

        val result = fixture.backend.execute(session(TeXTarget.LaTeX()), query)

        assertEquals("345.0pt", assertIs<QueryResult.Value>(result, result.toString()).text)
        assertEquals(
            1,
            fixture.runner.commands.count {
                it.executable?.endsWith("pdftex") == true &&
                    it.arguments.any { argument -> argument.startsWith("-jobname=") }
            },
        )
        assertEquals(1, fixture.runner.documents.size)
        assertEquals(1, fixture.runner.documents.count { document -> "MEANING-BEGIN@@" in document })
        assertEquals(1, fixture.runner.documents.count { document -> "VALUE-BEGIN@@" in document })
    }

    @Test
    fun `a command without a value is not found`() {
        val fixture = fixture()
        fixture.runner.meaningText = "macro:->body"
        val query = query("section", QueryKind.VALUE)

        val result = fixture.backend.execute(session(TeXTarget.LaTeX()), query)

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.NOT_FOUND, failure.diagnostic.kind)
        assertContains(failure.diagnostic.message, "does not contain a value")
    }

    @Test
    fun `an undefined value is not found`() {
        val fixture = fixture()
        fixture.runner.meaningText = "undefined"
        val query = query("missing", QueryKind.VALUE)

        val result = fixture.backend.execute(session(TeXTarget.LaTeX()), query)

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.NOT_FOUND, failure.diagnostic.kind)
        assertContains(failure.diagnostic.message, "undefined")
    }

    @Test
    fun `a compile error is reported separately from a tool error`() {
        val fixture = fixture()
        fixture.runner.engineResult =
            ProcessResult(
                exitCode = 1,
                standardOutput = "! LaTeX Error: bad context.\n",
                standardError = "",
            )
        val query = query("section", QueryKind.MEANING)

        val result = fixture.backend.execute(session(TeXTarget.LaTeX()), query)

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.COMPILE_ERROR, failure.diagnostic.kind)
        assertEquals(1, failure.diagnostic.exitCode)
    }

    @Test
    fun `a non-zero engine exit without a compile error is a tool error`() {
        val fixture = fixture()
        fixture.runner.engineResult = ProcessResult(2, "", "the engine refused the format")
        val query = query("section", QueryKind.MEANING)

        val result = fixture.backend.execute(session(TeXTarget.LaTeX()), query)

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.TOOL_ERROR, failure.diagnostic.kind)
        assertEquals(2, failure.diagnostic.exitCode)
    }

    @Test
    fun `a missing protocol answer is malformed output`() {
        val fixture = fixture()
        fixture.runner.engineResult = ProcessResult(0, "ordinary TeX output", "")
        val query = query("section", QueryKind.MEANING)

        val result = fixture.backend.execute(session(TeXTarget.LaTeX()), query)

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.MALFORMED_OUTPUT, failure.diagnostic.kind)
    }

    @Test
    fun `all missing host assets are reported deterministically`() {
        val fixture = fixture()
        fixture.fileSystem.executables.clear()
        fixture.runner.kpsePaths.clear()
        val query = query("section", QueryKind.MEANING)
        val session =
            session(
                TeXTarget.LaTeX(),
                documentClass = DocumentClass("missingclass"),
                dependencies = listOf(PackageDependency("missingpackage")),
            )

        val result = fixture.backend.execute(session, query)

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.MISSING_ASSET, failure.diagnostic.kind)
        assertContains(failure.diagnostic.message, "TeX engine: pdftex")
        assertContains(failure.diagnostic.message, "host tool: kpsewhich")
        assertContains(failure.diagnostic.message, "TeX format: pdflatex")
        assertContains(failure.diagnostic.message, "missingclass.cls")
        assertContains(failure.diagnostic.message, "missingpackage.sty")
        assertTrue(
            failure.diagnostic.message.indexOf("TeX engine") <
                failure.diagnostic.message.indexOf("host tool"),
        )
    }

    @Test
    fun `a TeX-side missing asset is reported as a missing asset`() {
        val fixture = fixture()
        val query = query("section", QueryKind.MEANING)
        val session =
            session(
                TeXTarget.LaTeX(),
                dependencies = listOf(PackageDependency("missingpackage")),
            )
        fixture.runner.engineResult = null
        fixture.runner.kpsePaths.remove("missingpackage.sty")

        val result = fixture.backend.execute(session, query)

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.MISSING_ASSET, failure.diagnostic.kind)
        assertContains(failure.diagnostic.message, "missingpackage.sty")
    }

    @Test
    fun `an origin is found in the loaded source files`() {
        val fixture = fixture()
        fixture.fileSystem.files["/tex/article.cls"] = "\\newcommand\\section{body}\n"
        val query = query("section", QueryKind.ORIGIN)

        val result = fixture.backend.execute(session(TeXTarget.LaTeX()), query)

        val origin = assertIs<QueryResult.Origin>(result)
        assertEquals("article.cls", origin.origin.fileName)
        assertEquals("/tex/article.cls", origin.origin.path)
    }

    @Test
    fun `an origin uses the engine-reported file without requiring textual source`() {
        val fixture = fixture()
        fixture.fileSystem.files["/tex/article.cls"] = "\\cs_set_eq:NN\\section\\other\n"
        val query = query("section", QueryKind.ORIGIN)

        val result = fixture.backend.execute(session(TeXTarget.LaTeX()), query)

        val origin = assertIs<QueryResult.Origin>(result)
        assertEquals("article.cls", origin.origin.fileName)
        assertEquals("/tex/article.cls", origin.origin.path)
    }

    @Test
    fun `an origin path is normalized`() {
        val fixture = fixture()
        fixture.runner.originFile = "/tex/base/../article.cls"
        val query = query("section", QueryKind.ORIGIN)

        val result = fixture.backend.execute(session(TeXTarget.LaTeX()), query)

        val origin = assertIs<QueryResult.Origin>(result)
        assertEquals("/tex/article.cls", origin.origin.path)
    }

    @Test
    fun `an ambiguous relative origin is not found`() {
        val fixture = fixture()
        fixture.runner.originFile = "config.sty"
        fixture.runner.recorderInputs = listOf("/one/config.sty", "/two/config.sty")
        val query = query("section", QueryKind.ORIGIN)

        val result = fixture.backend.execute(session(TeXTarget.LaTeX()), query)

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.NOT_FOUND, failure.diagnostic.kind)
    }

    @Test
    fun `a source excerpt keeps its file line and text`() {
        val fixture = fixture()
        fixture.fileSystem.files["/tex/article.cls"] =
            "\\newcommand\\section{%\n  body\n}\n"
        val query = query("section", QueryKind.SOURCE)

        val result = fixture.backend.execute(session(TeXTarget.LaTeX()), query)

        val source = assertIs<QueryResult.Source>(result)
        assertEquals("/tex/article.cls", source.excerpt.location?.file)
        assertEquals(1, source.excerpt.location?.line)
        assertEquals("\\newcommand\\section{%\n  body\n}", source.excerpt.text)
    }

    @Test
    fun `a missing source definition is not found`() {
        val fixture = fixture()
        val query = query("section", QueryKind.SOURCE)

        val result = fixture.backend.execute(session(TeXTarget.LaTeX()), query)

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.NOT_FOUND, failure.diagnostic.kind)
    }

    @Test
    fun `a primitive source is not found even when a nested definition exists`() {
        val fixture = fixture()
        fixture.runner.meaningText = "\\par"
        fixture.fileSystem.files["/tex/plain.tex"] =
            "\\def\\helper{\\def\\par{body}}\n"
        val query = query("par", QueryKind.SOURCE)

        val result = fixture.backend.execute(session(TeXTarget.Plain()), query)

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.NOT_FOUND, failure.diagnostic.kind)
    }

    @Test
    fun `a process-boundary failure remains exceptional`() {
        val fixture = fixture()
        fixture.runner.processFailure = ProcessException("the boundary broke")
        val query = query("section", QueryKind.MEANING)

        val failure =
            assertFailsWith<ProcessException> {
                fixture.backend.execute(session(TeXTarget.LaTeX()), query)
            }
        assertContains(failure.message.orEmpty(), "the boundary broke")
        assertFalse(failure is ProcessUnavailableException)
    }

    @Test
    fun `an unavailable engine command is distinguished from a boundary failure`() {
        val fixture = fixture()
        fixture.runner.processFailure = ProcessUnavailableException("could not spawn")
        val query = query("section", QueryKind.MEANING)

        val failure =
            assertFailsWith<ProcessUnavailableException> {
                fixture.backend.execute(session(TeXTarget.LaTeX()), query)
            }
        assertContains(failure.message.orEmpty(), "could not spawn")
    }

    @Test
    fun `a failed document write is a tool error`() {
        val fixture = fixture()
        fixture.fileSystem.writesSucceed = false
        val query = query("section", QueryKind.MEANING)

        val result = fixture.backend.execute(session(TeXTarget.LaTeX()), query)

        val failure = assertIs<QueryResult.Failure>(result)
        assertEquals(InspectionFailureKind.TOOL_ERROR, failure.diagnostic.kind)
    }

    @Test
    fun `version and availability report the configured pdf engine`() {
        val fixture = fixture()

        assertContains(fixture.backend.version(), "pdftex")
        assertTrue(fixture.backend.isAvailable())
    }

    @Test
    fun `availability is false when the engine cannot be reached`() {
        val fixture = fixture()
        fixture.fileSystem.executables.remove("pdftex")
        fixture.fileSystem.executables.remove("luatex")
        fixture.fileSystem.executables.remove("xetex")
        fixture.fileSystem.executables.remove("context")

        assertFalse(fixture.backend.isAvailable())
        assertEquals("unavailable", fixture.backend.version())
    }

    @Test
    fun `plain inputs are loaded before the probe`() {
        val fixture = fixture()
        val query = query("noindent", QueryKind.MEANING)
        val session = session(TeXTarget.Plain(), dependencies = listOf(InputDependency("answers.tex")))

        val result = fixture.backend.execute(session, query)

        assertIs<QueryResult.Meaning>(result)
        val document = fixture.runner.documents.first { "answers.tex" in it }
        assertTrue(document.indexOf("\\input{answers.tex}") < document.indexOf("MEANING-BEGIN"))
    }

    @Test
    fun `backend probes and asset resolution are memoized across calls`() {
        val fixture = fixture()
        val session = session(TeXTarget.Plain())

        assertTrue(fixture.backend.isAvailable())
        assertIs<QueryResult.Meaning>(fixture.backend.execute(session, query("first", QueryKind.MEANING)))
        val firstCommands = fixture.runner.commands.size
        assertIs<QueryResult.Meaning>(fixture.backend.execute(session, query("second", QueryKind.MEANING)))

        assertEquals(2, fixture.runner.commands.count { command -> command.arguments == listOf("--version") })
        assertEquals(
            1,
            fixture.runner.commands.count { command ->
                command.executable?.endsWith("kpsewhich") == true &&
                    command.arguments.any { argument -> argument.startsWith("--format=fmt") }
            },
        )
        assertEquals(2, fixture.runner.documents.size)
        assertEquals(firstCommands + 1, fixture.runner.commands.size)
    }

    @Test
    fun `backend keeps distinct queries isolated even when probes are cached`() {
        val fixture = fixture()
        val session = session(TeXTarget.Plain())
        fixture.runner.meaningText = "macro:->first"

        val first = assertIs<QueryResult.Meaning>(fixture.backend.execute(session, query("alpha", QueryKind.MEANING)))
        fixture.runner.meaningText = "macro:->second"
        val second = assertIs<QueryResult.Meaning>(fixture.backend.execute(session, query("beta", QueryKind.MEANING)))

        assertEquals("macro:->first", first.text)
        assertEquals("macro:->second", second.text)
        assertEquals(2, fixture.runner.documents.size)
        assertTrue(first.query != second.query)
    }

    @Test
    fun `backend value and meaning use focused documents with cached probes`() {
        val fixture = fixture()
        fixture.runner.meaningText = "\\dimen124"
        fixture.runner.valueText = "345.0pt"
        val session = session(TeXTarget.Plain())

        assertIs<QueryResult.Meaning>(fixture.backend.execute(session, query("noindent", QueryKind.MEANING)))
        assertIs<QueryResult.Value>(fixture.backend.execute(session, query("noindent", QueryKind.VALUE)))

        assertEquals(2, fixture.runner.commands.count { command -> command.arguments == listOf("--version") })
        assertEquals(2, fixture.runner.documents.size)
        assertEquals(2, fixture.runner.documents.count { document -> "MEANING-BEGIN@@" in document })
        assertEquals(1, fixture.runner.documents.count { document -> "VALUE-BEGIN@@" in document })
    }

    @Test
    fun `resolved stamp paths expose cached dependency format and source assets without new processes`() {
        val fixture = fixture()
        val session =
            session(
                TeXTarget.LaTeX(),
                documentClass = DocumentClass("article"),
                dependencies = listOf(PackageDependency("amsmath")),
            )
        val meaningQuery = Query.Meaning(ControlSequence("section"))

        fixture.backend.execute(session, meaningQuery)
        val commandCount = fixture.runner.commands.size
        val meaningStamps = fixture.backend.resolvedStampPaths(session, meaningQuery)
        assertEquals(commandCount, fixture.runner.commands.size)
        assertContains(meaningStamps, "/formats/pdflatex.fmt")
        assertContains(meaningStamps, "/tex/article.cls")
        assertContains(meaningStamps, "/tex/amsmath.sty")
        assertFalse(meaningStamps.any { path -> path.startsWith("/bin/") })

        val inspectQuery = Query.Inspect(ControlSequence("section"))
        val inspection = fixture.backend.execute(session, inspectQuery)
        val inspectCommandCount = fixture.runner.commands.size
        val inspectStamps = fixture.backend.resolvedStampPaths(session, inspectQuery)
        assertIs<QueryResult.Inspect>(inspection)
        assertEquals(inspectCommandCount, fixture.runner.commands.size)
        assertContains(inspectStamps, "/formats/pdflatex.fmt")
        assertContains(inspectStamps, "/tex/article.cls")
        assertContains(inspectStamps, "/tex/amsmath.sty")
        assertContains(inspectStamps, "/tex/latex.ltx")
    }

    @Test
    fun `uncached resolved stamp path queries stay empty without launching work`() {
        val fixture = fixture()
        val session =
            session(
                TeXTarget.LaTeX(),
                documentClass = DocumentClass("article"),
                dependencies = listOf(PackageDependency("amsmath")),
            )
        val queries =
            listOf(
                Query.Meaning(ControlSequence("section")),
                Query.Value(ControlSequence("hsize")),
                Query.Origin(ControlSequence("section")),
                Query.Source(ControlSequence("section")),
                Query.Inspect(ControlSequence("section")),
                Query.EnvironmentEndpoints("quote"),
                Query.PGFKey("/key"),
                Query.DefinitionCatalog(),
                Query.ComponentMetadata("amsmath", ComponentKind.PACKAGE),
            )

        queries.forEach { query ->
            assertTrue(
                fixture.backend.resolvedStampPaths(session, query).isEmpty(),
                "Expected no stamp paths for uncached $query",
            )
        }
        assertEquals(0, fixture.runner.commands.size)
    }

    private fun fixture(workingDirectory: String? = null): Fixture {
        val fileSystem = FakeEngineFileSystem()
        val runner = FakeEngineRunner(fileSystem)
        val backend =
            TeXEngineBackend(
                runner = runner,
                configuration =
                    TeXEngineConfiguration(
                        executables = TeXEngineExecutables(),
                        kpseWhich = "kpsewhich",
                        workingDirectory = workingDirectory,
                        timeout = null,
                    ),
                fileSystem = fileSystem,
            )
        return Fixture(backend, runner, fileSystem)
    }

    private fun query(
        name: String,
        kind: QueryKind,
    ): Query<*> = engineQuery(name, kind)

    private fun session(
        target: TeXTarget,
        documentClass: DocumentClass? = null,
        dependencies: List<org.islandoftex.cartouche.TeXDependency<*>> = emptyList(),
        texOptions: List<String> = emptyList(),
        temporaryDirectory: String? = null,
    ): InspectionSession =
        InspectionSession(
            target = target,
            documentClass = documentClass,
            dependencies = dependencies,
            contexts = emptyList(),
            texOptions = texOptions,
            temporaryDirectory = temporaryDirectory,
        )

    private data class Fixture(
        val backend: TeXEngineBackend,
        val runner: FakeEngineRunner,
        val fileSystem: FakeEngineFileSystem,
    )
}
