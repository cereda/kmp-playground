// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine

import org.islandoftex.cartouche.ControlSequence
import org.islandoftex.cartouche.InspectionSession
import org.islandoftex.cartouche.ProcessCommand
import org.islandoftex.cartouche.ProcessException
import org.islandoftex.cartouche.ProcessResult
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.QueryKind
import org.islandoftex.cartouche.QueryResult
import org.islandoftex.cartouche.TeXEngine
import org.islandoftex.cartouche.TeXTarget
import org.islandoftex.cartouche.engine.jvm.JvmProcessRunner
import org.junit.jupiter.api.Assumptions.assumeTrue
import kotlin.test.fail
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** One source excerpt reported by texdef. */
internal data class TexdefSource(
    val file: String,
    val line: Int,
    val text: String,
)

/** Shared black-box operations for the installed-TeX comparison suites. */
internal object TeXEngineParitySupport {
    /** Requires the public comparison tools. */
    fun assumeLiveTools() {
        assumeTrue(
            System.getenv("CARTOUCHE_LIVE_TEX") == "true",
            "Set CARTOUCHE_LIVE_TEX=true to run the installed TeX engines.",
        )
        check(commandIsAvailable("kpsewhich")) { "The parity contract requires kpsewhich." }
        check(commandIsAvailable("texdef")) { "The parity contract requires texdef." }
        val version = commandVersion("texdef")
        check(version?.let { TEXDEF_VERSION.containsMatchIn(it) } == true) {
            "The parity contract requires texdef 1.10; found ${version ?: "no version"}."
        }
        check(availableEngines().isNotEmpty()) {
            "The parity contract requires at least one supported TeX engine."
        }
    }

    /** Returns every installed engine that can be reached for Plain/LaTeX parity. */
    fun availableEngines(): List<TeXEngine> =
        TeXEngine.entries.filter { engine ->
            if (engine == TeXEngine.LUAMETATEX) {
                false
            } else {
                commandIsAvailable(
                    when (engine) {
                        TeXEngine.PDF -> "pdftex"
                        TeXEngine.LUA -> "luatex"
                        TeXEngine.XE -> "xetex"
                        TeXEngine.LUAMETATEX -> "context"
                    },
                )
            }
        }

    /** Inspects one case through the first-party backend. */
    fun inspect(
        case: LookupCase,
        engine: TeXEngine,
    ): QueryResult {
        val query = query(case.name, case.kind)
        val target =
            if (case.plain) {
                TeXTarget.Plain(engine)
            } else {
                TeXTarget.LaTeX(engine, case.development)
            }
        val session =
            InspectionSession(
                target = target,
                documentClass = case.documentClass,
                dependencies = case.dependencies,
                contexts = case.contexts,
            )
        val backend =
            TeXEngineBackend(
                runner = JvmProcessRunner,
                executables =
                    TeXEngineExecutables(
                        pdfTeX = "pdftex",
                        luaTeX = "luatex",
                        xeTeX = "xetex",
                    ),
                workingDirectory = case.workingDirectory,
                timeout = PROCESS_TIMEOUT,
            )
        return JvmProcessRunner.withinInspection(INSPECTION_TIMEOUT) {
            backend.execute(session, query)
        }
    }

    /** Returns the first-party engine's textual answer. */
    fun engineAnswer(
        case: LookupCase,
        engine: TeXEngine,
    ): String =
        when (val result = inspect(case, engine)) {
            is QueryResult.Meaning -> {
                result.text
            }

            is QueryResult.Value -> {
                result.text
            }

            is QueryResult.Failure -> {
                fail(
                    "${engine.name}: ${case.description} failed with " +
                        "${result.diagnostic.kind}: ${result.diagnostic.message}",
                )
            }

            else -> {
                fail("${engine.name}: unexpected result: $result")
            }
        }

    /** Returns texdef's textual answer for one case. */
    fun texdefAnswer(
        case: LookupCase,
        engine: TeXEngine,
    ): String {
        val result = texdefProcess(case, engine)
        requireTexdefSuccess(result, case, engine)
        val header =
            if (case.kind == QueryKind.VALUE) {
                "\\the\\${case.texdefAnswerName}:"
            } else {
                "\\${case.texdefAnswerName}:"
            }
        val lines = result.standardOutput.lines()
        val headerIndex = lines.indexOfFirst { line -> line.trim() == header }
        if (headerIndex < 0) {
            fail("texdef did not report '$header':\n${result.standardOutput}")
        }
        return lines
            .drop(headerIndex + 1)
            .firstOrNull { line -> line.isNotBlank() }
            ?.trim()
            ?: fail("texdef reported an empty answer for '${case.texdefArgument}'.")
    }

