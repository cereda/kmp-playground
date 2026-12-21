// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cli

import org.islandoftex.cartouche.SourceLocation

/** One numbered source line shown around a definition. */
internal data class SourceContextLine(
    val number: Int,
    val text: String,
)

/** Surrounding source lines for an interactive description. */
internal data class SourceContext(
    val before: List<SourceContextLine>,
    val after: List<SourceContextLine>,
    val ellipsisBefore: Boolean,
    val ellipsisAfter: Boolean,
)

/** Reads nearby source lines for a recovered source location. */
internal fun interface SourceContextReader {
    fun context(
        location: SourceLocation,
        excerptText: String,
    ): SourceContext?
}

/** Cached, bounded source-context lookup over the host file port. */
internal class CachedSourceContextReader(
    private val fileSystem: RequestFileSystem,
    private val beforeLines: Int = DEFAULT_BEFORE_LINES,
    private val afterLines: Int = DEFAULT_AFTER_LINES,
    private val maxSourceBytes: Int = DEFAULT_MAX_SOURCE_BYTES,
    private val maxCachedFiles: Int = DEFAULT_MAX_CACHED_FILES,
) : SourceContextReader {
    private val cache = mutableMapOf<String, List<String>?>()
    private val cachedPaths = ArrayDeque<String>()

    @Suppress("ReturnCount")
    override fun context(
        location: SourceLocation,
        excerptText: String,
    ): SourceContext? {
        val excerptLines = excerptText.lines()
        if (excerptLines.size >= MAX_CONTEXT_EXCERPT_LINES || excerptLines.isEmpty()) {
            return null
        }
        val lines = cachedLines(location.file) ?: return null
        val start = location.line
        val end = start + excerptLines.size - 1
        if (!matches(lines, start, excerptLines)) {
            return null
        }
        val beforeStart = maxOf(1, start - beforeLines)
        val afterEnd = minOf(lines.size, end + afterLines)
        return SourceContext(
            before =
                (beforeStart until start).map { number ->
                    SourceContextLine(number, lines[number - 1])
                },
            after =
                (end until afterEnd).map { index ->
                    SourceContextLine(index + 1, lines[index])
                },
            ellipsisBefore = beforeStart > 1,
            ellipsisAfter = afterEnd < lines.size,
        )
    }

    private fun cachedLines(path: String): List<String>? {
        if (cache.containsKey(path)) {
            return cache[path]
        }
        val lines = loadLines(path)
        if (cachedPaths.size >= maxCachedFiles.coerceAtLeast(1)) {
            val oldest = cachedPaths.removeFirst()
            cache.remove(oldest)
        }
        cache[path] = lines
        cachedPaths.addLast(path)
        return lines
    }

    private fun matches(
        lines: List<String>,
        start: Int,
        excerptLines: List<String>,
    ): Boolean =
        start >= 1 &&
            start + excerptLines.size - 1 <= lines.size &&
            excerptLines.indices.all { offset ->
                lines[start - 1 + offset].trimEnd() == excerptLines[offset].trimEnd()
            }

    private fun loadLines(path: String): List<String>? =
        when (val read = fileSystem.readFile(path)) {
            is RequestFileRead.Bytes -> {
                if (read.value.size > maxSourceBytes) {
                    null
                } else {
                    read.value.decodeToString(throwOnInvalidSequence = false).lines()
                }
            }

            is RequestFileRead.Failed -> {
                null
            }
        }

    private companion object {
        const val DEFAULT_BEFORE_LINES: Int = 2
        const val DEFAULT_AFTER_LINES: Int = 3
        const val MAX_CONTEXT_EXCERPT_LINES: Int = 200
        const val DEFAULT_MAX_SOURCE_BYTES: Int = 8 * 1024 * 1024
        const val DEFAULT_MAX_CACHED_FILES: Int = 32
    }
}
