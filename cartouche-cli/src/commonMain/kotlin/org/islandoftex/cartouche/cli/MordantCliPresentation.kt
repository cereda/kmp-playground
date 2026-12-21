// SPDX-License-Identifier: BSD-3-Clause
@file:OptIn(kotlin.concurrent.atomics.ExperimentalAtomicApi::class)

package org.islandoftex.cartouche.cli

import com.github.ajalt.mordant.rendering.AnsiLevel
import com.github.ajalt.mordant.rendering.TextColors
import com.github.ajalt.mordant.rendering.TextStyle
import com.github.ajalt.mordant.terminal.Terminal
import com.github.ajalt.mordant.terminal.TerminalInterface
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.islandoftex.cartouche.InspectionDiagnostic
import org.islandoftex.cartouche.QueryResult
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.AtomicInt

/**
 * Mordant-backed terminal presentation with explicit, independent policies.
 *
 * Colour only styles human text output, never JSON. Progress and animation
 * write to standard error and follow the terminal interactivity detected by
 * Mordant, so a pipe or redirected stream stays clean under the `auto`
 * defaults. Unicode glyph selection is independent from colour and degrades to
 * ASCII when the terminal or output encoding cannot carry the vocabulary.
 */
@Suppress("LongParameterList")
internal class MordantCliPresentation(
    private val environment: CliEnvironment = EmptyCliEnvironment,
    private val terminalInterface: TerminalInterface? = null,
    private val animationDelayMillis: Long = DEFAULT_ANIMATION_DELAY_MILLIS,
    private val initialDelayMillis: Long = DEFAULT_SPINNER_DELAY_MILLIS,
    private val outputEncoding: TerminalEncoding = defaultTerminalEncoding(),
    private val streamsAdapted: Boolean = false,
    private val sourceContextReader: SourceContextReader = CachedSourceContextReader(platformRequestFileSystem()),
) : CliPresentation {
    private val detectionTerminal: Terminal by lazy { createTerminal() }
    private val labelStyle: TextStyle = TextColors.cyan + TextStyle(bold = true)
    private val failureStyle: TextStyle = TextColors.red + TextStyle(bold = true)
    private val progressTextStyle: TextStyle = TextColors.yellow + TextStyle(bold = true)
    private val wrapMarkerStyle: TextStyle = TextColors.cyan + TextStyle(dim = true)

    override fun renderText(
        text: String,
        options: ResolvedGlobalOptions,
    ): String {
        if (options.output != OutputFormat.TEXT || text.isEmpty() || !colorEnabled(options.color)) {
            return text
        }
        return text
            .split('\n')
            .joinToString("\n") { line -> styleLine(line) }
    }

    override fun renderPanel(
        title: String,
        rows: List<Pair<String, String>>,
        options: ResolvedGlobalOptions,
    ): String =
        if (options.output != OutputFormat.TEXT || rows.isEmpty() || !richContent(options)) {
            renderText(formatKeyValues(rows), options)
        } else {
            richRenderer(options).renderPanel(title, rows)
        }

    override fun renderResults(
        results: List<QueryResult>,
        options: ResolvedGlobalOptions,
    ): String =
        when {
            results.isEmpty() -> {
                ""
            }

            options.output != OutputFormat.TEXT -> {
                renderTextResults(results)
            }

            !richContent(options) -> {
                val arrow = glyphsFor(options).arrow
                val wrapWidth =
                    if (options.wrap == WrapPolicy.ALWAYS) {
                        presentationWidth(options)
                    } else {
                        null
                    }
                val wrapMarker =
                    if (wrapWidth != null && options.wrapMarker) {
                        val glyph = glyphsFor(options).wrapMarker
                        if (colorEnabled(options.color)) wrapMarkerStyle(glyph) else glyph
                    } else {
                        null
                    }
                renderText(renderTextResults(results, arrow, wrapWidth, wrapMarker), options)
            }

            else -> {
                richRenderer(options).renderResults(results)
            }
        }

    override fun renderDiagnostics(
        diagnostics: List<InspectionDiagnostic>,
        options: ResolvedGlobalOptions,
    ): String =
        when {
            diagnostics.isEmpty() -> {
                ""
            }

            !richContent(options) -> {
                val lines = diagnostics.joinToString("\n") { diagnostic -> diagnosticSummaryLine(diagnostic) }
                renderText(lines, options)
            }

            else -> {
                richRenderer(options).renderDiagnostics(diagnostics)
            }
        }

    override fun separatesDiagnostics(options: ResolvedGlobalOptions): Boolean = !richContent(options)

    override fun <T> withProgress(
        message: String,
        options: ResolvedGlobalOptions,
        block: () -> T,
    ): T {
        val progress = progressEnabled(options)
        if (!progress) {
            return block()
        }
        val terminal = colorTerminal(options.color)
        val colored = colorEnabled(options.color)
        val renderedMessage =
            if (colored) progressTextStyle(message) else message
        return if (!animationEnabled(options)) {
            terminal.println(renderedMessage, stderr = true)
            block()
        } else {
            animated(
                terminal = terminal,
                renderedMessage = renderedMessage,
                plainMessage = message,
                frames = glyphsFor(options).spinnerFrames,
                colored = colored,
                block = block,
            )
        }
    }

    private fun richRenderer(options: ResolvedGlobalOptions): MordantRichRenderer {
        val glyphs = glyphsFor(options)
        val theme = MordantTheme(colorTerminal(options.color), glyphs, colorEnabled(options.color))
        val wrapMarker = if (options.wrapMarker) theme.wrapMarker(glyphs.wrapMarker) else null
        return MordantRichRenderer(
            theme,
            glyphs,
            wrapSimpleResults = options.wrap != WrapPolicy.NEVER,
            wrapMarker = wrapMarker,
            sourceContextReader = sourceContextReader,
        )
    }

    private fun presentationWidth(options: ResolvedGlobalOptions): Int =
        colorTerminal(options.color)
            .size.width
            .coerceAtMost(MordantTheme.MAX_CONTENT_WIDTH)
            .coerceAtLeast(MordantTheme.MIN_CONTENT_WIDTH)

    private fun glyphsFor(options: ResolvedGlobalOptions): TerminalGlyphs =
        TerminalGlyphs.forUnicode(
            unicodeEnabled(options),
        )

    private fun unicodeEnabled(options: ResolvedGlobalOptions): Boolean =
        when (options.unicode) {
            UnicodePolicy.NEVER -> {
                false
            }

            UnicodePolicy.ALWAYS -> {
                true
            }

            UnicodePolicy.AUTO -> {
                TerminalUnicode.autoUnicodeAvailable(
                    interactive = isInteractive(),
                    term = environment.variable("TERM"),
                    outputEncoding = outputEncoding,
                    streamsAdapted = streamsAdapted,
                )
            }
        }

    private fun richContent(options: ResolvedGlobalOptions): Boolean =
        options.output == OutputFormat.TEXT &&
            isInteractive()

    private fun progressEnabled(options: ResolvedGlobalOptions): Boolean {
        if (options.output != OutputFormat.TEXT) {
            return false
        }
        return when (options.progress) {
            ProgressPolicy.NEVER -> false
            ProgressPolicy.ALWAYS -> true
            ProgressPolicy.AUTO -> isInteractive()
        }
    }

    private fun animationEnabled(options: ResolvedGlobalOptions): Boolean =
        when (options.animation) {
            AnimationPolicy.NEVER -> false
            AnimationPolicy.ALWAYS -> true
            AnimationPolicy.AUTO -> isInteractive()
        }

    private fun isInteractive(): Boolean = detectionTerminal.terminalInfo.outputInteractive

    private fun colorEnabled(policy: ColorPolicy): Boolean {
        val terminal = colorTerminal(policy)
        return terminal.terminalInfo.ansiLevel != AnsiLevel.NONE
    }

    private fun colorTerminal(policy: ColorPolicy): Terminal =
        when (policy) {
            ColorPolicy.NEVER -> {
                createTerminal(ansiLevel = AnsiLevel.NONE)
            }

            ColorPolicy.ALWAYS -> {
                createTerminal(ansiLevel = AnsiLevel.TRUECOLOR)
            }

            ColorPolicy.AUTO -> {
                val noColor = environment.variable("NO_COLOR") != null
                val forceValue = environment.variable("CLICOLOR_FORCE")
                val force = forceValue != null && forceValue.toIntOrNull() != 0
                when {
                    noColor -> createTerminal(ansiLevel = AnsiLevel.NONE)
                    force -> createTerminal(ansiLevel = AnsiLevel.TRUECOLOR)
                    else -> createTerminal()
                }
            }
        }

    private fun createTerminal(
        ansiLevel: AnsiLevel? = null,
        interactive: Boolean? = null,
    ): Terminal {
        val override = terminalInterface
        return when {
            override != null && ansiLevel != null && interactive != null -> {
                Terminal(
                    ansiLevel = ansiLevel,
                    interactive = interactive,
                    terminalInterface = override,
                )
            }

            override != null && ansiLevel != null -> {
                Terminal(ansiLevel = ansiLevel, terminalInterface = override)
            }

            override != null && interactive != null -> {
                Terminal(interactive = interactive, terminalInterface = override)
            }

            override != null -> {
                Terminal(terminalInterface = override)
            }

            ansiLevel != null && interactive != null -> {
                Terminal(ansiLevel = ansiLevel, interactive = interactive)
            }

            ansiLevel != null -> {
                Terminal(ansiLevel = ansiLevel)
            }

            interactive != null -> {
                Terminal(interactive = interactive)
            }

            else -> {
                Terminal()
            }
        }
    }

    private fun styleLine(line: String): String {
        val match = LABEL_LINE.matchEntire(line) ?: return line
        val groups = match.groupValues
        val indent = groups[GROUP_INDENT]
        val label = groups[GROUP_LABEL]
        val rest = groups[GROUP_REST]
        val style = if (label.startsWith("failure")) failureStyle else labelStyle
        return indent + style(label) + rest
    }

    @Suppress("LongParameterList")
    private fun <T> animated(
        terminal: Terminal,
        renderedMessage: String,
        plainMessage: String,
        frames: String,
        colored: Boolean,
        block: () -> T,
    ): T {
        val frameIndex = AtomicInt(0)
        val lastWidth = AtomicInt(0)
        val wroteFrame = AtomicBoolean(false)

        fun writeFrame(
            text: String,
            width: Int,
        ) {
            wroteFrame.store(true)
            val previousWidth = lastWidth.exchange(width)
            val padding = maxOf(0, previousWidth - width)
            terminal.rawPrint("\r$text${" ".repeat(padding)}", true)
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val refresher =
            scope.launch {
                try {
                    delay(initialDelayMillis.coerceAtLeast(0L))
                    while (isActive) {
                        val spinner = frames[frameIndex.fetchAndAdd(1).mod(frames.length)].toString()
                        val renderedSpinner = if (colored) progressTextStyle(spinner) else spinner
                        val width = spinner.length + 1 + plainMessage.length
                        writeFrame("$renderedSpinner $renderedMessage", width)
                        delay(animationDelayMillis.coerceAtLeast(0L))
                    }
                } catch (_: CancellationException) {
                    // The work is complete; the refresher exits.
                }
            }
        try {
            return block()
        } finally {
            refresher.cancel()
            runBlocking {
                withTimeoutOrNull(JOIN_TIMEOUT_MILLIS) {
                    listOf(refresher).joinAll()
                }
            }
            scope.cancel()
            if (wroteFrame.load()) {
                val width = lastWidth.exchange(0)
                terminal.rawPrint("\r${" ".repeat(width)}\r", true)
            }
        }
    }

    private companion object {
        const val DEFAULT_ANIMATION_DELAY_MILLIS: Long = 80L
        const val DEFAULT_SPINNER_DELAY_MILLIS: Long = 180L
        const val JOIN_TIMEOUT_MILLIS: Long = 500L
        const val GROUP_INDENT: Int = 1
        const val GROUP_LABEL: Int = 2
        const val GROUP_REST: Int = 3
        val LABEL_LINE =
            Regex("^(\\s*)([A-Za-z][A-Za-z0-9-]*(?: \\([^)]*\\))?:)(.*)$")
    }
}