    /** Runs texdef for one public case. */
    fun texdefProcess(
        case: LookupCase,
        engine: TeXEngine,
    ): ProcessResult {
        val arguments =
            mutableListOf("--tex=${texdefFormat(case, engine)}").apply {
                addAll(case.texdefOptions)
                if (case.texdefEnvironment) {
                    add("--Environment")
                }
                if (case.kind == QueryKind.VALUE) {
                    add("--value")
                }
                if (case.kind == QueryKind.SOURCE) {
                    add("--source")
                }
                if (case.kind == QueryKind.ORIGIN) {
                    add("--Find")
                }
                add("--")
                add(case.texdefArgument)
            }
        return JvmProcessRunner.run(
            ProcessCommand(
                arguments = arguments,
                executable = "texdef",
                workingDirectory = case.workingDirectory,
                timeout = PROCESS_TIMEOUT,
            ),
        )
    }

    /** Returns one exact source excerpt reported by texdef. */
    fun texdefSource(
        case: LookupCase,
        engine: TeXEngine,
    ): TexdefSource {
        val result = texdefProcess(case, engine)
        requireTexdefSuccess(result, case, engine)
        val lines = result.standardOutput.lines()
        val headerIndex = lines.indexOfFirst { line -> SOURCE_HEADER.matches(line) }
        if (headerIndex < 0) {
            fail("texdef did not report a source excerpt:\n${result.standardOutput}")
        }
        val match = SOURCE_HEADER.matchEntire(lines[headerIndex]) ?: fail("Malformed texdef source header.")
        val line = match.groupValues[2].toIntOrNull()
        if (line == null || line < 1) {
            fail("texdef reported an invalid source line: ${match.groupValues[2]}")
        }
        val text = lines.drop(headerIndex + 1).joinToString("\n").trimEnd()
        if (text.isBlank()) {
            fail("texdef reported an empty source excerpt.")
        }
        return TexdefSource(
            file = match.groupValues[1],
            line = line,
            text = text,
        )
    }

    /** Returns the full origin path reported by texdef. */
    fun texdefOrigin(
        case: LookupCase,
        engine: TeXEngine,
    ): String {
        val result = texdefProcess(case, engine)
        requireTexdefSuccess(result, case, engine)
        val prefix = "\\${case.texdefAnswerName} first defined in \""
        val marker =
            result.standardOutput
                .lines()
                .firstOrNull { line -> line.trimStart().startsWith(prefix) }
                ?: fail("texdef did not report a file origin:\n${result.standardOutput}")
        return marker
            .trimStart()
            .substringAfter(prefix)
            .removeSuffix(".")
            .removeSuffix("\"")
            .trim()
    }

    private fun query(
        name: String,
        kind: QueryKind,
    ): Query<*> =
        when (kind) {
            QueryKind.MEANING -> Query.Meaning(ControlSequence(name))
            QueryKind.VALUE -> Query.Value(ControlSequence(name))
            QueryKind.ORIGIN -> Query.Origin(ControlSequence(name))
            QueryKind.SOURCE -> Query.Source(ControlSequence(name))
            else -> error("The parity contract does not support query kind $kind.")
        }

    private fun requireTexdefSuccess(
        result: ProcessResult,
        case: LookupCase,
        engine: TeXEngine,
    ) {
        if (result.exitCode != 0) {
            fail(
                "${engine.name}: ${case.description} exited with ${result.exitCode}:\n" +
                    result.standardError,
            )
        }
        if (result.standardError.contains("Compile error:")) {
            fail(
                "${engine.name}: ${case.description} reported a compile error:\n" +
                    result.standardError,
            )
        }
    }

    private fun texdefFormat(
        case: LookupCase,
        engine: TeXEngine,
    ): String {
        val base =
            if (case.plain) {
                when (engine) {
                    TeXEngine.PDF -> "pdftex"
                    TeXEngine.LUA -> "luatex"
                    TeXEngine.XE -> "xetex"
                    TeXEngine.LUAMETATEX -> "context"
                }
            } else {
                when (engine) {
                    TeXEngine.PDF -> "pdflatex"
                    TeXEngine.LUA -> "dvilualatex"
                    TeXEngine.XE -> "xelatex"
                    TeXEngine.LUAMETATEX -> "context"
                }
            }
        return if (!case.plain && case.development) "$base-dev" else base
    }

    private fun commandIsAvailable(command: String): Boolean = commandVersion(command) != null

    private fun commandVersion(command: String): String? =
        try {
            val result =
                JvmProcessRunner.run(
                    ProcessCommand(
                        arguments = listOf("--version"),
                        executable = command,
                        timeout = AVAILABILITY_TIMEOUT,
                    ),
                )
            if (result.exitCode != 0) {
                null
            } else {
                sequenceOf(result.standardOutput, result.standardError)
                    .flatMap { it.lines().asSequence() }
                    .firstOrNull { it.isNotBlank() }
                    ?.trim()
            }
        } catch (_: ProcessException) {
            null
        }
}

private val AVAILABILITY_TIMEOUT = 10.seconds
private val INSPECTION_TIMEOUT = 1.minutes
private val PROCESS_TIMEOUT = 1.minutes
private val SOURCE_HEADER = Regex("^% (.+), line ([0-9]+):$")
private val TEXDEF_VERSION = Regex("""\bVersion 1\.10(?:\s|$)""")
