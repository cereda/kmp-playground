// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine.internal

import org.islandoftex.cartouche.InspectionSession
import org.islandoftex.cartouche.ProcessCommand
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.QueryKind
import org.islandoftex.cartouche.TeXEngine
import org.islandoftex.cartouche.TeXTarget
import org.islandoftex.cartouche.engine.TeXEngineConfiguration

/** Builds the exact command line for one TeX-engine inspection. */
internal object EngineCommandBuilder {
    /** Builds one command from a session, query, and generated document file. */
    @Suppress("LongParameterList")
    fun build(
        session: InspectionSession,
        query: Query<*>,
        configuration: TeXEngineConfiguration,
        executable: String,
        documentPath: String,
        jobName: String,
        workingDirectory: String,
    ): ProcessCommand {
        val recorder =
            query.kind == QueryKind.ORIGIN ||
                query.kind == QueryKind.SOURCE ||
                query.kind == QueryKind.DEFINITION_CATALOG
        val arguments =
            if (session.target is TeXTarget.Context) {
                contextArguments(
                    jobName = jobName,
                    documentPath = documentPath,
                    texOptions = session.texOptions,
                    recorder = recorder,
                )
            } else {
                texArguments(
                    target = session.target,
                    jobName = jobName,
                    documentPath = documentPath,
                    texOptions = session.texOptions,
                    recorder = recorder,
                )
            }
        return ProcessCommand(
            arguments = arguments,
            executable = executable,
            workingDirectory = workingDirectory,
            timeout = configuration.timeout,
        )
    }

    private fun texArguments(
        target: TeXTarget,
        jobName: String,
        documentPath: String,
        texOptions: List<String>,
        recorder: Boolean,
    ): List<String> =
        buildList {
            add("-interaction=nonstopmode")
            add("-halt-on-error")
            add("-no-shell-escape")
            add("--draftmode")
            add("-file-line-error")
            add("-cnf-line=max_print_line=1000000")
            add("-jobname=$jobName")
            add(target.formatArgument)
            addAll(texOptions)
            if (recorder) {
                add("-recorder")
            }
            add(documentPath)
        }

    private fun contextArguments(
        jobName: String,
        documentPath: String,
        texOptions: List<String>,
        recorder: Boolean,
    ): List<String> =
        buildList {
            add("--batchmode")
            add("--once")
            add("--jobname=$jobName")
            addAll(texOptions)
            if (recorder) {
                add("--recorder")
            }
            add(documentPath)
        }
}

private val TeXTarget.formatArgument: String
    get() =
        when (engine) {
            TeXEngine.PDF -> "-fmt=$formatName"
            TeXEngine.LUA -> "--fmt=$formatName"
            TeXEngine.XE -> "-fmt=$formatName"
            TeXEngine.LUAMETATEX -> "--fmt=$formatName"
        }
