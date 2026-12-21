// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine.internal

import org.islandoftex.cartouche.engine.EngineProbeCache

/** One textual definition discovered in a loaded source file. */
internal data class EngineDiscoveredDefinition(
    val name: String,
    val path: String,
    val line: Int,
    val excerpt: String,
)

/** One half-open source range containing caller-provided context code. */
internal data class EngineSourceRange(
    val start: Int,
    val endExclusive: Int,
)

/** Discovers deterministic definition entries in loaded TeX source files. */
internal class EngineDefinitionScanner(
    private val fileSystem: EngineFileSystem,
    probeCache: EngineProbeCache? = null,
) {
    private val probeLookup = EngineProbeLookup(probeCache, fileSystem)

    /** Scans one source file for definitions Cartouche can attribute. */
    fun scan(path: String): List<EngineDiscoveredDefinition> = scanFile(path, null)

    /** Scans only the selected source ranges of one file. */
    fun scan(
        path: String,
        ranges: List<EngineSourceRange>,
    ): List<EngineDiscoveredDefinition> = scanFile(path, ranges)

    /** Finds the earliest definition of [name] in one source file. */
    fun find(
        path: String,
        name: String,
    ): EngineDiscoveredDefinition? = findInFile(path, name)

    /** Scans source text that is already available to the caller. */
    fun scanText(
        text: String,
        path: String,
        ranges: List<EngineSourceRange>? = null,
    ): List<EngineDiscoveredDefinition> = scanSource(text, fileSystem.absolutePath(path), ranges, null)

    /** Finds the earliest definition of [name] in source text already available to the caller. */
    fun findText(
        text: String,
        path: String,
        name: String,
        ranges: List<EngineSourceRange>? = null,
    ): EngineDiscoveredDefinition? = findInSource(text, fileSystem.absolutePath(path), ranges, name)

    @Suppress("ReturnCount")
    private fun scanFile(
        path: String,
        ranges: List<EngineSourceRange>?,
    ): List<EngineDiscoveredDefinition> {
        val absolute = fileSystem.absolutePath(path)
        if (!fileSystem.isReadableFile(absolute)) {
            return emptyList()
        }
        val text = fileSystem.readText(absolute) ?: return emptyList()
        if (ranges != null) {
            return scanSource(text, absolute, ranges, null)
        }
        val cached = loadSourceIndexValue(absolute)
        if (cached != null) {
            val source = prepareSource(text)
            val decoded = decodeSourceIndex(cached, source.originalLines.size)
            if (decoded != null) {
                return buildDefinitions(source.originalLines, source.codeLines, absolute, decoded)
            }
        }
        val scanned = scanMatches(text, ranges = null, targetName = null)
        val indexed = scanned.matches.map { match -> match.definition }
        storeSourceIndex(absolute, indexed)
        return buildDefinitions(scanned.originalLines, scanned.codeLines, absolute, indexed)
    }

    @Suppress("ReturnCount")
    private fun findInFile(
        path: String,
        name: String,
    ): EngineDiscoveredDefinition? {
        val absolute = fileSystem.absolutePath(path)
        if (!fileSystem.isReadableFile(absolute)) {
            return null
        }
        val text = fileSystem.readText(absolute) ?: return null
        val cached = loadSourceIndexValue(absolute)
        if (cached != null) {
            val source = prepareSource(text)
            val decoded = decodeSourceIndex(cached, source.originalLines.size)
            if (decoded != null) {
                val match = decoded.firstOrNull { definition -> definition.name == name } ?: return null
                return buildDefinition(source.originalLines, source.codeLines, absolute, match)
            }
        }
        val scanned = scanMatches(text, ranges = null, targetName = null)
        val indexed = scanned.matches.map { match -> match.definition }
        storeSourceIndex(absolute, indexed)
        val match = indexed.firstOrNull { definition -> definition.name == name } ?: return null
        return buildDefinition(scanned.originalLines, scanned.codeLines, absolute, match)
    }

    private fun scanSource(
        text: String,
        absolutePath: String,
        ranges: List<EngineSourceRange>?,
        targetName: String?,
    ): List<EngineDiscoveredDefinition> {
        val scanned = scanMatches(text, ranges, targetName)
        return buildDefinitions(
            scanned.originalLines,
            scanned.codeLines,
            absolutePath,
            scanned.matches.map { match -> match.definition },
        )
    }

    private fun findInSource(
        text: String,
        absolutePath: String,
        ranges: List<EngineSourceRange>?,
        targetName: String,
    ): EngineDiscoveredDefinition? {
        val scanned = scanMatches(text, ranges, targetName)
        val match = scanned.matches.firstOrNull() ?: return null
        return buildDefinition(
            scanned.originalLines,
            scanned.codeLines,
            absolutePath,
            match.definition,
        )
    }

    private fun scanMatches(
        text: String,
        ranges: List<EngineSourceRange>?,
        targetName: String?,
    ): ScannedSource {
        val source = prepareSource(text)
        val joined = source.codeLines.joinToString("\n")
        val lineStarts = lineStarts(source.codeLines)
        val discovered = mutableListOf<ScannedMatch>()
        definitionPatterns.forEach { pattern ->
            pattern.regex.findAll(joined).forEach matchLoop@{ match ->
                val captured = match.groupValues.drop(1)
                if (captured.all { value -> value.isEmpty() }) {
                    return@matchLoop
                }
                if (!isInRanges(match.range.first, ranges)) {
                    return@matchLoop
                }
                if (pattern.directTarget && followsExpandafter(joined, match.range.first)) {
                    return@matchLoop
                }
                if (pattern.directTarget && isDynamicCsname(joined, match)) {
                    return@matchLoop
                }
                val names = pattern.names(captured)
                if (names.isEmpty() || (targetName != null && targetName !in names)) {
                    return@matchLoop
                }
                val startLine = lineIndex(match.range.first, lineStarts)
                val endLine = lineIndex(match.range.last, lineStarts)
                names.forEachIndexed { nameIndex, name ->
                    if (targetName == null || name == targetName) {
                        discovered +=
                            ScannedMatch(
                                definition = IndexedDefinition(name, startLine, endLine),
                                offset = match.range.first,
                                order = nameIndex,
                            )
                    }
                }
            }
        }
        val ordered =
            discovered
                .distinctBy { match -> match.offset to match.definition.name }
                .sortedWith(
                    compareBy<ScannedMatch> { match -> match.offset }
                        .thenBy { match -> match.order }
                        .thenBy { match -> match.definition.name },
                )
        return ScannedSource(source.originalLines, source.codeLines, ordered)
    }

    private fun prepareSource(text: String): PreparedSource {
        val originalLines = text.lines()
        return PreparedSource(originalLines, EngineSourceMasking.mask(originalLines))
    }

    private fun buildDefinitions(
        originalLines: List<String>,
        codeLines: List<String>,
        absolutePath: String,
        definitions: List<IndexedDefinition>,
    ): List<EngineDiscoveredDefinition> {
        if (definitions.isEmpty()) {
            return emptyList()
        }
        val excerpts = mutableMapOf<Pair<Int, Int>, String>()
        return definitions.map { definition ->
            val range = definition.startLine to definition.endLine
            val excerpt =
                excerpts.getOrPut(range) {
                    extractExcerpt(
                        originalLines,
                        codeLines,
                        definition.startLine,
                        definition.endLine,
                    )
                }
            EngineDiscoveredDefinition(
                name = definition.name,
                path = absolutePath,
                line = definition.startLine + 1,
                excerpt = excerpt,
            )
        }
    }

    private fun buildDefinition(
        originalLines: List<String>,
        codeLines: List<String>,
        absolutePath: String,
        definition: IndexedDefinition,
    ): EngineDiscoveredDefinition =
        EngineDiscoveredDefinition(
            name = definition.name,
            path = absolutePath,
            line = definition.startLine + 1,
            excerpt =
                extractExcerpt(
                    originalLines,
                    codeLines,
                    definition.startLine,
                    definition.endLine,
                ),
        )

    private fun loadSourceIndexValue(absolutePath: String): String? =
        probeLookup
            .load(sourceIndexKey(absolutePath))
            ?.takeIf { encoded -> encoded.length <= SOURCE_INDEX_MAX_CHARS }

    private fun storeSourceIndex(
        absolutePath: String,
        definitions: List<IndexedDefinition>,
    ) {
        if (definitions.isEmpty()) {
            return
        }
        val encoded = encodeSourceIndex(definitions) ?: return
        probeLookup.store(
            key = sourceIndexKey(absolutePath),
            value = encoded,
            files = listOf(absolutePath),
        )
    }

    private fun encodeSourceIndex(definitions: List<IndexedDefinition>): String? {
        val values = ArrayList<String>(definitions.size * INDEX_FIELDS)
        definitions.forEach { definition ->
            values += definition.name
            values += definition.startLine.toString()
            values += definition.endLine.toString()
        }
        return encodeEngineProbeValues(values, SOURCE_INDEX_MAX_CHARS)
    }

    @Suppress("ReturnCount")
    private fun decodeSourceIndex(
        encoded: String,
        lineCount: Int,
    ): List<IndexedDefinition>? {
        if (encoded.isEmpty() || encoded.length > SOURCE_INDEX_MAX_CHARS) {
            return null
        }
        val values = decodeEngineProbeValues(encoded) ?: return null
        if (values.isEmpty() || values.size % INDEX_FIELDS != 0) {
            return null
        }
        val definitions = ArrayList<IndexedDefinition>(values.size / INDEX_FIELDS)
        var index = 0
        while (index < values.size) {
            val name = values[index].takeIf { value -> value.isNotBlank() } ?: return null
            val startLine = values[index + 1].toIntOrNull() ?: return null
            val endLine = values[index + 2].toIntOrNull() ?: return null
            if (startLine < 0 || endLine < startLine || endLine >= lineCount) {
                return null
            }
            definitions += IndexedDefinition(name, startLine, endLine)
            index += INDEX_FIELDS
        }
        return definitions
    }

    private fun sourceIndexKey(path: String): String = engineProbeKey(INDEX_KEY, INDEX_VERSION, path)

    private fun isInRanges(
        offset: Int,
        ranges: List<EngineSourceRange>?,
    ): Boolean = ranges?.any { range -> offset in range.start until range.endExclusive } ?: true

    private fun lineStarts(lines: List<String>): List<Int> {
        val starts = mutableListOf(0)
        lines.indices.drop(1).forEach { index ->
            starts += starts.last() + lines[index - 1].length + 1
        }
        return starts
    }

    @Suppress("ReturnCount")
    private fun followsExpandafter(
        code: String,
        offset: Int,
    ): Boolean {
        var end = offset
        while (end > 0 && code[end - 1].isWhitespace()) {
            end -= 1
        }
        if (end < EXPANDAFTER.length) {
            return false
        }
        val start = end - EXPANDAFTER.length
        for (index in EXPANDAFTER.indices) {
            if (code[start + index] != EXPANDAFTER[index]) {
                return false
            }
        }
        return true
    }

    private fun isDynamicCsname(
        code: String,
        match: MatchResult,
    ): Boolean {
        if (match.groups[1]?.value != "csname") {
            return false
        }
        return DYNAMIC_CSNAME_SUFFIX.matchAt(code, match.range.last + 1) != null
    }

    private fun lineIndex(
        offset: Int,
        starts: List<Int>,
    ): Int {
        var low = 0
        var high = starts.lastIndex
        var found = 0
        while (low <= high) {
            val middle = (low + high) ushr 1
            if (starts[middle] <= offset) {
                found = middle
                low = middle + 1
            } else {
                high = middle - 1
            }
        }
        return found
    }

    private fun extractExcerpt(
        originalLines: List<String>,
        codeLines: List<String>,
        startIndex: Int,
        matchEndIndex: Int,
    ): String {
        val excerpt = mutableListOf<String>()
        var balance = 0
        var index = startIndex
        while (index < originalLines.size && excerpt.size < MAX_EXCERPT_LINES) {
            excerpt += originalLines[index]
            balance += braceBalance(codeLines[index])
            index += 1
            if (index > matchEndIndex && balance <= 0) {
                break
            }
        }
        return excerpt.joinToString("\n").trimEnd()
    }

    private fun braceBalance(line: String): Int {
        var balance = 0
        var index = 0
        while (index < line.length) {
            when (line[index]) {
                '\\' -> index += 1
                '{' -> balance += 1
                '}' -> balance -= 1
            }
            index += 1
        }
        return balance
    }
}

