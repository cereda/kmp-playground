// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cli

import org.islandoftex.cartouche.ControlSequence
import org.islandoftex.cartouche.InspectionSession
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.TeXEngine
import org.islandoftex.cartouche.TeXTarget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LazyServicesTest {
    @Test
    fun `lazy inspection executor is created on first backend operation`() {
        val recording = RecordingExecutor()
        var creations = 0
        val lazy =
            LazyInspectionExecutor {
                creations += 1
                recording
            }
        assertEquals(0, creations)

        lazy.ensureAvailable(BackendChoice.TEXDEF)
        assertEquals(1, creations)
        assertEquals(listOf(BackendChoice.TEXDEF), recording.ensuredBackends)

        val request =
            InspectionRequest(
                backend = BackendChoice.TEXDEF,
                session = InspectionSession(TeXTarget.Plain(TeXEngine.PDF)),
                queries = listOf(Query.Meaning(ControlSequence("foo"))),
            )
        lazy.execute(request)
        lazy.executeAll(listOf(request), jobs = 2)
        assertEquals(2, recording.lastJobs)
        assertEquals(defaultCapabilities(), lazy.capabilities(BackendChoice.TEXDEF))
        assertEquals(listOf(BackendChoice.TEXDEF), recording.capabilityRequests)
        assertEquals(1, creations)
    }

    @Test
    fun `lazy executor shutdown reaches only a created delegate`() {
        val recording = RecordingExecutor()
        var creations = 0
        val lazy =
            LazyInspectionExecutor {
                creations += 1
                recording
            }
        lazy.shutdown()
        assertEquals(0, creations)
        assertEquals(0, recording.shutdowns)

        lazy.ensureAvailable(BackendChoice.TEXDEF)
        lazy.shutdown()
        lazy.shutdown()
        assertEquals(1, creations)
        assertEquals(2, recording.shutdowns)
    }

    @Test
    fun `lazy presentation is created on first render or progress call`() {
        val recording = RecordingPresentation()
        var creations = 0
        val lazy =
            LazyCliPresentation {
                creations += 1
                recording
            }
        assertEquals(0, creations)

        val options =
            ResolvedGlobalOptions(
                backend = BackendChoice.TEXDEF,
                output = OutputFormat.TEXT,
                color = ColorPolicy.AUTO,
                jobs = 1,
            )
        assertEquals("text", lazy.renderText("text", options))
        assertEquals("key: value", lazy.renderPanel("Title", listOf("key" to "value"), options))
        lazy.renderResults(emptyList(), options)
        lazy.renderDiagnostics(emptyList(), options)
        assertTrue(lazy.separatesDiagnostics(options))
        assertEquals("value", lazy.withProgress("Working...", options) { "value" })
        assertEquals(1, creations)
        assertEquals(listOf("text"), recording.renderedTexts)
        assertTrue(recording.panelTitles.contains("Title"))
        assertEquals(listOf(listOf("key" to "value")), recording.keyValueRows)
        assertEquals(1, recording.renderedResults.size)
        assertEquals(listOf(emptyList()), recording.renderedDiagnostics)
        assertEquals(1, recording.progressRuns)
    }

    @Test
    fun `lazy request and editor ports delegate only when used`() {
        val requestLoader = RequestLoader { path -> "document:$path" }
        val editor = RecordingEditorLauncher(exitCode = 3)
        var requestCreations = 0
        var editorCreations = 0
        val lazyLoader =
            LazyRequestLoader {
                requestCreations += 1
                requestLoader
            }
        val lazyEditor =
            LazyEditorLauncher {
                editorCreations += 1
                editor
            }
        assertEquals(0, requestCreations)
        assertEquals(0, editorCreations)

        assertEquals("document:file.json", lazyLoader.load("file.json"))
        assertEquals(3, lazyEditor.launch("editor", listOf("file.tex")))
        assertEquals(1, requestCreations)
        assertEquals(1, editorCreations)
        assertEquals(listOf("editor" to listOf("file.tex")), editor.invocations)
    }
}
