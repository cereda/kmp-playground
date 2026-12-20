// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine.internal

import org.islandoftex.cartouche.ControlSequence
import org.islandoftex.cartouche.DocumentClass
import org.islandoftex.cartouche.InspectionSession
import org.islandoftex.cartouche.ProcessCommand
import org.islandoftex.cartouche.ProcessResult
import org.islandoftex.cartouche.ProcessRunner
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.TeXEngine
import org.islandoftex.cartouche.TeXTarget
import org.islandoftex.cartouche.engine.FakeEngineFileSystem
import org.islandoftex.cartouche.engine.FakeEngineRunner
import org.islandoftex.cartouche.engine.TeXEngineConfiguration
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class EngineInternalCoverageTest {
    @Test
    fun `partial protocol frames are malformed output`() {
        val protocol = EngineProtocolSession("partial")
        val partialFrames =
            listOf(
                listOf(protocol.meaningBegin),
                listOf(protocol.meaningPayload + "body"),
                listOf(protocol.meaningEnd),
            )

        partialFrames.forEach { frame ->
            val result =
                EngineOutputParser.parse(
                    query = Query.Meaning(ControlSequence("section")),
                    result = ProcessResult(0, (frame + protocol.done).joinToString("\n"), ""),
                    protocol = protocol,
                    expectedAssetMarkers = emptyList(),
                )

            assertNotNull(result.malformed)
        }
    }

    @Test
    fun `generated source names handle exact prefixes and suffixes`() {
        val names = listOf("if", "true", "false", "end", "the", "c@")

        names.forEach { name ->
            val fileSystem = FakeEngineFileSystem()
            fileSystem.files["/tex/package.sty"] = "ordinary source\n"
            fileSystem.files["/work/job.fls"] = "INPUT /tex/package.sty\n"

            assertNull(
                EngineSourceLocator(fileSystem, fileSystem.currentDirectory()).locate(
                    controlSequenceName = name,
                    originFile = null,
                    recorderPath = "/work/job.fls",
                    formatSourcePath = null,
                ),
            )
        }
    }

    @Test
    fun `a same-line verbatim environment does not hide following source`() {
        val fileSystem = FakeEngineFileSystem()
        fileSystem.files["/tex/package.sty"] =
            "\\begin{verbatim}\\end{verbatim}\n" +
            "\\newcommand\\answer{body}\n"
        fileSystem.files["/work/job.fls"] = "INPUT /tex/package.sty\n"

        val location =
            EngineSourceLocator(fileSystem, fileSystem.currentDirectory()).locate(
                controlSequenceName = "answer",
                originFile = null,
                recorderPath = "/work/job.fls",
                formatSourcePath = null,
            )

        assertEquals(2, location?.line)
        assertEquals("\\newcommand\\answer{body}", location?.excerpt)
    }

    @Test
    fun `a blank recorder working directory falls back to the configured directory`() {
        val fileSystem = FakeEngineFileSystem()
        fileSystem.files["/work/package.sty"] = "\\newcommand\\answer{body}\n"
        fileSystem.files["/work/job.fls"] = "PWD   \nINPUT package.sty\n"

        val location =
            EngineSourceLocator(fileSystem, fileSystem.currentDirectory()).locate(
                controlSequenceName = "answer",
                originFile = null,
                recorderPath = "/work/job.fls",
                formatSourcePath = null,
            )

        assertEquals("/work/package.sty", location?.path)
    }

    @Test
    fun `a rooted backslash path remains absolute during asset resolution`() {
        val fileSystem = FakeEngineFileSystem()
        val runner = FakeEngineRunner(fileSystem)
        runner.kpsePaths["article.cls"] = "\\tex\\article.cls"
        fileSystem.files["\\tex\\article.cls"] = "class"
        val resolver =
            EngineAssetResolver(
                runner,
                TeXEngineConfiguration(),
                fileSystem,
            )

        val resolution =
            resolver.resolve(
                session(TeXTarget.LaTeX(), DocumentClass("article")),
                Query.Meaning(ControlSequence("section")),
            )

        assertEquals(
            "\\tex\\article.cls",
            resolution.resolvedPaths[EngineAssetRequirement.DocumentClass("article")],
        )
    }

    @Test
    fun `a version probe can report its version on standard error`() {
        val fileSystem = FakeEngineFileSystem()
        val resolver =
            EngineAssetResolver(
                StandardErrorVersionRunner(),
                TeXEngineConfiguration(),
                fileSystem,
            )

        assertEquals("version /bin/pdftex", resolver.engineVersion(TeXEngine.PDF))
    }

    @Test
    fun `a plain meaning inventory has no format source file`() {
        val fileSystem = FakeEngineFileSystem()
        val runner = FakeEngineRunner(fileSystem)
        val resolver =
            EngineAssetResolver(
                runner,
                TeXEngineConfiguration(),
                fileSystem,
            )

        val resolution =
            resolver.resolve(
                session(TeXTarget.Plain()),
                Query.Meaning(ControlSequence("section")),
            )

        assertFalse(
            resolution.requirements.any { requirement ->
                requirement is EngineAssetRequirement.SourceFile
            },
        )
    }

    @Test
    fun `an inspection document uses the meaning probe`() {
        val protocol = EngineProtocolSession("inspect")

        val document =
            EngineDocumentBuilder.build(
                session = session(TeXTarget.Plain()),
                query = Query.Inspect(ControlSequence("section")),
                protocol = protocol,
            )

        assertContains(document.text, protocol.meaningBegin)
        assertFalse(document.text.contains(protocol.valueBegin))
    }

    @Test
    fun `duplicate adjustable characters are encoded once`() {
        val encoded = EngineControlSequenceEncoder.encode("aab", "id")

        assertEquals(1, encoded.source.split("\\catcode`a=11").size - 1)
    }

    private fun session(
        target: TeXTarget,
        documentClass: DocumentClass? = null,
    ): InspectionSession =
        InspectionSession(
            target = target,
            documentClass = documentClass,
            dependencies = emptyList(),
            contexts = emptyList(),
        )
}

private class StandardErrorVersionRunner : ProcessRunner {
    override fun run(command: ProcessCommand): ProcessResult =
        if (command.arguments == listOf("--version")) {
            ProcessResult(0, "", "version ${command.executable.orEmpty()}")
        } else {
            ProcessResult(1, "", "not found")
        }
}
