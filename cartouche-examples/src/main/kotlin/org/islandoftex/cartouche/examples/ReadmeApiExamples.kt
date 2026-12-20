// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.examples

import org.islandoftex.cartouche.Cartouche
import org.islandoftex.cartouche.ComponentKind
import org.islandoftex.cartouche.ContextInspectionScope
import org.islandoftex.cartouche.DefinitionCatalogDetail
import org.islandoftex.cartouche.DefinitionCatalogScope
import org.islandoftex.cartouche.DocumentClass
import org.islandoftex.cartouche.EnvironmentFileDependency
import org.islandoftex.cartouche.InspectionContext
import org.islandoftex.cartouche.LaTeXInspectionScope
import org.islandoftex.cartouche.ModuleDependency
import org.islandoftex.cartouche.PGFKeyMode
import org.islandoftex.cartouche.PackageDependency
import org.islandoftex.cartouche.PlainTeXInspectionScope
import org.islandoftex.cartouche.ProcessResult
import org.islandoftex.cartouche.ProcessRunner
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.QueryReport
import org.islandoftex.cartouche.RheaProcessRunner
import org.islandoftex.cartouche.TeXEngine
import org.islandoftex.cartouche.cartoucheWithBackend
import org.islandoftex.cartouche.engine.TeXEngineBackend
import org.islandoftex.cartouche.engine.TeXEngineConfiguration
import org.islandoftex.cartouche.engine.TeXEngineExecutables
import org.islandoftex.cartouche.texdef.TexdefBackend
import kotlin.time.Duration.Companion.seconds

/** Builds the documented context-heavy fluent LaTeX scope. */
public fun readmeContextScope(): LaTeXInspectionScope =
    Cartouche()
        .forLaTeX(TeXEngine.PDF)
        .withClass(DocumentClass("article", "11pt"))
        .withDependency(PackageDependency("amsmath", "fleqn"))
        .withContext(InspectionContext.Environment("itemize"))
        .withContext(InspectionContext.Before("\\message{before}"))
        .withContext(InspectionContext.After("\\message{after}"))
        .withContext(InspectionContext.Preamble)

/** Builds the documented fluent ConTeXt scope over the first-party backend. */
public fun readmeConTeXtBackendScope(): ContextInspectionScope =
    Cartouche
        .withBackend(readmeEngineConfigurationBackend())
        .forConTeXt()
        .withDependency(ModuleDependency("mymodule"))
        .withDependency(EnvironmentFileDependency("myenv.tex"))
        .withContext(InspectionContext.Environment("itemize"))
        .withContext(InspectionContext.Before("\\message{before}"))
        .withContext(InspectionContext.After("\\message{after}"))

/** Builds and runs the documented ConTeXt DSL query over the first-party backend. */
public fun readmeConTeXtDslReport(): QueryReport =
    cartoucheWithBackend(readmeEngineConfigurationBackend()) {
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

/** Executes the documented ordered batch covering every query family. */
public fun readmeBatchReport(): QueryReport =
    Cartouche()
        .forLaTeX()
        .executeAll(
            listOf(
                Query.EnvironmentEndpoints("itemize"),
                Query.PGFKey("/tikz/draw", PGFKeyMode.EXACT),
                Query.DefinitionCatalog(
                    scope = DefinitionCatalogScope.SESSION,
                    detail = DefinitionCatalogDetail.FULL,
                ),
                Query.ComponentMetadata("amsmath", ComponentKind.PACKAGE),
            ),
        )

/** Constructs the configured first-party engine backend shown in the README. */
public fun readmeEngineConfigurationBackend(): TeXEngineBackend =
    TeXEngineBackend(
        runner = RheaProcessRunner(),
        configuration =
            TeXEngineConfiguration(
                executables = TeXEngineExecutables(luaTeX = "/opt/texbin/luatex"),
                workingDirectory = "/work/project",
                timeout = 30.seconds,
            ),
    )

/** Constructs the injectable process runner shown in the README. */
public fun readmeProcessRunner(): PlainTeXInspectionScope {
    val runner =
        ProcessRunner {
            ProcessResult(exitCode = 0, standardOutput = "", standardError = "")
        }
    return Cartouche(runner).forPlainTeX()
}

/** Constructs the direct transitional backend shown in the README. */
public fun readmeTexdefBackend(): LaTeXInspectionScope =
    Cartouche
        .withBackend(TexdefBackend(RheaProcessRunner("/opt/texbin/texdef")))
        .forLaTeX()