private data class ScannedMatch(
    val definition: IndexedDefinition,
    val offset: Int,
    val order: Int,
)

private data class IndexedDefinition(
    val name: String,
    val startLine: Int,
    val endLine: Int,
)

private data class ScannedSource(
    val originalLines: List<String>,
    val codeLines: List<String>,
    val matches: List<ScannedMatch>,
)

private data class PreparedSource(
    val originalLines: List<String>,
    val codeLines: List<String>,
)

private const val INDEX_KEY = "source-index"
private const val INDEX_VERSION = "1"
private const val INDEX_FIELDS = 3

/** Maximum persisted source-index size in characters (256 KiB). */
internal const val SOURCE_INDEX_MAX_CHARS: Int = 256 * 1024

private data class DefinitionPattern(
    val regex: Regex,
    val names: (List<String>) -> List<String>,
    val directTarget: Boolean = false,
)

private val definitionPatterns =
    listOf(
        DefinitionPattern(
            regex =
                Regex(
                    "\\\\$MODIFIER_PREFIX" +
                        "(?:gdef|edef|xdef|def|cdef)\\*?\\s*\\\\$DIRECT_TARGET",
                ),
            names = { captured -> listOf(capturedName(captured)) },
            directTarget = true,
        ),
        DefinitionPattern(
            regex =
                Regex("\\\\$MODIFIER_PREFIX(?:let|futurelet)\\*?\\s*\\\\$DIRECT_TARGET"),
            names = { captured -> listOf(capturedName(captured)) },
            directTarget = true,
        ),
        DefinitionPattern(
            regex =
                Regex(
                    "\\\\(?:newcommand|renewcommand|providecommand|DeclareRobustCommand|" +
                        "NewDocumentCommand|RenewDocumentCommand|ProvideDocumentCommand|" +
                        "DeclareDocumentCommand|NewExpandableDocumentCommand|" +
                        "RenewExpandableDocumentCommand|ProvideExpandableDocumentCommand|" +
                        "DeclareExpandableDocumentCommand|DeclareTextCommand|" +
                        "DeclareTextFontCommand|DeclareTextFontDefault|DeclareMathOperator|" +
                        "DeclareSymbolFont|DeclareMathAlphabet|DeclareRobustFont|" +
                        "DeclarePairedDelimiter|DeclareFixedFont|newfont|newfontfamily)" +
                        "\\*?\\s*(?:\\\\$DIRECT_TARGET|\\{\\s*\\\\([^\\s{},]+)\\s*\\})",
                ),
            names = { captured -> listOf(capturedName(captured)) },
            directTarget = true,
        ),
        DefinitionPattern(
            regex =
                Regex(
                    "\\\\$MODIFIER_PREFIX(?:newcount|countdef|newdimen|dimendef|" +
                        "newdimension|newinteger|newconstant|newconditional|newmacro|" +
                        "setnewconstant|setnewmacro|newskip|skipdef|" +
                        "newtoks|toksdef|newbox|chardef|mathchardef|newread|" +
                        "newwrite|newinsert|newmuskip)\\*?\\s*" +
                        "(?:\\\\$DIRECT_TARGET|\\{\\s*\\\\([^\\s{},]+)\\s*\\})",
                ),
            names = { captured -> listOf(capturedName(captured)) },
            directTarget = true,
        ),
        DefinitionPattern(
            regex =
                Regex(
                    "\\\\cs_(?:new|set|define)(?:_(?:protected|eq))?:N" +
                        "(?:pn|N|n|nn|NN)\\s*\\\\([A-Za-z@_]+(?::[A-Za-z@_]+)*)",
                ),
            names = { captured -> listOf(capturedName(captured)) },
        ),
        DefinitionPattern(
            regex =
                Regex(
                    "(?:\\\\expandafter\\s*)?\\\\(?:gdef|edef|xdef|def)\\*?\\s*" +
                        "\\\\csname\\s+([^\\s\\\\{}]+)\\s*\\\\endcsname",
                ),
            names = { captured -> listOf(capturedName(captured)) },
        ),
        DefinitionPattern(
            regex =
                Regex(
                    "\\\\(install[a-z]*commandhandler)\\s+\\\\[^\\s{}]+\\s+" +
                        "(?:\\{\\s*([^\\s{}]+)\\s*\\}|\\\\([^\\s{}]+))",
                ),
            names = { captured ->
                val handler = captured[0]
                val raw =
                    captured.getOrNull(1)?.takeIf { value -> value.isNotBlank() }
                        ?: captured.getOrNull(2)?.let { value -> "\\$value" }.orEmpty()
                val base = contextDefinitionName(raw)
                if (base == null) {
                    emptyList()
                } else {
                    val direct = handler.contains("direct")
                    val setupOnly = handler == "installsetuponlycommandhandler"
                    buildList {
                        add("setup$base")
                        add("setupcurrent$base")
                        add("${base}parameter")
                        if (!direct && !setupOnly) {
                            add("${base}parameterhash")
                        }
                        if (!setupOnly) {
                            add("use${base}styleandcolor")
                            add("use${base}styleparameter")
                            add("use${base}colorparameter")
                        }
                        if (!direct && !setupOnly && !handler.contains("simple")) {
                            add("define$base")
                        }
                    }
                }
            },
        ),
        DefinitionPattern(
            regex = Regex("\\\\definehead\\s*\\[\\s*([^\\]]+?)\\s*\\]"),
            names = { captured ->
                val base = contextDefinitionName(captured[0])
                if (base == null) {
                    emptyList()
                } else {
                    listOf(base, "start$base", "stop$base")
                }
            },
        ),
        DefinitionPattern(
            regex = Regex("\\\\defineframedtext\\s*\\[\\s*([^\\]]+?)\\s*\\]"),
            names = { captured ->
                val base = contextDefinitionName(captured[0])
                if (base == null) {
                    emptyList()
                } else {
                    listOf(base, "start$base", "stop$base")
                }
            },
        ),
        DefinitionPattern(
            regex = Regex("\\\\defineframed\\s*\\[\\s*([^\\]]+?)\\s*\\]"),
            names = { captured ->
                val base = contextDefinitionName(captured[0])
                if (base == null) emptyList() else listOf(base)
            },
        ),
        DefinitionPattern(
            regex = Regex("\\\\definealternativestyle\\s*\\[([^\\]]*)\\]"),
            names = { captured ->
                captured[0]
                    .split(',')
                    .mapNotNull { token -> contextDefinitionName(token.trim()) }
                    .distinct()
            },
        ),
        DefinitionPattern(
            regex =
                Regex(
                    "\\\\(?:new|renew|provide)environment\\*?\\s*\\{\\s*([^\\s{},]+)\\s*\\}",
                ),
            names = { captured ->
                val name = capturedName(captured)
                listOf(name, "end$name")
            },
        ),
        DefinitionPattern(
            regex =
                Regex(
                    "\\\\(?:New|Renew|Provide|Declare)(?:Expandable)?DocumentEnvironment" +
                        "\\*?\\s*\\{\\s*([^\\s{},]+)\\s*\\}",
                ),
            names = { captured ->
                val name = capturedName(captured)
                listOf(name, "end$name")
            },
        ),
        DefinitionPattern(
            regex =
                Regex(
                    "\\\\newtheorem\\*?\\s*\\{\\s*([^\\s{},]+)\\s*\\}" +
                        "(?:\\s*\\[\\s*([^\\]]*)\\])?",
                ),
            names = { captured ->
                val name = capturedName(captured)
                if (captured.getOrNull(1).isNullOrBlank()) {
                    listOf(name, "end$name", "the$name", "c@$name")
                } else {
                    listOf(name, "end$name", "the$name")
                }
            },
        ),
        DefinitionPattern(
            regex = Regex("\\\\(?:new|renew|provide)if\\*?\\s*\\\\$DIRECT_TARGET"),
            names = { captured ->
                val name = capturedName(captured)
                if (name.startsWith(IF_PREFIX) && name.length > IF_PREFIX.length) {
                    val base = name.removePrefix(IF_PREFIX)
                    listOf(name, "${base}true", "${base}false")
                } else {
                    listOf(name)
                }
            },
            directTarget = true,
        ),
        DefinitionPattern(
            regex = Regex("\\\\(?:new|renew|provide)bool\\s*\\{\\s*([^\\s{},]+)\\s*\\}"),
            names = { captured ->
                val name = capturedName(captured)
                listOf("if$name", "${name}true", "${name}false")
            },
        ),
        DefinitionPattern(
            regex =
                Regex(
                    "\\\\newlength\\s*\\{\\s*\\\\([^\\s{},]+)\\s*\\}(?!\\s*\\{)",
                ),
            names = { captured -> listOf(capturedName(captured)) },
        ),
        DefinitionPattern(
            regex = Regex("\\\\newcounter\\s*\\{\\s*([^\\s{},]+)\\s*\\}"),
            names = { captured ->
                val name = capturedName(captured)
                listOf("the$name", "c@$name")
            },
        ),
    )

