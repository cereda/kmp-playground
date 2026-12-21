// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine.internal

import org.islandoftex.cartouche.engine.EngineProbeCache

/** The encoding marker for persistent engine probe keys. */
internal const val ENGINE_PROBE_KEY_FORMAT: String = "cartouche-engine-probe/1"

/** Splits `kpsewhich` output into printed lines without inventing a trailing line. */
internal fun kpsewhichOutputLines(output: String): List<String> {
    if (output.isEmpty()) {
        return emptyList()
    }
    val lines = output.split('\n').map { line -> line.trimEnd('\r').trim() }
    return if (output.endsWith('\n')) {
        lines.dropLast(1)
    } else {
        lines
    }
}

/**
 * Maps batched `kpsewhich` output to requested names, or returns null when
 * the legacy or new output shape cannot be aligned unambiguously.
 */
internal fun mapKpsewhichBatchAnswers(
    requested: List<String>,
    output: String,
    exitCode: Int,
): List<String?>? {
    val lines = kpsewhichOutputLines(output)
    return when {
        exitCode == 0 -> {
            lines.takeIf { values -> values.size == requested.size && values.none { it.isEmpty() } }
        }

        lines.any { line -> line.isEmpty() } -> {
            lines
                .takeIf { values -> values.size <= requested.size }
                ?.map { line -> line.takeIf { it.isNotEmpty() } }
                ?.plus(List(requested.size - lines.size) { null })
        }

        lines.size == requested.lastIndex &&
            lines.indices.all { index -> kpsewhichAnswerMatches(requested[index], lines[index]) } -> {
            lines + null
        }

        else -> {
            null
        }
    }
}

private fun kpsewhichAnswerMatches(
    requested: String,
    answer: String,
): Boolean {
    val requestedName = requested.substringAfterLast('/').substringAfterLast('\\')
    val answerName = answer.substringAfterLast('/').substringAfterLast('\\')
    return requestedName == answerName
}

/** Encodes unambiguous, length-prefixed probe key fields. */
internal fun engineProbeKey(vararg fields: String): String = engineProbeKey(fields.asList())

/** Encodes unambiguous, length-prefixed probe key fields. */
internal fun engineProbeKey(fields: List<String>): String =
    buildString {
        append(ENGINE_PROBE_KEY_FORMAT)
        fields.forEach { field ->
            append('|')
            append(field.length)
            append(':')
            append(field)
        }
    }

/** Encodes a positive list of probe values into one opaque cache value. */
internal fun encodeEngineProbeValues(values: List<String>): String =
    encodeEngineProbeValues(values, Int.MAX_VALUE) ?: error("The encoded probe value exceeds the platform limit.")

/**
 * Encodes a positive list of probe values into one opaque cache value, or
 * returns null when its size would exceed [maxLength] characters.
 */
internal fun encodeEngineProbeValues(
    values: List<String>,
    maxLength: Int,
): String? {
    val length =
        values.fold(
            values.size
                .toString()
                .length
                .toLong(),
        ) { total, value ->
            total + 2L + value.length.toString().length + value.length
        }
    if (length > maxLength.toLong()) {
        return null
    }
    return buildString {
        append(values.size)
        values.forEach { value ->
            append('|')
            append(value.length)
            append(':')
            append(value)
        }
    }
}

/** Decodes values written by [encodeEngineProbeValues], or null if malformed. */
@Suppress("ReturnCount")
internal fun decodeEngineProbeValues(encoded: String): List<String>? {
    if (encoded == "0") {
        return emptyList()
    }
    val separator = encoded.indexOf('|')
    if (separator <= 0) {
        return null
    }
    val count = encoded.substring(0, separator).toIntOrNull() ?: return null
    if (count <= 0) {
        return null
    }
    var cursor = separator + 1
    val values = mutableListOf<String>()
    repeat(count) {
        if (values.isNotEmpty()) {
            if (cursor >= encoded.length || encoded[cursor] != '|') {
                return null
            }
            cursor += 1
        }
        val colon = encoded.indexOf(':', cursor)
        if (colon <= cursor) {
            return null
        }
        val length = encoded.substring(cursor, colon).toIntOrNull() ?: return null
        if (length < 0) {
            return null
        }
        val start = colon + 1
        val end = start.toLong() + length.toLong()
        if (end > encoded.length.toLong()) {
            return null
        }
        val endIndex = end.toInt()
        values += encoded.substring(start, endIndex)
        cursor = endIndex
    }
    return values.takeIf { cursor == encoded.length }
}

