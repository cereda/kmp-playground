// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine.internal

import org.islandoftex.cartouche.engine.FakeEngineFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals

class EngineSourceLocatorContextTest {
    @Test
    fun `explicit additional sources are scanned before the recorder`() {
        val fileSystem = FakeEngineFileSystem()
        fileSystem.files["/tex/module.mkxl"] = "\\def\\answer{module}\n"
        fileSystem.files["/tex/recorder.sty"] = "\\def\\answer{recorder}\n"
        fileSystem.files["/work/job.fls"] = "INPUT /tex/recorder.sty\n"

        val location =
            EngineSourceLocator(fileSystem, fileSystem.currentDirectory()).locate(
                controlSequenceName = "answer",
                originFile = null,
                recorderPath = "/work/job.fls",
                additionalSourcePaths = listOf("/tex/module.mkxl"),
            )

        assertEquals("/tex/module.mkxl", location?.path)
        assertEquals("\\def\\answer{module}", location?.excerpt)
    }

    @Test
    fun `a generated document is scanned only inside caller context ranges`() {
        val fileSystem = FakeEngineFileSystem()
        val documentPath = "/work/cartouche-engine-test.tex"
        val text =
            "\\def\\answer{outside}\n" +
                "\\def\\answer{inside}\n"
        val starts = text.indexOf("\\def\\answer{inside}")
        val ranges = listOf(EngineSourceRange(starts, text.length))

        val location =
            EngineSourceLocator(fileSystem, fileSystem.currentDirectory()).locate(
                controlSequenceName = "answer",
                originFile = null,
                recorderPath = "/work/missing.fls",
                documentText = text,
                documentPath = documentPath,
                documentSourceRanges = ranges,
            )

        assertEquals(documentPath, location?.path)
        assertEquals(2, location?.line)
        assertEquals("\\def\\answer{inside}", location?.excerpt)
    }

    @Test
    fun `fallback format sources are scanned after dynamic and document sources`() {
        val fileSystem = FakeEngineFileSystem()
        fileSystem.files["/tex/preloaded.mkxl"] = "\\definehead[\\v!answer]\n"
        fileSystem.files["/tex/empty.mkxl"] = "\\def\\other{}\n"
        fileSystem.files["/tex/module.mkxl"] = "\\definehead[\\v!answer]\n"
        val documentPath = "/work/cartouche-engine-test.tex"
        val text = "\\definehead[\\v!answer]\n"
        val locator = EngineSourceLocator(fileSystem, fileSystem.currentDirectory())

        val fromModule =
            locator.locate(
                controlSequenceName = "answer",
                originFile = null,
                recorderPath = "/work/missing.fls",
                additionalSourcePaths = listOf("/tex/module.mkxl"),
                fallbackSourcePaths = listOf("/tex/preloaded.mkxl"),
                documentText = text,
                documentPath = documentPath,
                documentSourceRanges = listOf(EngineSourceRange(0, text.length)),
            )
        val fromDocument =
            locator.locate(
                controlSequenceName = "answer",
                originFile = null,
                recorderPath = "/work/missing.fls",
                fallbackSourcePaths = listOf("/tex/preloaded.mkxl"),
                documentText = text,
                documentPath = documentPath,
                documentSourceRanges = listOf(EngineSourceRange(0, text.length)),
            )
        val fromPreloaded =
            locator.locate(
                controlSequenceName = "answer",
                originFile = null,
                recorderPath = "/work/missing.fls",
                fallbackSourcePaths = listOf("/tex/preloaded.mkxl"),
            )

        assertEquals("/tex/module.mkxl", fromModule?.path)
        assertEquals(documentPath, fromDocument?.path)
        assertEquals("/tex/preloaded.mkxl", fromPreloaded?.path)
    }

    @Test
    fun `fallback format sources skip duplicates and report missing definitions`() {
        val fileSystem = FakeEngineFileSystem()
        fileSystem.files["/tex/preloaded.mkxl"] = "\\definehead[\\v!answer]\n"
        fileSystem.files["/tex/empty.mkxl"] = "\\def\\other{}\n"
        val locator = EngineSourceLocator(fileSystem, fileSystem.currentDirectory())
        val fallbackPaths = listOf("/tex/empty.mkxl", "/tex/preloaded.mkxl")

        val fromPreloaded =
            locator.locate(
                controlSequenceName = "answer",
                originFile = null,
                recorderPath = "/work/missing.fls",
                additionalSourcePaths = listOf("/tex/empty.mkxl"),
                fallbackSourcePaths = fallbackPaths,
            )
        val missing =
            locator.locate(
                controlSequenceName = "missing",
                originFile = null,
                recorderPath = "/work/missing.fls",
                additionalSourcePaths = listOf("/tex/empty.mkxl"),
                fallbackSourcePaths = fallbackPaths,
            )
        val noDocumentPath =
            locator.locate(
                controlSequenceName = "answer",
                originFile = null,
                recorderPath = "/work/missing.fls",
                documentText = "\\definehead[\\v!answer]\n",
                documentPath = null,
            )

        assertEquals("/tex/preloaded.mkxl", fromPreloaded?.path)
        assertEquals(null, missing)
        assertEquals(null, noDocumentPath)
    }

    @Test
    fun `generated document scanning follows source files`() {
        val fileSystem = FakeEngineFileSystem()
        fileSystem.files["/tex/module.mkxl"] = "\\def\\answer{module}\n"
        val documentPath = "/work/cartouche-engine-test.tex"
        val text = "\\def\\answer{document}\n"

        val location =
            EngineSourceLocator(fileSystem, fileSystem.currentDirectory()).locate(
                controlSequenceName = "answer",
                originFile = null,
                recorderPath = "/work/missing.fls",
                additionalSourcePaths = listOf("/tex/module.mkxl"),
                documentText = text,
                documentPath = documentPath,
                documentSourceRanges = listOf(EngineSourceRange(0, text.length)),
            )

        assertEquals("/tex/module.mkxl", location?.path)
    }
}
