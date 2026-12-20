// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine.internal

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
) {
    /** Scans one source file for definitions Cartouche can attribute. */
    fun scan(path: String): List<EngineDiscoveredDefinition> = scanFile(path, null)

    /** Scans only the selected source ranges of one file. */
    fun scan(
        path: String,
        ranges: List<EngineSourceRange>,
    ): List<EngineDiscoveredDefinition> = scanFile(path, ranges)

    /** Scans source text that is already available to the caller. */
    fun scanText(
        text: String,
        path: String,
        ranges: List<EngineSourceRange>? = null,
    ): List<EngineDiscoveredDefinition> = scanSource(text, fileSystem.absolutePath(path), ranges)

    private fun scanFile(
        path: String,
        ranges: List<EngineSourceRange>?,
    ): List<EngineDiscoveredDefinition> {
        val absolute = fileSystem.absolutePath(path)
        val text =
            if (fileSystem.isReadableFile(absolute)) {
                fileSystem.readText(absolute)
            } else {
                null
            }
        return text?.let { source -> scanSource(source, absolute, ranges) } ?: emptyList()
    }

    private fun scanSource(
        text: String,
        absolutePath: String,
        ranges: List<EngineSourceRange>?,
    ): List<EngineDiscoveredDefinition> {
        val originalLines = text.lines()
        val codeLines = EngineSourceMasking.mask(originalLines)
        val joined = codeLines.joinToString("\n")
        val lineStarts = lineStarts(codeLines)
        val discovered = mutableListOf<DiscoveredMatch>()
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
                if (names.isEmpty()) {
                    return@matchLoop
                }
                val startLine = lineIndex(match.range.first, lineStarts)
                val endLine = lineIndex(match.range.last, lineStarts)
                val excerpt = extractExcerpt(originalLines, codeLines, startLine, endLine)
                names.forEachIndexed { nameIndex, name ->
                    discovered +=
                        DiscoveredMatch(
                            definition =
                                EngineDiscoveredDefinition(
                                    name = name,
                                    path = absolutePath,
                                    line = startLine + 1,
                                    excerpt = excerpt,
                                ),
                            offset = match.range.first,
                            order = nameIndex,
                        )
                }
            }
        }
        return discovered
            .distinctBy { match -> Triple(match.offset, match.definition.name, match.definition.path) }
            .sortedWith(
                compareBy<DiscoveredMatch> { it.offset }
                    .thenBy { it.order }
                    .thenBy { it.definition.name },
            ).map { match -> match.definition }
    }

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

    private fun followsExpandafter(
        code: String,
        offset: Int,
    ): Boolean = code.substring(0, offset).trimEnd().endsWith("\\expandafter")

    private fun isDynamicCsname(
        code: String,
        match: MatchResult,
    ): Boolean {
        if (match.groupValues.getOrElse(1) { "" } != "csname") {
            return false
        }
        val suffix = code.substring(match.range.last + 1)
        return DYNAMIC_CSNAME_SUFFIX.containsMatchIn(suffix)
    }

    private fun lineIndex(
        offset: Int,
        starts: List<Int>,
    ): Int = starts.indexOfLast { start -> start <= offset }.coerceAtLeast(0)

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

private data class DiscoveredMatch(
    val definition: EngineDiscoveredDefinition,
    val offset: Int,
    val order: Int,
)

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
private val DYNAMIC_CSNAME_SUFFIX =
    Regex("^\\s+(?:[^\\s\\\\{}]+\\s+)*[^\\s\\\\{}]+\\s*\\\\endcsname")
