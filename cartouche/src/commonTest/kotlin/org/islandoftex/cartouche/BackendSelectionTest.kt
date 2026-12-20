// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche

import org.islandoftex.cartouche.spi.InspectionBackend
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class BackendSelectionTest {
    @Test
    fun `the fluent facade uses the selected backend`() {
        val backend = RecordingBackend()

        val result =
            Cartouche
                .withBackend(backend)
                .forPlainTeX()
                .execute(Query.Meaning(ControlSequence("section")))

        assertEquals("custom:section", assertIs<QueryResult.Meaning>(result).text)
        assertEquals("custom backend 1.0", backend.version)
        assertTrue(backend.available)
        assertEquals(TeXTarget.Plain(), backend.lastSession?.target)
        assertEquals(QueryKind.MEANING, backend.lastQuery?.kind)
    }

    @Test
    fun `the fluent facade forwards the complete session`() {
        val backend = RecordingBackend()
        val context = InspectionContext.Before("\\relax")
        val scope =
            Cartouche
                .withBackend(backend)
                .forLaTeX(TeXEngine.LUA, development = true)
                .withClass(DocumentClass("article", "11pt"))
                .withDependency(PackageDependency("amsmath"))
                .withContext(context)
                .withTexOption("-recorder")
                .withTemporaryDirectory("/tmp/cartouche")

        scope.execute(Query.Meaning(ControlSequence("section")))

        val session = assertNotNull(backend.lastSession)
        assertEquals(TeXTarget.LaTeX(TeXEngine.LUA, development = true), session.target)
        assertEquals(DocumentClass("article", "11pt"), session.documentClass)
        assertEquals(listOf(PackageDependency("amsmath")), session.dependencies)
        assertEquals(listOf(context), session.contexts)
        assertEquals(listOf("-recorder"), session.texOptions)
        assertEquals("/tmp/cartouche", session.temporaryDirectory)
    }

    @Test
    fun `the DSL facade uses the selected backend`() {
        val backend = RecordingBackend()

        val report =
            cartoucheWithBackend(backend) {
                latex {
                    meaning("section")
                    value("hsize")
                }
            }

        assertEquals(2, report.results.size)
        assertEquals(
            "custom:section",
            assertIs<QueryResult.Meaning>(report.results[0]).text,
        )
        assertEquals(
            "custom:value:hsize",
            assertIs<QueryResult.Value>(report.results[1]).text,
        )
        assertEquals(TeXTarget.LaTeX(), backend.lastSession?.target)
        assertEquals(
            listOf<Query<*>>(
                Query.Meaning(ControlSequence("section")),
                Query.Value(ControlSequence("hsize")),
            ),
            backend.queries,
        )
    }

    @Test
    fun `the DSL facade forwards the complete session`() {
        val backend = RecordingBackend()

        cartoucheWithBackend(backend) {
            latex {
                documentClass("article", "11pt")
                usePackage("amsmath")
                preamble()
                before("\\relax")
                temporaryDirectory("/tmp/cartouche")
                meaning("section")
            }
        }

        val session = assertNotNull(backend.lastSession)
        assertEquals(DocumentClass("article", "11pt"), session.documentClass)
        assertEquals(listOf(PackageDependency("amsmath")), session.dependencies)
        assertEquals(
            listOf(
                InspectionContext.Preamble,
                InspectionContext.Before("\\relax"),
            ),
            session.contexts,
        )
        assertEquals("/tmp/cartouche", session.temporaryDirectory)
    }

    @Test
    fun `the DSL forwards exact TeX options without splitting them`() {
        val backend = RecordingBackend()

        cartoucheWithBackend(backend) {
            latex {
                texOption("job name=with space")
                meaning("section")
            }
        }

        val session = assertNotNull(backend.lastSession)
        assertEquals(listOf("job name=with space"), session.texOptions)
    }

    @Test
    fun `the fluent facade forwards a complete ConTeXt session`() {
        val backend = RecordingBackend()
        val contexts =
            listOf(
                InspectionContext.Environment("itemize"),
                InspectionContext.Before("\\before"),
                InspectionContext.After("\\after"),
                InspectionContext.OtherCode("\\other"),
            )
        val scope =
            Cartouche
                .withBackend(backend)
                .forConTeXt()
                .withDependency(ModuleDependency("mymodule"))
                .withDependency(EnvironmentFileDependency("myenv.tex"))
                .withDependency(ProductDependency("myproduct"))
                .withDependency(ComponentDependency("mycomponent.tex"))
                .withContext(contexts[0])
                .withContext(contexts[1])
                .withContext(contexts[2])
                .withContext(contexts[3])
                .withTexOption("--compact")
                .withTemporaryDirectory("/tmp/cartouche")

        val result = scope.execute(Query.Meaning(ControlSequence("section")))

        assertEquals("custom:section", assertIs<QueryResult.Meaning>(result).text)
        val session = assertNotNull(backend.lastSession)
        assertEquals(TeXTarget.Context(), session.target)
        assertEquals(
            listOf(
                ModuleDependency("mymodule"),
                EnvironmentFileDependency("myenv.tex"),
                ProductDependency("myproduct"),
                ComponentDependency("mycomponent.tex"),
            ),
            session.dependencies,
        )
        assertEquals(contexts, session.contexts)
        assertEquals(listOf("--compact"), session.texOptions)
        assertEquals("/tmp/cartouche", session.temporaryDirectory)
    }

    @Test
    @Suppress("LongMethod")
    fun `the DSL facade forwards a complete ConTeXt session`() {
        val backend = RecordingBackend()

        val report =
            cartoucheWithBackend(backend) {
                context {
                    module("mymodule")
                    environmentFile("myenv.tex")
                    product("myproduct")
                    component("mycomponent.tex")
                    environment("itemize")
                    before("\\before")
                    after("\\after")
                    otherCode("\\other")
                    texOption("--compact")
                    temporaryDirectory("/tmp/cartouche")
                    inspect("section")
                    meaning("section")
                    value("textwidth")
                    environmentEndpoints("itemize")
                    definitions()
                    componentMetadata("myproduct", ComponentKind.PRODUCT)
                    componentMetadata("mycomponent", ComponentKind.COMPONENT)
                }
            }

        assertEquals(7, report.results.size)
        val session = assertNotNull(backend.lastSession)
        assertEquals(TeXTarget.Context(), session.target)
        assertEquals(
            listOf(
                ModuleDependency("mymodule"),
                EnvironmentFileDependency("myenv.tex"),
                ProductDependency("myproduct"),
                ComponentDependency("mycomponent.tex"),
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
        assertEquals(
            listOf<Query<*>>(
                Query.Inspect(ControlSequence("section")),
                Query.Meaning(ControlSequence("section")),
                Query.Value(ControlSequence("textwidth")),
                Query.EnvironmentEndpoints("itemize"),
                Query.DefinitionCatalog(),
                Query.ComponentMetadata("myproduct", ComponentKind.PRODUCT),
                Query.ComponentMetadata("mycomponent", ComponentKind.COMPONENT),
            ),
            backend.queries,
        )
    }

    @Test
    fun `a ConTeXt DSL target rejects an incompatible engine before calling the backend`() {
        val backend = RecordingBackend()

        assertFailsWith<IllegalArgumentException> {
            cartoucheWithBackend(backend) {
                context(engine = TeXEngine.PDF) {
                    meaning("section")
                }
            }
        }

        assertEquals(0, backend.callCount)
    }

    @Test
    fun `ConTeXt scopes reject LaTeX component metadata before calling the backend`() {
        val backend = RecordingBackend()

        assertFailsWith<InvalidRequestException> {
            cartoucheWithBackend(backend) {
                context {
                    componentMetadata("amsmath", ComponentKind.PACKAGE)
                    meaning("section")
                }
            }
        }

        assertEquals(0, backend.callCount)
    }

    @Test
    fun `the DSL rejects an invalid query before calling the backend`() {
        val backend = RecordingBackend()

        assertFailsWith<IllegalArgumentException> {
            cartoucheWithBackend(backend) {
                plainTeX {
                    meaning("two words")
                }
            }
        }

        assertEquals(0, backend.callCount)
    }

    @Test
    fun `the facade rejects a second document class before calling the backend`() {
        val backend = RecordingBackend()
        val scope = Cartouche.withBackend(backend).forLaTeX().withClass(DocumentClass("article"))

        assertFailsWith<InvalidRequestException> {
            scope.withClass(DocumentClass("book"))
        }

        assertEquals(0, backend.callCount)
    }

    @Test
    fun `the facade preserves a process exception from the backend`() {
        val backend = RecordingBackend()
        val expected = ProcessException("backend boundary failed")
        backend.failure = expected

        val actual =
            assertFailsWith<ProcessException> {
                Cartouche
                    .withBackend(backend)
                    .forPlainTeX()
                    .execute(Query.Meaning(ControlSequence("section")))
            }

        assertSame(expected, actual)
    }

    @Test
    fun `the runner constructor stays unambiguous for dual implementations`() {
        val boundary = DualBoundary()

        val runnerSelection: Cartouche = Cartouche(boundary)
        val backendSelection: Cartouche = Cartouche.withBackend(boundary)

        assertTrue(runnerSelection.backendVersion.isNotEmpty())
        assertEquals("dual 1.0", backendSelection.backendVersion)
    }

    @Test
    fun `the facade reports the selected backend status`() {
        val backend = RecordingBackend()

        assertEquals("custom backend 1.0", Cartouche.withBackend(backend).backendVersion)
        assertTrue(Cartouche.withBackend(backend).isAvailable)
        assertEquals("custom", Cartouche.withBackend(backend).capabilities.backendName)

        backend.available = false
        assertFalse(Cartouche.withBackend(backend).isAvailable)
    }

    @Test
    fun `the default constructors select the transitional backend without running it`() {
        assertNotNull(Cartouche())
        assertFailsWith<InvalidRequestException> {
            cartouche {}
        }
    }

    private class DualBoundary :
        ProcessRunner,
        InspectionBackend {
        override val name: String = "dual"

        override fun run(command: ProcessCommand): ProcessResult =
            ProcessResult(
                exitCode = 0,
                standardOutput = "\\section:\nmacro:->section",
                standardError = "",
            )

        override fun execute(
            session: InspectionSession,
            query: Query<*>,
        ): QueryResult =
            when (query) {
                is Query.Meaning -> {
                    QueryResult.Meaning(query, "dual:${query.controlSequence.name}")
                }

                else -> {
                    QueryResult.Failure(
                        query,
                        InspectionDiagnostic(InspectionFailureKind.UNSUPPORTED, "unsupported", null),
                    )
                }
            }

        override fun version(): String = "dual 1.0"

        override fun isAvailable(): Boolean = true

        override fun capabilities(): BackendCapabilities =
            BackendCapabilities(
                backendName = name,
                backendVersion = version(),
                available = isAvailable(),
                formats = setOf(TeXFormat.PLAIN, TeXFormat.LATEX),
                engines = TeXEngine.entries.toSet(),
                queries = setOf(QueryKind.MEANING),
                features = emptySet(),
            )
    }

    private class RecordingBackend : InspectionBackend {
        override val name: String = "custom"
        var lastSession: InspectionSession? = null
        var lastQuery: Query<*>? = null
        val queries = mutableListOf<Query<*>>()
        var version: String = "custom backend 1.0"
        var available: Boolean = true
        var callCount: Int = 0
        var failure: ProcessException? = null

        override fun execute(
            session: InspectionSession,
            query: Query<*>,
        ): QueryResult {
            callCount += 1
            lastSession = session
            lastQuery = query
            queries += query
            failure?.let { throw it }
            return when (query) {
                is Query.Meaning -> {
                    QueryResult.Meaning(query, "custom:${query.controlSequence.name}")
                }

                is Query.Value -> {
                    QueryResult.Value(query, "custom:value:${query.controlSequence.name}")
                }

                is Query.Origin -> {
                    QueryResult.Origin(
                        query,
                        DefinitionOrigin("latex.ltx", "/tex/latex.ltx"),
                    )
                }

                is Query.Source -> {
                    QueryResult.Source(
                        query,
                        SourceExcerpt(
                            text = "definition",
                            location = SourceLocation("latex.ltx", 1),
                        ),
                    )
                }

                else -> {
                    QueryResult.Failure(
                        query,
                        InspectionDiagnostic(InspectionFailureKind.UNSUPPORTED, "unsupported", null),
                    )
                }
            }
        }

        override fun version(): String = version

        override fun isAvailable(): Boolean = available

        override fun capabilities(): BackendCapabilities =
            BackendCapabilities(
                backendName = name,
                backendVersion = version,
                available = available,
                formats = setOf(TeXFormat.PLAIN, TeXFormat.LATEX),
                engines = TeXEngine.entries.toSet(),
                queries =
                    setOf(
                        QueryKind.MEANING,
                        QueryKind.VALUE,
                        QueryKind.ORIGIN,
                        QueryKind.SOURCE,
                    ),
                features = emptySet(),
            )
    }
}
