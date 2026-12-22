// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine.internal

import org.islandoftex.cartouche.engine.EngineProbeCache
import org.islandoftex.cartouche.engine.FakeEngineFileSystem
import org.islandoftex.cartouche.engine.FakeEngineProbeCache
import org.islandoftex.cartouche.engine.RecordedProbeFact
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EngineDefinitionScannerTest {
    @Test
    fun `an unreadable source has no definitions`() {
        val scanner = EngineDefinitionScanner(FakeEngineFileSystem())

        assertTrue(scanner.scan("missing.tex").isEmpty())
    }

    @Test
    fun `comments and verbatim regions cannot contribute definitions`() {
        val fileSystem = FakeEngineFileSystem()
        fileSystem.files["/tex/source.tex"] =
            "\\newcommand{\\visible}{value}\n" +
            "\\newcommand{\\commented}{value} % \\newcommand{\\ignored}{value}\n" +
            "\\verb|\\newcommand{\\inline}{value}|\n" +
            "\\begin{verbatim}\n" +
            "\\newcommand{\\inside}{value}\n" +
            "\\end{verbatim}\n" +
            "\\newcommand{\\escaped}{50\\%}\n" +
            "\\newcommand{\\after}{value}\n"
        val scanner = EngineDefinitionScanner(fileSystem)

        val names = scanner.scan("/tex/source.tex").map { definition -> definition.name }

        assertTrue("visible" in names)
        assertTrue("commented" in names)
        assertTrue("escaped" in names)
        assertTrue("after" in names)
        assertFalse("ignored" in names)
        assertFalse("inline" in names)
        assertFalse("inside" in names)
    }

    @Test
    fun `an unmatched definition excerpt is bounded`() {
        val fileSystem = FakeEngineFileSystem()
        fileSystem.files["/tex/source.tex"] =
            buildString {
                appendLine("\\newcommand{\\long}{")
                repeat(205) { appendLine("{") }
            }
        val scanner = EngineDefinitionScanner(fileSystem)

        val definition = scanner.scan("/tex/source.tex").single()

        assertEquals("long", definition.name)
        assertEquals(200, definition.excerpt.lines().size)
    }

    @Test
    fun `expanded csname definitions preserve digits and punctuation`() {
        val fileSystem = FakeEngineFileSystem()
        fileSystem.files["/tex/source.tex"] =
            "\\expandafter\\def\\csname foo2\\endcsname{body}\n" +
            "\\expandafter\\def\\csname foo.bar\\endcsname{body}\n"

        val definitions = EngineDefinitionScanner(fileSystem).scan("/tex/source.tex")

        assertEquals(listOf("foo2", "foo.bar"), definitions.map { definition -> definition.name })
    }

    @Test
    fun `a literal csname definition does not also report csname`() {
        val fileSystem = FakeEngineFileSystem()
        fileSystem.files["/tex/source.tex"] = "\\def\\csname foo2\\endcsname{body}\n"

        val definitions = EngineDefinitionScanner(fileSystem).scan("/tex/source.tex")

        assertEquals(listOf("foo2"), definitions.map { definition -> definition.name })
    }

    @Test
    fun `a dynamic multi-token csname definition does not report csname`() {
        val fileSystem = FakeEngineFileSystem()
        fileSystem.files["/tex/source.tex"] =
            "\\def\\csname foo bar\\endcsname{body}\n"

        val definitions = EngineDefinitionScanner(fileSystem).scan("/tex/source.tex")

        assertTrue(definitions.isEmpty())
    }

    @Test
    fun `a direct control word ends before a digit`() {
        val fileSystem = FakeEngineFileSystem()
        fileSystem.files["/tex/source.tex"] =
            "\\let\\foo2=body\n" +
            "\\def\\bar3{body}\n"

        val definitions = EngineDefinitionScanner(fileSystem).scan("/tex/source.tex")

        assertEquals(listOf("foo", "bar"), definitions.map { definition -> definition.name })
    }

    @Test
    fun `direct control symbols are complete definitions`() {
        val fileSystem = FakeEngineFileSystem()
        fileSystem.files["/tex/source.tex"] =
            "\\def\\%{body}\n" +
            "\\def\\#{body}\n" +
            "\\def\\={body}\n"

        val definitions = EngineDefinitionScanner(fileSystem).scan("/tex/source.tex")

        assertEquals(listOf("%", "#", "="), definitions.map { definition -> definition.name })
    }

    @Test
    fun `newtheorem lists its primary name before generated aliases`() {
        val fileSystem = FakeEngineFileSystem()
        fileSystem.files["/tex/source.tex"] = "\\newtheorem{theorem}{Theorem}\n"

        val definitions = EngineDefinitionScanner(fileSystem).scan("/tex/source.tex")

        assertEquals(
            listOf("theorem", "endtheorem", "thetheorem", "c@theorem"),
            definitions.map { definition -> definition.name },
        )
    }

    @Test
    fun `newtheorem with a shared counter omits its unshared counter alias`() {
        val fileSystem = FakeEngineFileSystem()
        fileSystem.files["/tex/source.tex"] = "\\newtheorem{theorem}[shared]{Theorem}\n"

        val definitions = EngineDefinitionScanner(fileSystem).scan("/tex/source.tex")

        assertEquals(
            listOf("theorem", "endtheorem", "thetheorem"),
            definitions.map { definition -> definition.name },
        )
    }

    @Test
    fun `newcolumntype does not contribute a control sequence`() {
        val fileSystem = FakeEngineFileSystem()
        fileSystem.files["/tex/source.tex"] =
            "\\newcolumntype{Y}{>{...}p{1cm}}\n" +
            "\\newcolumntype{\\Y}{>{...}p{1cm}}\n"

        val definitions = EngineDefinitionScanner(fileSystem).scan("/tex/source.tex")

        assertTrue(definitions.isEmpty())
    }

    @Test
    fun `command declarations contribute direct and control-sequence names`() {
        val fileSystem = FakeEngineFileSystem()
        fileSystem.files["/tex/source.tex"] =
            """
            \gdef\gdefname{}
            \long\def\longname{}
            \let\letname=\gdefname
            \futurelet\futurename\letname
            \newcommand\commandname{}
            \renewcommand{\renewedname}{}
            \DeclareRobustCommand\robustname{}
            \NewDocumentCommand\documentname{}{}
            \cs_new:Npn \explname:nn {}
            \cs_set_eq:NN \copyfrom \explname:nn
            """.trimIndent()

        val names =
            EngineDefinitionScanner(fileSystem)
                .scan("/tex/source.tex")
                .map { definition -> definition.name }

        assertEquals(
            listOf(
                "gdefname",
                "longname",
                "letname",
                "futurename",
                "commandname",
                "renewedname",
                "robustname",
                "documentname",
                "explname:nn",
                "copyfrom",
            ),
            names,
        )
    }

    @Test
    fun `register allocators contribute their control-sequence names`() {
        val fileSystem = FakeEngineFileSystem()
        fileSystem.files["/tex/source.tex"] =
            """
            \newcount\countname
            \countdef\countdefname=0
            \newdimen\dimenname
            \dimendef\dimendefname=0
            \newskip\skipname
            \skipdef\skipdefname=0
            \newtoks\toksname
            \toksdef\toksdefname=0
            \newbox\boxname
            \chardef\chardefname=65
            \mathchardef\mathchardefname=1000
            \newread\readname
            \newwrite\writename
            \newinsert\insertname
            \newmuskip\muskipname
            """.trimIndent()

        val names =
            EngineDefinitionScanner(fileSystem)
                .scan("/tex/source.tex")
                .map { definition -> definition.name }

        assertEquals(
            listOf(
                "countname",
                "countdefname",
                "dimenname",
                "dimendefname",
                "skipname",
                "skipdefname",
                "toksname",
                "toksdefname",
                "boxname",
                "chardefname",
                "mathchardefname",
                "readname",
                "writename",
                "insertname",
                "muskipname",
            ),
            names,
        )
    }

    @Test
    fun `environment and conditional declarations contribute generated aliases`() {
        val fileSystem = FakeEngineFileSystem()
        fileSystem.files["/tex/source.tex"] =
            """
            \newenvironment{first}{}{}
            \renewenvironment{second}{}{}
            \provideenvironment{third}{}{}
            \NewDocumentEnvironment{fourth}{}{}{}
            \RenewDocumentEnvironment{fifth}{}{}{}
            \ProvideDocumentEnvironment{sixth}{}{}{}
            \DeclareDocumentEnvironment{seventh}{}{}{}
            \newif\ifflag
            \newbool{toggle}
            \newtheorem{theorem}{Theorem}
            \newtheorem{shared}[theorem]{Shared}
            """.trimIndent()

        val names =
            EngineDefinitionScanner(fileSystem)
                .scan("/tex/source.tex")
                .map { definition -> definition.name }

        assertEquals(
            listOf(
                "first",
                "endfirst",
                "second",
                "endsecond",
                "third",
                "endthird",
                "fourth",
                "endfourth",
                "fifth",
                "endfifth",
                "sixth",
                "endsixth",
                "seventh",
                "endseventh",
                "ifflag",
                "flagtrue",
                "flagfalse",
                "iftoggle",
                "toggletrue",
                "togglefalse",
                "theorem",
                "endtheorem",
                "thetheorem",
                "c@theorem",
                "shared",
                "endshared",
                "theshared",
            ),
            names,
        )
    }

    @Test
    fun `length and counter declarations omit non-declaration lookalikes`() {
        val fileSystem = FakeEngineFileSystem()
        fileSystem.files["/tex/source.tex"] =
            """
            \newlength{\mylength}
            \newlength{\lookalike}{ignored}
            \newlength\unbraced
            \newcounter{mycounter}
            \newcounter{othercounter}[mycounter]
            """.trimIndent()

        val names =
            EngineDefinitionScanner(fileSystem)
                .scan("/tex/source.tex")
                .map { definition -> definition.name }

        assertEquals(
            listOf(
                "mylength",
                "themycounter",
                "c@mycounter",
                "theothercounter",
                "c@othercounter",
            ),
            names,
        )
    }

    @Test
    fun `scanner text and file ranges restrict definitions to caller ranges`() {
        val text =
            "\\newcommand{\\outside}{one}\n" +
                "\\newcommand{\\inside}{two}\n" +
                "\\newcommand{\\after}{three}\n"
        val start = text.indexOf("\\newcommand{\\inside}")
        val end = text.indexOf("\\newcommand{\\after}")
        val ranges = listOf(EngineSourceRange(start, end))
        val fileSystem = FakeEngineFileSystem()
        fileSystem.files["/tex/source.tex"] = text
        val scanner = EngineDefinitionScanner(fileSystem)

        assertEquals(
            listOf("outside", "inside", "after"),
            scanner.scanText(text, "/tex/context.tex").map { definition -> definition.name },
        )
        assertEquals(
            listOf("inside"),
            scanner.scanText(text, "/tex/context.tex", ranges).map { definition -> definition.name },
        )
        assertEquals(
            listOf("inside"),
            scanner.scan("/tex/source.tex", ranges).map { definition -> definition.name },
        )
        assertEquals(
            "/tex/context.tex",
            scanner.scanText(text, "/tex/context.tex").first().path,
        )
    }

    @Test
    fun `ConTeXt definitions and generated commands are discovered`() {
        val fileSystem = FakeEngineFileSystem()
        fileSystem.files["/tex/preloaded.mkxl"] =
            """
            \permanent\protected\def\contextdefined{body}
            \aliased\let\contextalias\contextdefined
            \newdimension\contextwidth
            \installcommandhandler \??context {context} \??context
            \definehead[\v!contexthead]
            \defineframed[\v!contextframe]
            \defineframedtext[\v!contexttext]
            \definealternativestyle [\v!contextbold,\v!contextitalic] [\bf] []
            \defineframed[#1]
            """.trimIndent()
        val names =
            EngineDefinitionScanner(fileSystem)
                .scan("/tex/preloaded.mkxl")
                .map { definition -> definition.name }

        assertEquals(
            listOf(
                "contextdefined",
                "contextalias",
                "contextwidth",
                "setupcontext",
                "setupcurrentcontext",
                "contextparameter",
                "contextparameterhash",
                "usecontextstyleandcolor",
                "usecontextstyleparameter",
                "usecontextcolorparameter",
                "definecontext",
                "contexthead",
                "startcontexthead",
                "stopcontexthead",
                "contextframe",
                "contexttext",
                "startcontexttext",
                "stopcontexttext",
                "contextbold",
                "contextitalic",
            ),
            names,
        )
    }

    @Test
    fun `ConTeXt generated handlers and invalid names follow their declaration forms`() {
        val fileSystem = FakeEngineFileSystem()
        fileSystem.files["/tex/preloaded.mkxl"] =
            """
            \installcommandhandler \??simple {simple} \??simple
            \installsimplecommandhandler \??solo {solo} \??solo
            \installdirectcommandhandler \??direct {direct} \??direct
            \installsetuponlycommandhandler \??only {only}
            \installcommandhandler \??document \s!document \??document
            \definehead[\??internal]
            \defineframed[\??internal]
            \defineframedtext[#1]
            \definealternativestyle [plain,#1] [\bf] []
            """.trimIndent()
        val names =
            EngineDefinitionScanner(fileSystem)
                .scan("/tex/preloaded.mkxl")
                .map { definition -> definition.name }

        assertTrue("setuponly" in names)
        assertTrue("onlyparameter" in names)
        assertTrue("onlyparameterhash" !in names)
        assertTrue("useonlystyleandcolor" !in names)
        assertTrue("defineonly" !in names)
        assertTrue("setupsolo" in names)
        assertTrue("definesolo" !in names)
        assertTrue("setupdirect" in names)
        assertTrue("directparameter" in names)
        assertTrue("directparameterhash" !in names)
        assertTrue("usedirectstyleandcolor" in names)
        assertTrue("definedirect" !in names)
        assertTrue("setupdocument" in names)
        assertTrue("definedocument" in names)
        assertTrue("plain" in names)
        assertTrue("internal" !in names)
    }

    @Test
    fun `a braced declaration name preserves its complete spelling`() {
        val fileSystem = FakeEngineFileSystem()
        fileSystem.files["/tex/source.tex"] = "\\newcommand{\\foo1}{body}\n"

        val definitions = EngineDefinitionScanner(fileSystem).scan("/tex/source.tex")

        assertEquals(listOf("foo1"), definitions.map { definition -> definition.name })
    }

    @Test
    fun `focused lookup returns the same earliest definition as a full scan`() {
        val text =
            """
            \def\visible{first}
            \expandafter   \def\hidden{body}
            \newenvironment{first}{}{}
            \newtheorem{theorem}{Theorem}
            \newcounter{counter}
            \newcommand{\visible}{second}
            """.trimIndent() + "\n"
        val fileSystem = FakeEngineFileSystem()
        fileSystem.files["/tex/source.tex"] = text
        val scanner = EngineDefinitionScanner(fileSystem)
        val all = scanner.scan("/tex/source.tex")

        listOf("visible", "endfirst", "theorem", "c@theorem", "thecounter").forEach { name ->
            assertEquals(
                all.first { definition -> definition.name == name },
                scanner.find("/tex/source.tex", name),
                name,
            )
        }
        assertEquals(all.filter { it.name == "hidden" }, emptyList())
        assertNull(scanner.find("/tex/source.tex", "hidden"))
        assertNull(scanner.find("/tex/source.tex", "missing"))
        assertEquals(
            all.first { definition -> definition.name == "visible" },
            scanner.findText(text, "/tex/source.tex", "visible"),
        )
    }

    @Test
    fun `scanned source indexes persist and reconstruct definitions`() {
        val fileSystem = FakeEngineFileSystem()
        fileSystem.files["/tex/source.tex"] =
            "\\def\\first{one}\n" +
            "\\newcommand{\\second}{two}\n" +
            "\\newenvironment{third}{}{}\n"
        val cache = FakeEngineProbeCache()
        val first = EngineDefinitionScanner(fileSystem, cache).scan("/tex/source.tex")
        assertEquals(
            listOf("first", "second", "third", "endthird"),
            first.map { definition -> definition.name },
        )
        val indexKey = cache.stores.single { store -> store.key.contains("source-index") }.key
        assertEquals(listOf("/tex/source.tex"), cache.stores.single { store -> store.key == indexKey }.files)

        cache.loads.clear()
        val secondScanner = EngineDefinitionScanner(fileSystem, cache)
        assertEquals(first, secondScanner.scan("/tex/source.tex"))
        assertTrue(cache.loads.any { (key, _) -> key == indexKey })
        assertEquals(
            first.first { definition -> definition.name == "second" },
            secondScanner.find("/tex/source.tex", "second"),
        )
    }

    @Test
    fun `malformed source indexes are rejected and repaired`() {
        val fileSystem = FakeEngineFileSystem()
        fileSystem.files["/tex/source.tex"] = "\\def\\first{one}\n\\newcommand{\\second}{two}\n"
        val cache = FakeEngineProbeCache()
        val scanner = EngineDefinitionScanner(fileSystem, cache)
        val expected = scanner.scan("/tex/source.tex")
        val indexKey = cache.stores.single { store -> store.key.contains("source-index") }.key
        val malformedValues =
            listOf(
                "malformed",
                "0",
                encodeEngineProbeValues(listOf("first", "0")),
                encodeEngineProbeValues(listOf("first", "not-a-number", "0", "0")),
                encodeEngineProbeValues(listOf("first", "-1", "0", "0")),
                encodeEngineProbeValues(listOf("first", "1", "0", "0")),
                encodeEngineProbeValues(listOf("first", "3", "3", "0")),
                encodeEngineProbeValues(listOf(" ", "0", "0", "0")),
                encodeEngineProbeValues(listOf("first", "0", "0", "invalid")),
                "x".repeat(SOURCE_INDEX_MAX_CHARS + 1),
            )

        malformedValues.forEach { malformed ->
            cache.facts[indexKey] =
                RecordedProbeFact(
                    value = malformed,
                    files = listOf("/tex/source.tex"),
                    environment = emptyMap(),
                )
            val storesBefore = cache.stores.size
            val repaired = EngineDefinitionScanner(fileSystem, cache).scan("/tex/source.tex")

            assertEquals(expected, repaired)
            assertEquals(storesBefore + 1, cache.stores.count { store -> store.key == indexKey })
            assertNotEquals(malformed, cache.facts[indexKey]?.value)
        }
    }

    @Test
    fun `oversized source indexes are not persisted`() {
        val fileSystem = FakeEngineFileSystem()
        val definitionCount = 4_500
        fileSystem.files["/tex/large.tex"] =
            buildString {
                repeat(definitionCount) { index ->
                    val suffix =
                        index
                            .toString()
                            .map { digit -> ('a'.code + (digit - '0')).toChar() }
                            .joinToString("")
                    append("\\def\\")
                    append("a".repeat(60))
                    append(suffix)
                    append("{value}\n")
                }
            }
        val cache = FakeEngineProbeCache()
        val scanner = EngineDefinitionScanner(fileSystem, cache)

        val definitions = scanner.scan("/tex/large.tex")

        assertEquals(definitionCount, definitions.size)
        assertTrue(cache.stores.isEmpty())
        assertEquals(definitions.last(), scanner.find("/tex/large.tex", definitions.last().name))
        assertEquals(definitions.last(), scanner.scan("/tex/large.tex").last())
        assertTrue(cache.stores.isEmpty())
    }

    @Test
    fun `modified or deleted sources invalidate persisted indexes`() {
        val fileSystem = FakeEngineFileSystem()
        fileSystem.files["/tex/source.tex"] = "\\def\\alpha{one}\n"
        val cache = ContentStampedProbeCache(fileSystem)
        val first = EngineDefinitionScanner(fileSystem, cache).scan("/tex/source.tex")

        assertEquals(listOf("alpha"), first.map { definition -> definition.name })
        assertEquals(1, cache.stores)
        assertEquals(first, EngineDefinitionScanner(fileSystem, cache).scan("/tex/source.tex"))
        assertEquals(1, cache.stores)

        fileSystem.files["/tex/source.tex"] = "\\def\\beta{two}\n\\def\\gamma{three}\n"
        val modified = EngineDefinitionScanner(fileSystem, cache).scan("/tex/source.tex")

        assertEquals(listOf("beta", "gamma"), modified.map { definition -> definition.name })
        assertEquals(2, cache.stores)
        assertNull(EngineDefinitionScanner(fileSystem, cache).find("/tex/source.tex", "alpha"))
        assertEquals("beta", EngineDefinitionScanner(fileSystem, cache).find("/tex/source.tex", "beta")?.name)

        fileSystem.files.remove("/tex/source.tex")
        assertTrue(EngineDefinitionScanner(fileSystem, cache).scan("/tex/source.tex").isEmpty())
        assertNull(EngineDefinitionScanner(fileSystem, cache).find("/tex/source.tex", "beta"))
        assertEquals(2, cache.stores)
    }

    @Test
    fun `verbatim end markers permit whitespace before the brace`() {
        val fileSystem = FakeEngineFileSystem()
        fileSystem.files["/tex/source.tex"] =
            "\\begin{verbatim}\n" +
            "\\newcommand{\\inside}{value}\n" +
            "\\end \t{verbatim}\n" +
            "\\newcommand{\\after}{value}\n"

        val names =
            EngineDefinitionScanner(fileSystem)
                .scan("/tex/source.tex")
                .map { definition -> definition.name }

        assertFalse("inside" in names)
        assertTrue("after" in names)
    }
}

private class ContentStampedProbeCache(
    private val fileSystem: FakeEngineFileSystem,
) : EngineProbeCache {
    private val facts = mutableMapOf<String, Pair<String, Map<String, String?>>>()
    var stores: Int = 0
        private set

    override fun load(
        key: String,
        environment: Map<String, String>,
    ): String? {
        val fact = facts[key] ?: return null
        val current = fact.second.mapValues { (path, _) -> fileSystem.files[path] }
        return fact.first.takeIf { current == fact.second }
    }

    override fun store(
        key: String,
        value: String,
        files: List<String>,
        environment: Map<String, String>,
    ) {
        stores += 1
        facts[key] = value to files.associateWith { path -> fileSystem.files[path] }
    }
}
