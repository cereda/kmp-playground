// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.internal

import org.islandoftex.cartouche.ComponentKind
import org.islandoftex.cartouche.DefinitionCatalogDetail
import org.islandoftex.cartouche.DefinitionVisibility
import org.islandoftex.cartouche.DocumentClass
import org.islandoftex.cartouche.InputDependency
import org.islandoftex.cartouche.InspectionContext
import org.islandoftex.cartouche.InspectionSession
import org.islandoftex.cartouche.InvalidRequestException
import org.islandoftex.cartouche.PGFKeyMode
import org.islandoftex.cartouche.PackageDependency
import org.islandoftex.cartouche.ProcessCommand
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.TeXEngine
import org.islandoftex.cartouche.TeXTarget

/** Builds the exact `texdef` command line for one query. */
internal object TexdefCommandBuilder {
    /** Builds one command from a session and query. */
    fun build(
        session: InspectionSession,
        query: Query<*>,
    ): ProcessCommand {
        if (session.temporaryDirectory != null) {
            throw InvalidRequestException(
                "The transitional texdef backend cannot place Cartouche's generated " +
                    "inspection files in a requested temporary directory.",
            )
        }
        val arguments = mutableListOf("--tex=${session.target.commandName}")
        session.documentClass?.let { arguments += "--class=${it.commandValue()}" }
        session.dependencies.forEach { dependency ->
            arguments += "--package=${dependency.commandValue(session.target)}"
        }
        session.contexts.forEach { context ->
            arguments += context.commandArguments()
        }
        arguments += session.texOptions.commandArguments()
        arguments += query.commandArguments(session)
        query.positionalArguments().let { positional ->
            if (positional.isNotEmpty()) {
                // Getopt::Long otherwise consumes option-like names. The
                // end-of-options marker keeps names such as `-v` positional.
                arguments += "--"
                arguments += positional
            }
        }
        return ProcessCommand(arguments)
    }

    private fun DocumentClass.commandValue(): String =
        if (options.isEmpty()) {
            "{$name}"
        } else {
            "[${options.joinToString(",")}]{$name}"
        }

    private fun org.islandoftex.cartouche.TeXDependency<*>.commandValue(target: TeXTarget): String =
        when (this) {
            is PackageDependency -> {
                check(target is TeXTarget.LaTeX)
                if (options.isEmpty()) {
                    "{$name}"
                } else {
                    "[${options.joinToString(",")}]{$name}"
                }
            }

            is InputDependency -> {
                check(target is TeXTarget.Plain)
                name
            }

            else -> {
                error("The texdef backend does not support ConTeXt dependencies.")
            }
        }

    private fun InspectionContext<*>.commandArguments(): List<String> =
        when (this) {
            is InspectionContext.Environment -> listOf("--environment=$name")

            is InspectionContext.Before -> listOf("--before=$code")

            is InspectionContext.After -> listOf("--after=$code")

            // texdef 1.10's help says `--othercode`, but its option parser
            // accepts the historical `--otherdefs` spelling. The executable's
            // grammar wins.
            is InspectionContext.OtherCode -> listOf("--otherdefs=$code")

            InspectionContext.Preamble -> listOf("--preamble")

            InspectionContext.BeforeClass -> listOf("--beforeclass")
        }

    private fun List<String>.commandArguments(): List<String> {
        if (isEmpty()) {
            return emptyList()
        }
        if (size != 1 || single().any { it.isWhitespace() }) {
            throw InvalidRequestException(
                "The transitional texdef backend cannot preserve multiple exact TeX " +
                    "arguments or whitespace inside one argument. Use the first-party " +
                    "engine backend for that capability.",
            )
        }
        return listOf("--texoptions=${single()}")
    }

    private fun Query<*>.commandArguments(session: InspectionSession): List<String> =
        when (this) {
            is Query.Meaning,
            is Query.Inspect,
            -> emptyList()

            is Query.Value -> listOf("--value")

            is Query.Origin -> listOf("--Find")

            is Query.Source -> listOf("--source")

            // texdef 1.10 defines --Environment as a boolean flag. The
            // environment name is its positional argument, not an inline
            // option value.
            is Query.EnvironmentEndpoints -> listOf("--Environment")

            is Query.PGFKey -> listOf(mode.commandArgument())

            is Query.DefinitionCatalog -> definitionCatalogArguments()

            is Query.ComponentMetadata -> componentMetadataArguments(session)
        }

    private fun Query.DefinitionCatalog.definitionCatalogArguments(): List<String> =
        buildList {
            add(visibility.commandArgument(detail))
            if (ignoredCommands.isNotEmpty()) {
                add("--ignore-cmds=${ignoredCommands.joinToString(",") { it.name }}")
            }
            ignoredPatterns.forEach { pattern ->
                add("--ignore-regex=$pattern")
            }
        }

    private fun DefinitionVisibility.commandArgument(detail: DefinitionCatalogDetail): String =
        when (this) {
            DefinitionVisibility.USER_LEVEL -> {
                if (detail == DefinitionCatalogDetail.NAMES) {
                    "--list"
                } else {
                    "--list-def"
                }
            }

            DefinitionVisibility.COMPLETE -> {
                if (detail == DefinitionCatalogDetail.NAMES) {
                    "--list-all"
                } else {
                    "--list-def-all"
                }
            }
        }

    private fun Query.ComponentMetadata.componentMetadataArguments(session: InspectionSession): List<String> =
        buildList {
            add("--version")
            if (!selects(session)) {
                add(componentKind.selectionArgument(name))
            }
        }

    private fun Query.ComponentMetadata.selects(scope: InspectionSession): Boolean = scope.selects(componentKind, name)

    private fun ComponentKind.selectionArgument(name: String): String =
        when (this) {
            ComponentKind.PACKAGE -> "--package=$name"
            ComponentKind.CLASS -> "--class=$name"
            else -> error("The texdef backend does not support ConTeXt components.")
        }

    private fun PGFKeyMode.commandArgument(): String =
        when (this) {
            PGFKeyMode.COMMON -> "--pgf-keys"
            PGFKeyMode.EXACT -> "--pgf-Keys"
        }

    private fun Query<*>.positionalArguments(): List<String> =
        when (this) {
            is Query.Meaning -> listOf(controlSequence.name)
            is Query.Value -> listOf(controlSequence.name)
            is Query.Origin -> listOf(controlSequence.name)
            is Query.Source -> listOf(controlSequence.name)
            is Query.EnvironmentEndpoints -> listOf(environmentName)
            is Query.PGFKey -> listOf(path)
            is Query.DefinitionCatalog -> emptyList()
            is Query.ComponentMetadata -> emptyList()
            is Query.Inspect -> emptyList()
        }
}

/** The format name understood by `texdef --tex`. */
internal val TeXTarget.commandName: String
    get() {
        val base =
            when (this) {
                is TeXTarget.Plain -> {
                    when (engine) {
                        TeXEngine.PDF -> "pdftex"
                        TeXEngine.LUA -> "luatex"
                        TeXEngine.XE -> "xetex"
                        TeXEngine.LUAMETATEX -> "luametatex"
                    }
                }

                is TeXTarget.LaTeX -> {
                    when (engine) {
                        TeXEngine.PDF -> "pdflatex"
                        TeXEngine.LUA -> "lualatex"
                        TeXEngine.XE -> "xelatex"
                        TeXEngine.LUAMETATEX -> "lualatex"
                    }
                }

                is TeXTarget.Context -> {
                    "context"
                }
            }
        return if (this is TeXTarget.LaTeX && development) "$base-dev" else base
    }
