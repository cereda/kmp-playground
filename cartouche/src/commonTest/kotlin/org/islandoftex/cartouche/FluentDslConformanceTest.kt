// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche

import org.islandoftex.cartouche.spi.InspectionBackend
import kotlin.test.Test
import kotlin.test.assertEquals

class FluentDslConformanceTest {
    @Test
    fun `equivalent fluent and DSL queries produce identical commands`() {
        val fluentRunner = conformanceRunner()
        val dslRunner = conformanceRunner()
        val queries =
            listOf(
                Query.Meaning(ControlSequence("section")),
                Query.Value(ControlSequence("textwidth")),
                Query.Origin(ControlSequence("section")),
                Query.Source(ControlSequence("section")),
            )

        Cartouche(fluentRunner)
            .forLaTeX(TeXEngine.LUA)
            .withClass(DocumentClass("article", "11pt"))
            .withDependency(PackageDependency("amsmath"))
            .withDependency(PackageDependency("xparse", "quiet"))
            .withContext(InspectionContext.Environment("itemize"))
            .withContext(InspectionContext.Before("\\before"))
            .withContext(InspectionContext.After("\\after"))
            .withContext(InspectionContext.OtherCode("\\other"))
            .withContext(InspectionContext.Preamble)
            .withContext(InspectionContext.BeforeClass)
            .executeAll(queries)

        cartouche(runner = dslRunner) {
            latex(engine = TeXEngine.LUA) {
                documentClass("article", "11pt")
                usePackage("amsmath")
                usePackage("xparse", "quiet")
                environment("itemize")
                before("\\before")
                after("\\after")
                otherCode("\\other")
                preamble()
                beforeClass()
                meaning("section")
                value("textwidth")
                origin("section")
                source("section")
            }
        }

        assertEquals(
            fluentRunner.commands.map { it.arguments },
            dslRunner.commands.map { it.arguments },
        )
    }

    @Test
    fun `equivalent fluent and DSL ConTeXt queries produce identical sessions`() {
        val fluentBackend = ContextRecordingBackend()
        val dslBackend = ContextRecordingBackend()
        val queries =
            listOf(
                Query.Meaning(ControlSequence("section")),
                Query.Value(ControlSequence("textwidth")),
                Query.Origin(ControlSequence("section")),
                Query.Source(ControlSequence("section")),
                Query.ComponentMetadata("myproduct", ComponentKind.PRODUCT),
                Query.ComponentMetadata("mycomponent", ComponentKind.COMPONENT),
            )

        Cartouche
            .withBackend(fluentBackend)
            .forConTeXt()
            .withDependency(ModuleDependency("mymodule"))
            .withDependency(EnvironmentFileDependency("myenv.tex"))
            .withDependency(ProductDependency("myproduct.tex"))
            .withDependency(ComponentDependency("mycomponent.tex"))
            .withContext(InspectionContext.Environment("itemize"))
            .withContext(InspectionContext.Before("\\before"))
            .withContext(InspectionContext.After("\\after"))
            .withContext(InspectionContext.OtherCode("\\other"))
            .withTexOption("--compact")
            .withTemporaryDirectory("/tmp/cartouche")
            .executeAll(queries)

        val report =
            cartoucheWithBackend(dslBackend) {
                context {
                    module("mymodule")
                    environmentFile("myenv.tex")
                    product("myproduct.tex")
                    component("mycomponent.tex")
                    environment("itemize")
                    before("\\before")
                    after("\\after")
                    otherCode("\\other")
                    texOption("--compact")
                    temporaryDirectory("/tmp/cartouche")
                    meaning("section")
                    value("textwidth")
                    origin("section")
                    source("section")
                    componentMetadata("myproduct", ComponentKind.PRODUCT)
                    componentMetadata("mycomponent", ComponentKind.COMPONENT)
                }
            }

        assertEquals(fluentBackend.session, dslBackend.session)
        assertEquals(fluentBackend.session, report.session)
        assertEquals(fluentBackend.queries, dslBackend.queries)
    }

    private fun conformanceRunner(): FakeProcessRunner =
        FakeProcessRunner { command ->
            val name = command.arguments.last()
            when {
                "--value" in command.arguments -> {
                    success("\\the\\$name:\n1pt")
                }

                "--source" in command.arguments -> {
                    success("% article.cls, line 1:\n\\newcommand\\$name{}")
                }

                "--Find" in command.arguments -> {
                    success("\\$name first defined in \"article.cls\".\n")
                }

                else -> {
                    success("\\$name:\nmacro:->$name")
                }
            }
        }
}

private class ContextRecordingBackend : InspectionBackend {
    override val name: String = "context-recording"
    var session: InspectionSession? = null
    val queries: MutableList<Query<*>> = mutableListOf()

    override fun execute(
        session: InspectionSession,
        query: Query<*>,
    ): QueryResult {
        this.session = session
        queries += query
        return when (query) {
            is Query.Meaning -> {
                QueryResult.Meaning(query, "macro:->${query.controlSequence.name}")
            }

            is Query.Value -> {
                QueryResult.Value(query, "1pt")
            }

            is Query.Origin -> {
                QueryResult.Origin(
                    query,
                    DefinitionOrigin("context.mkxl", "/tex/context.mkxl"),
                )
            }

            is Query.Source -> {
                QueryResult.Source(
                    query,
                    SourceExcerpt("\\def\\section{body}", SourceLocation("/tex/context.mkxl", 1)),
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

    override fun version(): String = "1.0"

    override fun isAvailable(): Boolean = true

    override fun capabilities(): BackendCapabilities =
        BackendCapabilities(
            backendName = name,
            backendVersion = version(),
            available = isAvailable(),
            formats = setOf(TeXFormat.CONTEXT),
            engines = setOf(TeXEngine.LUAMETATEX),
            queries = setOf(QueryKind.MEANING, QueryKind.VALUE),
            features = emptySet(),
        )
}
