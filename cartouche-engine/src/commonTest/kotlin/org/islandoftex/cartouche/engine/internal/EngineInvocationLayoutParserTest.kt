// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine.internal

import org.islandoftex.cartouche.engine.FakeEngineFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals

class EngineInvocationLayoutParserTest {
    @Test
    fun `the internal job name and working directory are the defaults`() {
        val layout = parse(listOf("-interaction=nonstopmode"))

        assertEquals("internal", layout.jobName)
        assertEquals("/work", layout.outputDirectory)
    }

    @Test
    fun `the last job name and output directory options are effective`() {
        val layout =
            parse(
                listOf(
                    "-jobname=first",
                    "-output-directory=first-output",
                    "-jobname=last",
                    "--output-directory=last-output",
                ),
            )

        assertEquals("last", layout.jobName)
        assertEquals("/work/last-output", layout.outputDirectory)
    }

    @Test
    fun `long and short job name options use the last effective value`() {
        val longLast = parse(listOf("-jobname=first", "--jobname=last"))
        val shortLast = parse(listOf("--jobname=first", "-jobname=last"))

        assertEquals("last", longLast.jobName)
        assertEquals("last", shortLast.jobName)
    }

    @Test
    fun `a relative output directory is resolved against the command directory`() {
        val layout = parse(listOf("-output-directory=../output"))

        assertEquals("/output", layout.outputDirectory)
    }

    @Test
    fun `an absolute output directory remains absolute`() {
        val layout = parse(listOf("-output-directory=/absolute/output"))

        assertEquals("/absolute/output", layout.outputDirectory)
    }

    @Test
    fun `a Windows absolute output directory remains absolute`() {
        val layout = parse(listOf("--output-directory=C:\\output"))

        assertEquals("C:\\output", layout.outputDirectory)
    }

    @Test
    fun `empty option values use the default layout`() {
        val layout = parse(listOf("-jobname=", "-output-directory="))

        assertEquals("internal", layout.jobName)
        assertEquals("/work", layout.outputDirectory)
    }

    private fun parse(arguments: List<String>): EngineInvocationLayout =
        EngineInvocationLayoutParser.parse(
            arguments = arguments,
            fallbackJobName = "internal",
            workingDirectory = "/work",
            fileSystem = FakeEngineFileSystem(),
        )
}
