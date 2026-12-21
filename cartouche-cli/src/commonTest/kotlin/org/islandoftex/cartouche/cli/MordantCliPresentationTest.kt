// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cli

import com.github.ajalt.mordant.rendering.AnsiLevel
import com.github.ajalt.mordant.terminal.TerminalRecorder
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.islandoftex.cartouche.ControlSequence
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.QueryResult
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MordantCliPresentationTest {
    @Test
    fun `color never leaves report text untouched`() {
        val recorder = interactiveRecorder()
        val presentation = presentation(recorder)
        val text = "meaning: \\section -> macro\nfailure (not-found): absent"

        val rendered = presentation.renderText(text, options(color = ColorPolicy.NEVER))

        assertEquals(text, rendered)
        assertFalse(rendered.contains(ESCAPE))
    }

    @Test
    fun `color always styles human text even in a pipe and preserves the plain payload`() {
        val recorder = pipeRecorder()
        val presentation = presentation(recorder)
        val text =
            "meaning: \\section -> macro\n" +
                "source (/tmp/defs.tex:7):\n" +
                "\\def\\section{}\n" +
                "  failure (not-found): absent"

        val rendered = presentation.renderText(text, options(color = ColorPolicy.ALWAYS))

        assertContains(rendered, ESCAPE)
        assertEquals(text, stripAnsi(rendered))
    }

    @Test
    fun `color auto respects NO_COLOR and CLICOLOR_FORCE`() {
        val text = "meaning: \\section -> macro"
        val interactive = presentation(interactiveRecorder())

        val plain =
            presentation(interactiveRecorder(), mapOf("NO_COLOR" to "1"))
                .renderText(text, options(color = ColorPolicy.AUTO))
        assertEquals(text, plain)

        val forced =
            presentation(pipeRecorder(), mapOf("CLICOLOR_FORCE" to "1"))
                .renderText(text, options(color = ColorPolicy.AUTO))
        assertContains(forced, ESCAPE)
        assertEquals(text, stripAnsi(forced))

        val forcedZero =
            presentation(pipeRecorder(), mapOf("CLICOLOR_FORCE" to "0"))
                .renderText(text, options(color = ColorPolicy.AUTO))
        assertEquals(text, forcedZero)

        val forcedInvalid =
            presentation(pipeRecorder(), mapOf("CLICOLOR_FORCE" to "invalid"))
                .renderText(text, options(color = ColorPolicy.AUTO))
        assertContains(forcedInvalid, ESCAPE)

        val noColorWins =
            presentation(
                pipeRecorder(),
                mapOf("NO_COLOR" to "1", "CLICOLOR_FORCE" to "1"),
            ).renderText(text, options(color = ColorPolicy.AUTO))
        assertEquals(text, noColorWins)

        assertContains(interactive.renderText(text, options(color = ColorPolicy.AUTO)), ESCAPE)
        assertEquals(
            text,
            presentation(pipeRecorder()).renderText(text, options(color = ColorPolicy.AUTO)),
        )
    }

    @Test
    @Suppress("LongMethod")
    fun `wrap policy controls simple-result wrapping in piped text`() {
        val payload = (1..12).joinToString(" ") { index -> "token$index" }
        val result = QueryResult.Meaning(Query.Meaning(ControlSequence("foo")), payload)
        val presentation = presentation(pipeRecorder())

        val auto =
            presentation.renderResults(
                listOf(result),
                options(color = ColorPolicy.NEVER, unicode = UnicodePolicy.NEVER, wrap = WrapPolicy.AUTO),
            )
        assertEquals("meaning: \\foo -> $payload", auto)

        val always =
            presentation.renderResults(
                listOf(result),
                options(color = ColorPolicy.NEVER, unicode = UnicodePolicy.NEVER, wrap = WrapPolicy.ALWAYS),
            )
        val lines = always.lines()
        assertTrue(lines.size > 1)
        assertTrue(lines.all { line -> line.length <= 80 }, "lines=$lines")
        assertTrue(lines.drop(1).all { line -> line.startsWith(" ".repeat(17)) }, "lines=$lines")
        assertTrue(lines.dropLast(1).all { line -> line.endsWith("...") }, "lines=$lines")
        assertTrue(!lines.last().endsWith("..."), "lines=$lines")
        assertContains(always, "token12")

        val unicodeAlways =
            presentation.renderResults(
                listOf(result),
                options(color = ColorPolicy.NEVER, unicode = UnicodePolicy.ALWAYS, wrap = WrapPolicy.ALWAYS),
            )
        assertTrue(unicodeAlways.lines().dropLast(1).all { line -> line.endsWith("↵") })

        val hidden =
            presentation.renderResults(
                listOf(result),
                options(
                    color = ColorPolicy.NEVER,
                    unicode = UnicodePolicy.ALWAYS,
                    wrap = WrapPolicy.ALWAYS,
                    wrapMarker = false,
                ),
            )
        assertTrue(hidden.lines().dropLast(1).none { line -> line.endsWith("↵") }, "lines=${hidden.lines()}")

        val colored =
            presentation.renderResults(
                listOf(result),
                options(
                    color = ColorPolicy.ALWAYS,
                    unicode = UnicodePolicy.ALWAYS,
                    wrap = WrapPolicy.ALWAYS,
                ),
            )
        assertContains(colored, ESCAPE)
        assertTrue(
            stripAnsi(colored).lines().dropLast(1).all { line -> line.endsWith("↵") },
            "rendered=$colored",
        )

        val never =
            presentation.renderResults(
                listOf(result),
                options(color = ColorPolicy.NEVER, unicode = UnicodePolicy.NEVER, wrap = WrapPolicy.NEVER),
            )
        assertEquals("meaning: \\foo -> $payload", never)

        val json =
            presentation.renderResults(
                listOf(result),
                options(output = OutputFormat.JSON, color = ColorPolicy.ALWAYS, wrap = WrapPolicy.ALWAYS),
            )
        assertEquals("meaning: \\foo -> $payload", stripAnsi(json))
    }

    @Test
    fun `empty results render as an empty string`() {
        assertEquals("", presentation(pipeRecorder()).renderResults(emptyList(), options()))
        assertEquals("", presentation(interactiveRecorder()).renderResults(emptyList(), options()))
    }

    @Test
    fun `JSON output is never styled`() {
        val presentation = presentation(interactiveRecorder())
        val json = """{"schemaVersion":1,"status":"success"}"""

        val rendered =
            presentation.renderText(
                json,
                options(output = OutputFormat.JSON, color = ColorPolicy.ALWAYS),
            )

        assertEquals(json, rendered)
        assertFalse(rendered.contains(ESCAPE))
    }

    @Test
    fun `key-value panels render only on interactive text terminals`() {
        val rows = listOf("backend" to "texdef", "version" to "1.10")
        val plain = formatKeyValues(rows)

        val fromPipe =
            presentation(pipeRecorder())
                .renderPanel("Capabilities", rows, options(color = ColorPolicy.NEVER))
        assertEquals(plain, fromPipe)
        assertFalse(fromPipe.contains("╭"))

        val forcedPipe =
            presentation(pipeRecorder())
                .renderPanel("Capabilities", rows, options(color = ColorPolicy.ALWAYS))
        assertContains(forcedPipe, ESCAPE)
        assertEquals(plain, stripAnsi(forcedPipe))

        val fromJson =
            presentation(interactiveRecorder())
                .renderPanel("Capabilities", rows, options(output = OutputFormat.JSON))
        assertEquals(plain, fromJson)

        val interactive =
            presentation(interactiveRecorder())
                .renderPanel("Capabilities", rows, options(color = ColorPolicy.NEVER))
        assertContains(interactive, "╭")
        assertContains(interactive, "Capabilities")
        assertContains(interactive, "backend")
        assertContains(interactive, "texdef")
        assertFalse(interactive.contains(ESCAPE))

        val colored =
            presentation(interactiveRecorder())
                .renderPanel("Version", rows, options(color = ColorPolicy.ALWAYS))
        assertContains(colored, ESCAPE)
        assertContains(stripAnsi(colored), "Version")
        assertContains(stripAnsi(colored), "backend")
    }

    @Test
    fun `empty key-value panels stay empty in every mode`() {
        val presentation = presentation(interactiveRecorder())

        assertEquals("", presentation.renderPanel("Capabilities", emptyList(), options()))
        assertEquals(
            "",
            presentation.renderPanel("Capabilities", emptyList(), options(color = ColorPolicy.ALWAYS)),
        )
    }

    @Test
    fun `progress auto is silent for a pipe and preserves the result`() {
        val recorder = pipeRecorder()
        val presentation = presentation(recorder)
        var ran = false

        val result =
            presentation.withProgress("Inspecting 1 query...", options()) {
                ran = true
                42
            }

        assertEquals(42, result)
        assertTrue(ran)
        assertEquals("", recorder.stdout())
        assertEquals("", recorder.stderr())
    }

    @Test
    fun `progress never is silent even on an interactive animated terminal`() {
        val recorder = interactiveRecorder()
        val presentation = presentation(recorder)

        val result =
            presentation.withProgress(
                "Inspecting 1 query...",
                options(progress = ProgressPolicy.NEVER, animation = AnimationPolicy.ALWAYS),
            ) {
                "value"
            }

        assertEquals("value", result)
        assertEquals("", recorder.stdout())
        assertEquals("", recorder.stderr())
    }

    @Test
    fun `progress always emits a static stderr line when not animated`() {
        val recorder = pipeRecorder()
        val presentation = presentation(recorder)

        val result =
            presentation.withProgress(
                "Inspecting 2 queries...",
                options(progress = ProgressPolicy.ALWAYS, animation = AnimationPolicy.NEVER),
            ) {
                "value"
            }

        assertEquals("value", result)
        assertEquals("", recorder.stdout())
        assertEquals("Inspecting 2 queries...\n", recorder.stderr())
    }

    @Test
    fun `progress always on a pipe degrades animation auto to a static line`() {
        val recorder = pipeRecorder()
        val presentation = presentation(recorder)

        presentation.withProgress(
            "Inspecting 2 queries...",
            options(progress = ProgressPolicy.ALWAYS, animation = AnimationPolicy.AUTO),
        ) {
            "value"
        }

        assertEquals("", recorder.stdout())
        assertEquals("Inspecting 2 queries...\n", recorder.stderr())
    }

    @Test
    fun `color always does not force progress interactivity in a pipe`() {
        val recorder = pipeRecorder()
        val presentation = presentation(recorder)

        presentation.withProgress(
            "Inspecting 2 queries...",
            options(color = ColorPolicy.ALWAYS, progress = ProgressPolicy.AUTO),
        ) {
            "value"
        }

        assertEquals("", recorder.stdout())
        assertEquals("", recorder.stderr())
    }

    @Test
    fun `progress auto on an interactive terminal with animation never is static`() {
        val recorder = interactiveRecorder()
        val presentation = presentation(recorder)

        presentation.withProgress(
            "Inspecting 2 queries...",
            options(progress = ProgressPolicy.AUTO, animation = AnimationPolicy.NEVER),
        ) {
            "value"
        }

        assertEquals("", recorder.stdout())
        assertContains(recorder.stderr(), ESCAPE)
        assertEquals("Inspecting 2 queries...\n", stripAnsi(recorder.stderr()))
    }

    @Test
    fun `progress auto animates with braille frames on an interactive UTF-8 terminal`() {
        assertAnimatedProgress(
            recorder = interactiveRecorder(),
            progress = ProgressPolicy.AUTO,
            animation = AnimationPolicy.AUTO,
            expectedFrames = TerminalGlyphs.BRAILLE_SPINNER_FRAMES,
        )
    }

    @Test
    fun `animation always animates even on a pipe with ASCII fallback`() {
        assertAnimatedProgress(
            recorder = pipeRecorder(),
            progress = ProgressPolicy.ALWAYS,
            animation = AnimationPolicy.ALWAYS,
            expectedFrames = TerminalGlyphs.ASCII_SPINNER_FRAMES,
        )
    }

    @Test
    fun `unicode never forces ASCII spinner frames`() {
        assertAnimatedProgress(
            recorder = interactiveRecorder(),
            progress = ProgressPolicy.AUTO,
            animation = AnimationPolicy.AUTO,
            unicode = UnicodePolicy.NEVER,
            expectedFrames = TerminalGlyphs.ASCII_SPINNER_FRAMES,
        )
    }

    @Test
    fun `unicode always forces braille frames even in a pipe`() {
        assertAnimatedProgress(
            recorder = pipeRecorder(),
            progress = ProgressPolicy.ALWAYS,
            animation = AnimationPolicy.ALWAYS,
            unicode = UnicodePolicy.ALWAYS,
            expectedFrames = TerminalGlyphs.BRAILLE_SPINNER_FRAMES,
        )
    }

    @Test
    fun `fast progress does not flash a frame before the spinner delay`() {
        val recorder = interactiveRecorder()
        val presentation =
            presentation(
                recorder = recorder,
                initialDelayMillis = 200,
            )

        val result =
            presentation.withProgress(
                "Inspecting 1 query...",
                options(progress = ProgressPolicy.ALWAYS, animation = AnimationPolicy.ALWAYS),
            ) {
                runBlocking { delay(10) }
                "value"
            }

        assertEquals("value", result)
        assertEquals("", recorder.stdout())
        assertEquals("", recorder.stderr())
    }

    @Test
    fun `JSON output suppresses progress even when forced`() {
        val recorder = interactiveRecorder()
        val presentation = presentation(recorder)

        val result =
            presentation.withProgress(
                "Inspecting 2 queries...",
                options(
                    output = OutputFormat.JSON,
                    progress = ProgressPolicy.ALWAYS,
                    animation = AnimationPolicy.ALWAYS,
                ),
            ) {
                "value"
            }

        assertEquals("value", result)
        assertEquals("", recorder.stdout())
        assertEquals("", recorder.stderr())
    }

    @Test
    fun `progress clears up when the block throws`() {
        val recorder = interactiveRecorder()
        val presentation = presentation(recorder)
        val failure = IllegalStateException("broken")

        val actual =
            assertFailsWith<IllegalStateException> {
                presentation.withProgress(
                    "Inspecting 2 queries...",
                    options(progress = ProgressPolicy.ALWAYS, animation = AnimationPolicy.ALWAYS),
                ) {
                    runBlocking { delay(30) }
                    throw failure
                }
            }

        assertEquals(failure, actual)
        assertEquals("", recorder.stdout())
        assertContains(recorder.stderr(), "Inspecting 2 queries...")
        assertTrue(recorder.stderr().endsWith("\r"))
        val cleared = recorder.stderr()
        runBlocking { delay(20) }
        assertEquals(cleared, recorder.stderr())
    }

    @Test
    fun `colored progress adds color only when requested`() {
        val coloredRecorder = pipeRecorder()
        presentation(coloredRecorder).withProgress(
            "Inspecting 1 query...",
            options(
                color = ColorPolicy.ALWAYS,
                progress = ProgressPolicy.ALWAYS,
                animation = AnimationPolicy.NEVER,
            ),
        ) {
            Unit
        }
        assertContains(coloredRecorder.stderr(), ESCAPE)
        assertEquals("Inspecting 1 query...\n", stripAnsi(coloredRecorder.stderr()))

        val plainRecorder = pipeRecorder()
        presentation(plainRecorder).withProgress(
            "Inspecting 1 query...",
            options(
                color = ColorPolicy.NEVER,
                progress = ProgressPolicy.ALWAYS,
                animation = AnimationPolicy.NEVER,
            ),
        ) {
            Unit
        }
        assertEquals("Inspecting 1 query...\n", plainRecorder.stderr())
        assertFalse(plainRecorder.stderr().contains(ESCAPE))
    }

    private fun assertAnimatedProgress(
        recorder: TerminalRecorder,
        progress: ProgressPolicy,
        animation: AnimationPolicy,
        unicode: UnicodePolicy = UnicodePolicy.AUTO,
        expectedFrames: String,
    ) {
        val presentation = presentation(recorder)
        val result =
            presentation.withProgress(
                "Inspecting 2 queries...",
                options(progress = progress, animation = animation, unicode = unicode),
            ) {
                runBlocking { delay(250) }
                "value"
            }

        assertEquals("value", result)
        assertEquals("", recorder.stdout())
        val err = recorder.stderr()
        assertContains(err, "Inspecting 2 queries...")
        assertContains(err, "\r")
        assertTrue(err.endsWith("\r"))
        assertTrue(err.any { character -> character in expectedFrames })
    }

    @Suppress("LongParameterList")
    private fun presentation(
        recorder: TerminalRecorder,
        environment: Map<String, String> = emptyMap(),
        outputEncoding: TerminalEncoding = Utf8TerminalEncoding,
        streamsAdapted: Boolean = false,
        initialDelayMillis: Long = 5,
        animationDelayMillis: Long = 5,
    ): MordantCliPresentation =
        MordantCliPresentation(
            environment = MapCliEnvironment(environment),
            terminalInterface = recorder,
            animationDelayMillis = animationDelayMillis,
            initialDelayMillis = initialDelayMillis,
            outputEncoding = outputEncoding,
            streamsAdapted = streamsAdapted,
        )

    @Suppress("LongParameterList")
    private fun options(
        output: OutputFormat = OutputFormat.TEXT,
        color: ColorPolicy = ColorPolicy.AUTO,
        progress: ProgressPolicy = ProgressPolicy.AUTO,
        animation: AnimationPolicy = AnimationPolicy.AUTO,
        unicode: UnicodePolicy = UnicodePolicy.AUTO,
        wrap: WrapPolicy = WrapPolicy.AUTO,
        wrapMarker: Boolean = true,
    ): ResolvedGlobalOptions =
        ResolvedGlobalOptions(
            backend = BackendChoice.TEXDEF,
            output = output,
            color = color,
            progress = progress,
            animation = animation,
            unicode = unicode,
            wrap = wrap,
            wrapMarker = wrapMarker,
            jobs = 1,
        )

    private fun interactiveRecorder(): TerminalRecorder =
        TerminalRecorder(
            ansiLevel = AnsiLevel.TRUECOLOR,
            width = 80,
            height = 24,
            hyperlinks = false,
            outputInteractive = true,
            inputInteractive = true,
            supportsAnsiCursor = false,
        )

    private fun pipeRecorder(): TerminalRecorder =
        TerminalRecorder(
            ansiLevel = AnsiLevel.NONE,
            width = 80,
            height = 24,
            hyperlinks = false,
            outputInteractive = false,
            inputInteractive = false,
            supportsAnsiCursor = false,
        )

    private fun stripAnsi(text: String): String = ANSI_STRIP.replace(text, "")

    private companion object {
        const val ESCAPE: String = "\u001B["
        val ANSI_STRIP = Regex("\u001B\\[[0-9;]*m")
    }
}
