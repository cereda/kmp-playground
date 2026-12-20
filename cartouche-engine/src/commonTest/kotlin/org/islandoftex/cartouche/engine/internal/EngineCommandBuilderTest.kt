// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine.internal

import org.islandoftex.cartouche.ControlSequence
import org.islandoftex.cartouche.InspectionSession
import org.islandoftex.cartouche.ProcessCommand
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.QueryKind
import org.islandoftex.cartouche.TeXEngine
import org.islandoftex.cartouche.TeXTarget
import org.islandoftex.cartouche.engine.TeXEngineConfiguration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.time.Duration

class EngineCommandBuilderTest {
    @Test
    fun `a pdfTeX meaning command is exact`() {
        val command =
            build(
                target = TeXTarget.Plain(TeXEngine.PDF),
                kind = QueryKind.MEANING,
            )

        assertEquals("/bin/pdftex", command.executable)
        assertEquals(
            listOf(
                "-interaction=nonstopmode",
                "-halt-on-error",
                "-no-shell-escape",
                "--draftmode",
                "-file-line-error",
                "-cnf-line=max_print_line=1000000",
                "-jobname=cartouche-engine-test",
                "-fmt=pdftex",
                "/work/cartouche-engine-test.tex",
            ),
            command.arguments,
        )
        assertEquals("/work", command.workingDirectory)
        assertEquals(Duration.parse("30s"), command.timeout)
        assertNull(command.standardInput)
    }

    @Test
    fun `a LuaTeX command uses its long format option`() {
        val command =
            build(
                target = TeXTarget.LaTeX(TeXEngine.LUA),
                kind = QueryKind.MEANING,
            )

        assertEquals("/bin/luatex", command.executable)
        assertEquals("--fmt=dvilualatex", command.arguments[7])
        assertFalse(command.arguments.contains("-recorder"))
    }

    @Test
    fun `an XeTeX development command selects the development format`() {
        val command =
            build(
                target = TeXTarget.LaTeX(TeXEngine.XE, development = true),
                kind = QueryKind.MEANING,
            )

        assertEquals("/bin/xetex", command.executable)
        assertEquals("-fmt=xelatex-dev", command.arguments[7])
    }

    @Test
    fun `exact TeX options are appended as individual arguments`() {
        val options = listOf("-interaction=batchmode", "-D name=value with spaces")
        val command =
            build(
                target = TeXTarget.LaTeX(TeXEngine.PDF),
                kind = QueryKind.MEANING,
                texOptions = options,
            )

        assertEquals(options, command.arguments.subList(8, 10))
        assertEquals("/work/cartouche-engine-test.tex", command.arguments.last())
    }

    @Test
    fun `job name and output directory collisions remain exact caller arguments`() {
        val options = listOf("-jobname=custom", "-output-directory=out", "-recorder")
        val command =
            build(
                target = TeXTarget.LaTeX(TeXEngine.PDF),
                kind = QueryKind.MEANING,
                texOptions = options,
            )

        assertEquals("-jobname=cartouche-engine-test", command.arguments[6])
        assertEquals(options, command.arguments.subList(8, 11))
        assertEquals("/work/cartouche-engine-test.tex", command.arguments.last())
    }

    @Test
    fun `origin and source commands enable the recorder`() {
        listOf(QueryKind.ORIGIN, QueryKind.SOURCE).forEach { kind ->
            val command =
                build(
                    target = TeXTarget.LaTeX(TeXEngine.PDF),
                    kind = kind,
                )

            assertEquals("-recorder", command.arguments[8])
            assertEquals("/work/cartouche-engine-test.tex", command.arguments.last())
        }
    }

    @Test
    fun `a ConTeXt command uses batch mode and no format`() {
        val command =
            build(
                target = TeXTarget.Context(),
                kind = QueryKind.MEANING,
                texOptions = listOf("--compact", "key=value with spaces"),
            )

        assertEquals("/bin/context", command.executable)
        assertEquals(
            listOf(
                "--batchmode",
                "--once",
                "--jobname=cartouche-engine-test",
                "--compact",
                "key=value with spaces",
                "/work/cartouche-engine-test.tex",
            ),
            command.arguments,
        )
        assertEquals("/work", command.workingDirectory)
        assertEquals(Duration.parse("30s"), command.timeout)
    }

    @Test
    fun `a ConTeXt definition catalog enables the recorder`() {
        val command =
            EngineCommandBuilder.build(
                session = InspectionSession(target = TeXTarget.Context()),
                query = Query.DefinitionCatalog(),
                configuration = TeXEngineConfiguration(timeout = Duration.parse("30s")),
                executable = "/bin/context",
                documentPath = "/work/cartouche-engine-test.tex",
                jobName = "cartouche-engine-test",
                workingDirectory = "/work",
            )

        assertEquals(
            listOf(
                "--batchmode",
                "--once",
                "--jobname=cartouche-engine-test",
                "--recorder",
                "/work/cartouche-engine-test.tex",
            ),
            command.arguments,
        )
    }

    private fun build(
        target: TeXTarget,
        kind: QueryKind,
        texOptions: List<String> = emptyList(),
    ): ProcessCommand {
        val query = query(kind)
        return EngineCommandBuilder.build(
            session =
                InspectionSession(
                    target = target,
                    texOptions = texOptions,
                ),
            query = query,
            configuration =
                TeXEngineConfiguration(
                    timeout = Duration.parse("30s"),
                ),
            executable =
                when (target.engine) {
                    TeXEngine.PDF -> "/bin/pdftex"
                    TeXEngine.LUA -> "/bin/luatex"
                    TeXEngine.XE -> "/bin/xetex"
                    TeXEngine.LUAMETATEX -> "/bin/context"
                },
            documentPath = "/work/cartouche-engine-test.tex",
            jobName = "cartouche-engine-test",
            workingDirectory = "/work",
        )
    }

    private fun query(kind: QueryKind): Query<*> {
        val controlSequence = ControlSequence("section")
        return when (kind) {
            QueryKind.MEANING -> Query.Meaning(controlSequence)
            QueryKind.ORIGIN -> Query.Origin(controlSequence)
            QueryKind.SOURCE -> Query.Source(controlSequence)
            else -> error("The test query kind has no command-builder variant: $kind")
        }
    }
}