private fun capturedName(captured: List<String>): String =
    captured
        .firstOrNull { value -> value.isNotEmpty() }
        .orEmpty()

private fun contextDefinitionName(raw: String): String? {
    val token = raw.trim()
    if (token.isEmpty() || token.any { ch -> ch.isWhitespace() || ch in "#,{}" }) {
        return null
    }
    val resolved =
        when {
            token.startsWith("\\") && "!" in token -> token.substringAfter('!')
            token.startsWith("\\") -> token.removePrefix("\\")
            else -> token
        }
    return resolved.takeIf { name ->
        !name.startsWith("??") &&
            name.none { ch -> ch == '\\' || ch == '!' } &&
            CONTEXT_NAME.matches(name)
    }
}

private const val MODIFIER_PREFIX =
    "(?:(?:global|long|outer|protected|permanent|aliased|mutable|frozen|" +
        "enforced|tolerant|instance|immutable|reliable|expanded)\\s+)*"
private const val DIRECT_TARGET =
    "([A-Za-z@]+(?![A-Za-z@])|[^A-Za-z@\\s\\\\{}])"
private val CONTEXT_NAME = Regex("^[A-Za-z@][A-Za-z@:_-]*$")
private const val IF_PREFIX = "if"
private const val MAX_EXCERPT_LINES = 200
private const val EXPANDAFTER = "\\expandafter"
private val DYNAMIC_CSNAME_SUFFIX =
    Regex("\\s+(?:[^\\s\\\\{}]+\\s+)*[^\\s\\\\{}]+\\s*\\\\endcsname")
