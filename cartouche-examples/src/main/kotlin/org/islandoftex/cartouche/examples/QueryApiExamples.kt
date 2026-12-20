// SPDX-License-Identifier: BSD-3-Clause
@file:Suppress("TooManyFunctions")

package org.islandoftex.cartouche.examples

import org.islandoftex.cartouche.BackendCapabilities
import org.islandoftex.cartouche.Cartouche
import org.islandoftex.cartouche.ContextInspectionScope
import org.islandoftex.cartouche.ControlSequence
import org.islandoftex.cartouche.DocumentClass
import org.islandoftex.cartouche.EnvironmentFileDependency
import org.islandoftex.cartouche.InspectionContext
import org.islandoftex.cartouche.InspectionDiagnostic
import org.islandoftex.cartouche.InspectionFailureKind
import org.islandoftex.cartouche.InspectionSession
import org.islandoftex.cartouche.LaTeXInspectionScope
import org.islandoftex.cartouche.ModuleDependency
import org.islandoftex.cartouche.PackageDependency
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.QueryKind
import org.islandoftex.cartouche.QueryReport
import org.islandoftex.cartouche.QueryResult
import org.islandoftex.cartouche.RheaProcessRunner
import org.islandoftex.cartouche.TeXEngine
import org.islandoftex.cartouche.TeXFormat
import org.islandoftex.cartouche.TeXTarget
import org.islandoftex.cartouche.cache.CachedInspectionBackend
import org.islandoftex.cartouche.cache.InMemoryInspectionCache
import org.islandoftex.cartouche.cartouche
import org.islandoftex.cartouche.cartoucheWithBackend
import org.islandoftex.cartouche.engine.TeXEngineBackend
import org.islandoftex.cartouche.engine.TeXEngineExecutables
import org.islandoftex.cartouche.spi.InspectionBackend
import kotlin.time.Duration.Companion.seconds

/** Builds the fluent LaTeX scope shown in the README. */
public fun readmeFluentScope(): LaTeXInspectionScope =
    Cartouche()
        .forLaTeX(TeXEngine.LUA)
        .withClass(DocumentClass("article", "11pt"))
        .withDependency(PackageDependency("amsmath"))
        .withDependency(PackageDependency("xparse", "log-declarations=false"))

/** Executes the fluent meaning query shown in the README. */
public fun readmeFluentMeaning(): QueryResult = readmeFluentScope().execute(Query.Meaning(ControlSequence("section")))

/** Builds and runs the unified DSL query shown in the README. */
public fun readmeDslReport(): QueryReport =
    cartouche {
        latex(engine = TeXEngine.LUA) {
            documentClass("article", "11pt")
            usePackage("amsmath")
            environment("itemize")
            inspect("section")
            meaning("textwidth")
        }
    }

/** Constructs the first-party engine backend shown in the README. */
public fun readmeEngineBackend(): TeXEngineBackend =
    TeXEngineBackend(
        runner = RheaProcessRunner(),
        executables =
            TeXEngineExecutables(
                pdfTeX = "pdftex",
                luaTeX = "luatex",
                xeTeX = "xetex",
                context = "context",
            ),
        workingDirectory = null,
        timeout = 30.seconds,
    )

/** Constructs the documented fluent query. */
public fun documentedFluentMeaning(): QueryResult =
    Cartouche()
        .forLaTeX(TeXEngine.LUA)
        .withClass(DocumentClass("article", "11pt"))
        .withDependency(PackageDependency("amsmath"))
        .withDependency(PackageDependency("xparse", "log-declarations=false"))
        .execute(Query.Meaning(ControlSequence("section")))

/** Constructs the documented LaTeX DSL query. */
public fun documentedDslReport(): QueryReport =
    cartouche {
        latex(engine = TeXEngine.LUA) {
            documentClass("article", "11pt")
            usePackage("amsmath")
            usePackage("xparse", "log-declarations=false")

            meaning("section")
            value("textwidth")
            origin("section")
            source("section")
        }
    }

/** Builds the fluent ConTeXt scope shown in the README. */
public fun readmeConTeXtScope(): ContextInspectionScope =
    Cartouche()
        .forConTeXt()
        .withDependency(ModuleDependency("mymodule"))
        .withDependency(EnvironmentFileDependency("myenv.tex"))
        .withContext(InspectionContext.Environment("itemize"))
        .withContext(InspectionContext.Before("\\message{before}"))
        .withContext(InspectionContext.After("\\message{after}"))

/** Constructs the documented ConTeXt DSL query. */
public fun documentedContextDslReport(backend: InspectionBackend): QueryReport =
    cartoucheWithBackend(backend) {
        context {
            module("mymodule")
            environmentFile("myenv.tex")
            environment("itemize")
            meaning("section")
            value("textwidth")
            origin("section")
            source("section")
        }
    }

/** Constructs a ConTeXt session directly for integrations that do not use the façade. */
public fun directContextSession(): InspectionSession =
    InspectionSession(
        target = TeXTarget.Context(),
        dependencies =
            listOf(
                ModuleDependency("mymodule"),
                EnvironmentFileDependency("myenv.tex"),
            ),
        contexts =
            listOf(
                InspectionContext.Environment("itemize"),
                InspectionContext.Before("\\message{before}"),
            ),
        texOptions = listOf("--compact"),
        temporaryDirectory = "/tmp/cartouche",
    )

/** Constructs a session directly for integrations that do not use the façade. */
public fun directSession(): InspectionSession =
    InspectionSession(
        target = TeXTarget.LaTeX(TeXEngine.LUA),
        documentClass = DocumentClass("article", "11pt"),
        dependencies = listOf(PackageDependency("amsmath", "fleqn")),
        contexts = listOf(InspectionContext.Environment("itemize")),
        texOptions = listOf("-file-line-error"),
        temporaryDirectory = "/tmp/cartouche",
    )

/** Wraps a backend with Cartouche's optional in-memory cache. */
public fun cachedExampleBackend(backend: InspectionBackend): InspectionBackend =
    CachedInspectionBackend(
        backend,
        InMemoryInspectionCache(),
    )

/** A minimal custom backend used to compile the backend-SPI example. */
public class ExampleBackend : InspectionBackend {
    override val name: String = "example"

    override fun execute(
        session: InspectionSession,
        query: Query<*>,
    ): QueryResult =
        when (query) {
            is Query.Meaning -> {
                QueryResult.Meaning(query, "example:${query.controlSequence.name}")
            }

            else -> {
                QueryResult.Failure(
                    query,
                    InspectionDiagnostic(
                        kind = InspectionFailureKind.UNSUPPORTED,
                        message = "This example backend only answers meaning queries.",
                        exitCode = null,
                    ),
                )
            }
        }

    override fun version(): String = "1.0"

    override fun isAvailable(): Boolean = true

    override fun capabilities(): BackendCapabilities =
        BackendCapabilities(
            backendName = name,
            backendVersion = version(),
            available = isAvailable(),
            formats = setOf(TeXFormat.LATEX),
            engines = setOf(TeXEngine.LUA),
            queries = setOf(QueryKind.MEANING),
            features = emptySet(),
        )
}