/**
 * Access to one optional [EngineProbeCache] that never lets cache failures
 * escape into an inspection.
 */
internal class EngineProbeLookup(
    private val cache: EngineProbeCache?,
    private val fileSystem: EngineFileSystem,
) {
    /** Returns a cached positive value for [key], or null. */
    fun load(key: String): String? {
        val active = cache ?: return null
        return try {
            active.load(key, fileSystem.probeEnvironment())?.takeIf { value -> value.isNotBlank() }
        } catch (_: Exception) {
            null
        }
    }

    /** Stores one positive [value], skipping blank values and cache failures. */
    fun store(
        key: String,
        value: String,
        files: List<String>,
    ) {
        val active = cache ?: return
        if (key.isBlank() || value.isBlank()) {
            return
        }
        try {
            active.store(key, value, files, fileSystem.probeEnvironment())
        } catch (_: Exception) {
            // Probe caching is best effort and never changes an inspection.
        }
    }
}

/**
 * Resolves one executable through [probeLookup], revalidating a cached path
 * before using it and persisting only a positive executable resolution.
 */
internal fun resolveCachedExecutable(
    fileSystem: EngineFileSystem,
    probeLookup: EngineProbeLookup,
    name: String,
    workingDirectory: String,
): String? {
    val key = engineProbeKey("executable", name, workingDirectory)
    val cached = probeLookup.load(key)?.takeIf(fileSystem::isExecutableFile)
    if (cached != null) {
        return cached
    }
    return fileSystem.findExecutable(name, workingDirectory)?.also { path ->
        probeLookup.store(key, path, listOf(path))
    }
}

/**
 * Captures only environment variables relevant to host TeX executable and
 * Kpathsea lookups. Arbitrary environment values are never given to the cache.
 */
internal fun EngineFileSystem.probeEnvironment(): Map<String, String> =
    PROBE_ENVIRONMENT_VARIABLES
        .mapNotNull { name -> environmentVariable(name)?.let { value -> name to value } }
        .toMap()

private val PROBE_ENVIRONMENT_VARIABLES: List<String> =
    listOf(
        "PATH",
        "PATHEXT",
        "HOME",
        "USERPROFILE",
        "HOMEDRIVE",
        "HOMEPATH",
        "TMPDIR",
        "TEMP",
        "TMP",
        "LANG",
        "LC_ALL",
        "LC_CTYPE",
        "LC_MESSAGES",
        "TEXMF",
        "TEXMFHOME",
        "TEXMFLOCAL",
        "TEXMFSYSVAR",
        "TEXMFSYSCONFIG",
        "TEXMFVAR",
        "TEXMFCONFIG",
        "TEXMFOS",
        "TEXMFDIST",
        "TEXMFMAIN",
        "TEXMFWEB",
        "TEXMFDBS",
        "TEXMFCNF",
        "TEXMFLOG",
        "TEXFORMATS",
        "TEXFONTS",
        "TEXFONTMAPS",
        "TEXINPUTS",
        "TEXINPUTS.kpsewhich",
        "TEXINPUTS.pdftex",
        "TEXINPUTS.luatex",
        "TEXINPUTS.xetex",
        "TEXINPUTS.context",
        "BIBINPUTS",
        "BSTINPUTS",
        "INDEXSTYLE",
        "LUA_PATH",
        "LUA_CPATH",
        "LUATEXFONTS",
        "OPENTYPEFONTS",
        "TTFONTS",
        "ENCFONTS",
        "VFONTS",
        "T1FONTS",
        "KPSE_DOT",
        "KPATHSEA_DEBUG",
        "SELFAUTOPARENT",
        "SELFAUTOLOC",
        "SELFAUTODIR",
        "SOURCE_DATE_EPOCH",
    ).distinct()
