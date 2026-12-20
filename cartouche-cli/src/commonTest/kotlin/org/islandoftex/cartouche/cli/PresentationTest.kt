// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cli

import org.islandoftex.cartouche.ControlSequence
import org.islandoftex.cartouche.InspectionDiagnostic
import org.islandoftex.cartouche.InspectionFailureKind
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.QueryResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame

class PresentationTest {
    private val options =
        ResolvedGlobalOptions(
            backend = BackendChoice.TEXDEF,
            output = OutputFormat.TEXT,
            color = ColorPolicy.AUTO,
            progress = ProgressPolicy.AUTO,
            animation = AnimationPolicy.AUTO,
            jobs = 1,
        )

    @Test
    fun `plain presentation renders text unchanged`() {
        assertEquals("meaning: \\foo -> bar", PlainCliPresentation.renderText("meaning: \\foo -> bar", options))
    }

    @Test
    fun `plain presentation formats ordered key values`() {
        assertEquals(
            "backend: texdef\nversion: 1.10",
            PlainCliPresentation.renderPanel(
                "Capabilities",
                listOf("backend" to "texdef", "version" to "1.10"),
                options,
            ),
        )
    }

    @Test
    fun `plain presentation renders stable results and diagnostics`() {
        val result = QueryResult.Meaning(Query.Meaning(ControlSequence("foo")), "bar -> baz")
        val diagnostic = InspectionDiagnostic(InspectionFailureKind.NOT_FOUND, "absent", null)

        assertEquals(
            "meaning: \\foo -> bar -> baz",
            PlainCliPresentation.renderResults(listOf(result), options),
        )
        assertEquals(
            "failure (not-found): absent",
            PlainCliPresentation.renderDiagnostics(listOf(diagnostic), options),
        )
    }

    @Test
    fun `plain presentation runs progress blocks and returns their value`() {
        val expected = Any()

        val actual =
            PlainCliPresentation.withProgress("Inspecting 1 query...", options) {
                expected
            }

        assertSame(expected, actual)
    }

    @Test
    fun `plain presentation propagates progress failures`() {
        val failure = IllegalStateException("broken")

        val actual =
            assertFailsWith<IllegalStateException> {
                PlainCliPresentation.withProgress("Inspecting 1 query...", options) {
                    throw failure
                }
            }

        assertSame(failure, actual)
    }

    @Test
    fun `format key values handles empty rows`() {
        assertEquals("", formatKeyValues(emptyList()))
        assertEquals("available: true", formatKeyValues(listOf("available" to "true")))
    }
}
