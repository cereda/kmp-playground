// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.texdef

import org.islandoftex.cartouche.ControlSequence
import org.islandoftex.cartouche.DefinitionCatalogScope
import org.islandoftex.cartouche.InspectionEvent
import org.islandoftex.cartouche.InspectionEventSink
import org.islandoftex.cartouche.InspectionSession
import org.islandoftex.cartouche.ProcessException
import org.islandoftex.cartouche.ProcessResult
import org.islandoftex.cartouche.ProcessRunner
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.QueryResult
import org.islandoftex.cartouche.TeXTarget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

class TexdefBackendEventTest {
    @Test
    fun `texdef events follow process and protocol order`() {
        val events = mutableListOf<InspectionEvent>()
        val backend =
            TexdefBackend(
                runner =
                    ProcessRunner {
                        ProcessResult(0, "\\section:\nmacro:->section", "")
                    },
                eventSink = InspectionEventSink { event -> events += event },
            )

        val result =
            backend.execute(
                InspectionSession(target = TeXTarget.LaTeX()),
                Query.Meaning(ControlSequence("section")),
            )

        assertIs<QueryResult.Meaning>(result)
        assertEquals(
            listOf(
                InspectionEvent.Process(InspectionEvent.Process.Phase.STARTED),
                InspectionEvent.Process(
                    phase = InspectionEvent.Process.Phase.COMPLETED,
                    exitCode = 0,
                ),
                InspectionEvent.Protocol(InspectionEvent.Protocol.Phase.PARSED),
            ),
            events,
        )
    }

    @Test
    fun `a malformed texdef answer has a protocol failure event`() {
        val events = mutableListOf<InspectionEvent>()
        val backend =
            TexdefBackend(
                runner =
                    ProcessRunner {
                        ProcessResult(0, "\\section:\n", "")
                    },
                eventSink = InspectionEventSink { event -> events += event },
            )

        val result =
            backend.execute(
                InspectionSession(target = TeXTarget.LaTeX()),
                Query.Meaning(ControlSequence("section")),
            )

        assertIs<QueryResult.Failure>(result)
        assertTrue(
            events.contains(
                InspectionEvent.Protocol(
                    phase = InspectionEvent.Protocol.Phase.FAILED,
                ),
            ),
        )
    }

    @Test
    fun `an unsupported query has no process or protocol event`() {
        val events = mutableListOf<InspectionEvent>()
        val backend =
            TexdefBackend(
                runner =
                    ProcessRunner {
                        ProcessResult(0, "\\section:\nmacro:->section", "")
                    },
                eventSink = InspectionEventSink { event -> events += event },
            )

        val result =
            backend.execute(
                InspectionSession(target = TeXTarget.Plain()),
                Query.DefinitionCatalog(scope = DefinitionCatalogScope.SESSION),
            )

        assertIs<QueryResult.Failure>(result)
        assertTrue(events.isEmpty())
    }

    @Test
    fun `a nonzero process exit is completed before a failed protocol event`() {
        val events = mutableListOf<InspectionEvent>()
        val backend =
            TexdefBackend(
                runner =
                    ProcessRunner {
                        ProcessResult(2, "", "Error: the tool failed")
                    },
                eventSink = InspectionEventSink { event -> events += event },
            )

        val result =
            backend.execute(
                InspectionSession(target = TeXTarget.LaTeX()),
                Query.Meaning(ControlSequence("section")),
            )

        assertIs<QueryResult.Failure>(result)
        assertEquals(
            listOf(
                InspectionEvent.Process(InspectionEvent.Process.Phase.STARTED),
                InspectionEvent.Process(
                    phase = InspectionEvent.Process.Phase.COMPLETED,
                    exitCode = 2,
                ),
                InspectionEvent.Protocol(InspectionEvent.Protocol.Phase.FAILED),
            ),
            events,
        )
    }

    @Test
    fun `an inspect query emits events for each supported facet`() {
        val events = mutableListOf<InspectionEvent>()
        val backend =
            TexdefBackend(
                runner =
                    ProcessRunner { command ->
                        if ("--value" in command.arguments) {
                            ProcessResult(0, "\\the\\section:\n1pt", "")
                        } else {
                            ProcessResult(0, "\\section:\nmacro:->section", "")
                        }
                    },
                eventSink = InspectionEventSink { event -> events += event },
            )

        val result =
            backend.execute(
                InspectionSession(target = TeXTarget.Plain()),
                Query.Inspect(ControlSequence("section")),
            )

        assertIs<QueryResult.Inspect>(result)
        assertEquals(
            listOf(
                "process:started",
                "process:completed",
                "protocol:parsed",
                "process:started",
                "process:completed",
                "protocol:parsed",
            ),
            events.map { event -> event.signature() },
        )
    }

    @Test
    fun `a process boundary failure has no protocol event`() {
        val events = mutableListOf<InspectionEvent>()
        val backend =
            TexdefBackend(
                runner =
                    ProcessRunner {
                        throw ProcessException("the boundary broke")
                    },
                eventSink = InspectionEventSink { event -> events += event },
            )

        assertFailsWith<ProcessException> {
            backend.execute(
                InspectionSession(target = TeXTarget.LaTeX()),
                Query.Meaning(ControlSequence("section")),
            )
        }

        assertEquals(
            listOf<InspectionEvent>(
                InspectionEvent.Process(InspectionEvent.Process.Phase.STARTED),
                InspectionEvent.Process(InspectionEvent.Process.Phase.FAILED),
            ),
            events,
        )
    }
}

private fun InspectionEvent.signature(): String =
    when (this) {
        is InspectionEvent.Process -> "process:${phase.name.lowercase()}"
        is InspectionEvent.Asset -> "asset:${kind.name.lowercase()}:${phase.name.lowercase()}"
        is InspectionEvent.Protocol -> "protocol:${phase.name.lowercase()}"
        is InspectionEvent.Cleanup -> "cleanup:${phase.name.lowercase()}"
    }
