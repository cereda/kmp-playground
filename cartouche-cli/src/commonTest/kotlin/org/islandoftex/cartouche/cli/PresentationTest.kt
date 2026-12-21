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
import kotlin.test.assertTrue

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
    fun `plain presentation wraps simple results only when always is selected`() {
        val payload = (1..12).joinToString(" ") { index -> "token$index" }
        val result = QueryResult.Meaning(Query.Meaning(ControlSequence("foo")), payload)
        val wrapped =
            PlainCliPresentation.renderResults(
                listOf(result),
                options.copy(wrap = WrapPolicy.ALWAYS),
            )
        val lines = wrapped.lines()
        assertTrue(lines.size > 1)
        assertTrue(lines.first().startsWith("meaning: \\foo -> "))
        assertTrue(lines.all { line -> line.length <= MordantTheme.MAX_CONTENT_WIDTH }, "lines=$lines")
        assertTrue(lines.drop(1).all { line -> line.startsWith(" ".repeat(17)) }, "lines=$lines")
        assertTrue(lines.dropLast(1).all { line -> line.endsWith("...") }, "lines=$lines")
        assertTrue(!lines.last().endsWith("..."), "lines=$lines")

        val unicode =
            PlainCliPresentation.renderResults(
                listOf(result),
                options.copy(wrap = WrapPolicy.ALWAYS, unicode = UnicodePolicy.ALWAYS),
            )
        assertTrue(unicode.lines().dropLast(1).all { line -> line.endsWith("↵") }, "lines=${unicode.lines()}")

        val noMarker =
            PlainCliPresentation.renderResults(
                listOf(result),
                options.copy(wrap = WrapPolicy.ALWAYS, wrapMarker = false),
            )
        assertTrue(noMarker.lines().dropLast(1).all { line -> !line.endsWith("...") }, "lines=${noMarker.lines()}")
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
