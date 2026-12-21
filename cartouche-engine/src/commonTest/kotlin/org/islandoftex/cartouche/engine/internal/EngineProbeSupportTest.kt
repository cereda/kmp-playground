// SPDX-License-Identifier: BSD-3-Clause
@file:Suppress("LargeClass")

package org.islandoftex.cartouche.engine.internal

import org.islandoftex.cartouche.ControlSequence
import org.islandoftex.cartouche.DocumentClass
import org.islandoftex.cartouche.InspectionSession
import org.islandoftex.cartouche.PackageDependency
import org.islandoftex.cartouche.ProcessCommand
import org.islandoftex.cartouche.ProcessResult
import org.islandoftex.cartouche.ProcessRunner
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.TeXEngine
import org.islandoftex.cartouche.TeXTarget
import org.islandoftex.cartouche.engine.FakeEngineFileSystem
import org.islandoftex.cartouche.engine.FakeEngineProbeCache
import org.islandoftex.cartouche.engine.FakeEngineRunner
import org.islandoftex.cartouche.engine.RecordedProbeFact
import org.islandoftex.cartouche.engine.TeXEngineConfiguration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EngineProbeSupportTest {
    @Test
    fun `probe keys and encoded value lists are unambiguous`() {
        assertTrue(engineProbeKey("a|b", "c") != engineProbeKey("a", "b|c"))
        assertTrue(engineProbeKey("a", "bc") != engineProbeKey("ab", "c"))

        listOf(
            emptyList(),
            listOf(""),
            listOf("a|1:b", "c:2|d", "plain"),
        ).forEach { values ->
            assertEquals(values, decodeEngineProbeValues(encodeEngineProbeValues(values)))
        }
    }

    @Test
    fun `bounded encoding rejects oversized lists`() {
        val values = listOf("alpha", "beta", "gamma")
        val encoded = encodeEngineProbeValues(values)

        assertEquals(encoded, encodeEngineProbeValues(values, encoded.length))
        assertNull(encodeEngineProbeValues(values, encoded.length - 1))
        assertNull(encodeEngineProbeValues(values, 0))
    }

    @Test
    fun `kpsewhich output parsing handles blank lines and legacy output`() {
        assertEquals(emptyList<String>(), kpsewhichOutputLines(""))
        assertEquals(listOf("path"), kpsewhichOutputLines("path"))
        assertEquals(listOf("path"), kpsewhichOutputLines("path\r\n"))
        assertEquals(listOf("first", "", "last"), kpsewhichOutputLines("first\n\nlast\n"))

        val requested = listOf("a.cls", "b.sty")
        assertEquals(
            listOf("a.cls", "b.sty"),
            mapKpsewhichBatchAnswers(requested, "a.cls\nb.sty\n", 0),
        )
        assertNull(mapKpsewhichBatchAnswers(requested, "a.cls\n", 0))
        assertNull(mapKpsewhichBatchAnswers(requested, "\nb.sty\n", 0))
        assertEquals(
            listOf(null, "b.sty"),
            mapKpsewhichBatchAnswers(requested, "\nb.sty\n", 1),
        )
        assertEquals(
            listOf("a.cls", null),
            mapKpsewhichBatchAnswers(requested, "a.cls\n", 1),
        )
        assertNull(mapKpsewhichBatchAnswers(requested, "b.sty\n", 1))
        assertNull(mapKpsewhichBatchAnswers(requested, "\nb.sty\nextra\n", 1))
        assertNull(mapKpsewhichBatchAnswers(requested, "", 1))
    }

    @Test
    fun `malformed encoded values are rejected without throwing`() {
        listOf(
            "",
            "|",
            "x|1:a",
            "-1|",
            "1|1:a|",
            "1|x:a",
            "1|-1:a",
            "1|5:a",
            "1|2147483647:a",
            "1|1:ab",
            "1|:a",
            "1|",
            "0|",
            "2|1:a",
            "2|1:a1:b",
            "2|1:aX1:b",
        ).forEach { encoded ->
            assertNull(decodeEngineProbeValues(encoded), encoded)
        }
    }

    @Test
    fun `probe environment keeps only relevant host values`() {
        val fileSystem = FakeEngineFileSystem()
        fileSystem.environment["PATH"] = "/bin"
        fileSystem.environment["TEXINPUTS"] = "/tex//"
        fileSystem.environment["SECRET_TOKEN"] = "hidden"

        assertEquals(
            mapOf("PATH" to "/bin", "TEXINPUTS" to "/tex//"),
            fileSystem.probeEnvironment(),
        )
    }

    @Test
    fun `probe lookup treats cache failures and blanks as misses`() {
        val fileSystem = FakeEngineFileSystem()
        fileSystem.environment["PATH"] = "/bin"
        val cache = FakeEngineProbeCache()
        val lookup = EngineProbeLookup(cache, fileSystem)

        assertNull(lookup.load("missing"))
        lookup.store("key", "value", listOf("/bin/tool"))
        assertEquals(
            listOf("/bin/tool"),
            cache.stores.single().files,
        )
        assertEquals(
            mapOf("PATH" to "/bin"),
            cache.stores.single().environment,
        )
        lookup.store(" ", "value", emptyList())
        lookup.store("key", " ", emptyList())
        assertEquals(1, cache.stores.size)

        cache.facts["blank"] =
            RecordedProbeFact(
                value = " ",
                files = emptyList(),
                environment = mapOf("PATH" to "/bin"),
            )
        assertNull(lookup.load("blank"))

        cache.failLoads = true
        cache.failStores = true
        assertNull(lookup.load("missing"))
        lookup.store("key2", "value", emptyList())
        assertEquals(2, cache.stores.size)

        val disabled = EngineProbeLookup(null, fileSystem)
        assertNull(disabled.load("key"))
        disabled.store("key", "value", emptyList())
    }

    @Test
    fun `cached executable resolution revalidates and caches positives`() {
        val fileSystem = FakeEngineFileSystem()
        val cache = FakeEngineProbeCache()
        val lookup = EngineProbeLookup(cache, fileSystem)
        val key = engineProbeKey("executable", "pdftex", "/work")

        assertEquals(
            "/bin/pdftex",
            resolveCachedExecutable(fileSystem, lookup, "pdftex", "/work"),
        )
        assertEquals(key, cache.stores.single().key)
        assertEquals("/bin/pdftex", cache.stores.single().value)
        assertEquals(listOf("/bin/pdftex"), cache.stores.single().files)

        cache.loads.clear()
        cache.stores.clear()
        assertEquals(
            "/bin/pdftex",
            resolveCachedExecutable(fileSystem, lookup, "pdftex", "/work"),
        )
        assertTrue(cache.loads.any { (loadedKey, _) -> loadedKey == key })
        assertTrue(cache.stores.isEmpty())

        cache.facts[key] =
            RecordedProbeFact(
                value = "/gone/pdftex",
                files = emptyList(),
                environment = emptyMap(),
            )
        assertEquals(
            "/bin/pdftex",
            resolveCachedExecutable(fileSystem, lookup, "pdftex", "/work"),
        )
        assertEquals("/bin/pdftex", cache.stores.single().value)

        cache.stores.clear()
        assertNull(resolveCachedExecutable(fileSystem, lookup, "ghost", "/work"))
        assertTrue(cache.stores.isEmpty())
    }

    @Test
    @Suppress("LongMethod")
    fun `asset resolver caches positive probes and revalidates inputs`() {
        val fileSystem = FakeEngineFileSystem()
        val runner = FakeEngineRunner(fileSystem)
        val cache = FakeEngineProbeCache()
        val configuration = TeXEngineConfiguration()
        val session =
            InspectionSession(
                target = TeXTarget.LaTeX(),
                documentClass = DocumentClass("article"),
                dependencies = listOf(PackageDependency("amsmath")),
            )
        val query = Query.Meaning(ControlSequence("section"))

        val first =
            EngineAssetResolver(runner, configuration, fileSystem, probeCache = cache)
                .resolve(session, query)
        assertTrue(first.isComplete)
        val firstCommandCount = runner.commands.size
        assertTrue(firstCommandCount > 0)
        assertTrue(cache.stores.any { store -> store.key.startsWith(ENGINE_PROBE_KEY_FORMAT) })

        val second =
            EngineAssetResolver(runner, configuration, fileSystem, probeCache = cache)
                .resolve(session, query)
        assertTrue(second.isComplete)
        assertEquals(firstCommandCount, runner.commands.size)
        assertEquals(first, second)

        fileSystem.files.remove("/formats/pdflatex.fmt")
        val beforeReprobe = runner.commands.size
        val reprobed =
            EngineAssetResolver(runner, configuration, fileSystem, probeCache = cache)
                .resolve(session, query)
        assertTrue(reprobed.isComplete)
        assertTrue(runner.commands.size > beforeReprobe)

        fileSystem.environment["PATH"] = "/changed"
        val beforeEnvironmentChange = runner.commands.size
        val changedEnvironment =
            EngineAssetResolver(runner, configuration, fileSystem, probeCache = cache)
                .resolve(session, query)
        assertTrue(changedEnvironment.isComplete)
        assertTrue(runner.commands.size > beforeEnvironmentChange)
        assertTrue(cache.stores.last().environment["PATH"] == "/changed")

        fileSystem.nonExecutableFiles += "/bin/kpsewhich"
        val beforeToolRevalidation = runner.commands.size
        val revalidatedTool =
            EngineAssetResolver(runner, configuration, fileSystem, probeCache = cache)
                .resolve(session, query)
        assertTrue(revalidatedTool.isComplete)
        assertTrue(
            runner.commands
                .drop(beforeToolRevalidation)
                .any { command ->
                    command.executable == "/bin/kpsewhich" &&
                        command.arguments.firstOrNull() == "--format=tex" &&
                        "amsmath.sty" in command.arguments
                },
        )

        fileSystem.executables.remove("pdftex")
        val missingEngine =
            EngineAssetResolver(runner, configuration, fileSystem, probeCache = cache)
                .resolve(session, query)
        assertFalse(missingEngine.isComplete)
        assertTrue(
            missingEngine.missing.any { requirement ->
                requirement == EngineAssetRequirement.Engine("pdftex")
            },
        )
    }

    @Test
    fun `asset resolver revalidates executability and skips negative caching`() {
        val fileSystem = FakeEngineFileSystem()
        val runner = FakeEngineRunner(fileSystem)
        val cache = FakeEngineProbeCache()
        val configuration = TeXEngineConfiguration()
        val session =
            InspectionSession(
                target = TeXTarget.LaTeX(),
                documentClass = DocumentClass("article"),
            )
        val query = Query.Meaning(ControlSequence("section"))

        assertTrue(
            EngineAssetResolver(runner, configuration, fileSystem, probeCache = cache)
                .resolve(session, query)
                .isComplete,
        )
        fileSystem.nonExecutableFiles += "/bin/pdftex"
        val before = runner.commands.size
        val revalidated =
            EngineAssetResolver(runner, configuration, fileSystem, probeCache = cache)
                .resolve(session, query)
        assertTrue(revalidated.isComplete)
        assertTrue(runner.commands.size > before)
        assertTrue(
            runner.commands.drop(before).any { command ->
                command.executable == "/bin/pdftex" && command.arguments == listOf("--version")
            },
        )

        val missingFiles = FakeEngineFileSystem()
        val missingRunner = FakeEngineRunner(missingFiles)
        missingFiles.executables.remove("pdftex")
        val missingCache = FakeEngineProbeCache()
        val unavailable =
            EngineAssetResolver(
                missingRunner,
                configuration,
                missingFiles,
                probeCache = missingCache,
            )
        assertNull(unavailable.engineVersion(TeXEngine.PDF))
        assertTrue(missingCache.facts.isEmpty())

        val failingFiles = FakeEngineFileSystem()
        val failingRunner = FakeEngineRunner(failingFiles)
        failingRunner.versionFailures += "/bin/pdftex"
        val failingCache = FakeEngineProbeCache()
        val failingResolver =
            EngineAssetResolver(
                failingRunner,
                configuration,
                failingFiles,
                probeCache = failingCache,
            )
        assertNull(failingResolver.engineVersion(TeXEngine.PDF))
        assertTrue(
            failingCache.stores.none { store ->
                store.key == engineProbeKey("executable-version", "pdftex", "/work", "/work")
            },
        )
    }

    @Test
    @Suppress("LongMethod")
    fun `executable path and version share one validated probe per executable`() {
        val fileSystem = FakeEngineFileSystem()
        val runner = FakeEngineRunner(fileSystem)
        val cache = FakeEngineProbeCache()
        val resolver =
            EngineAssetResolver(
                runner,
                TeXEngineConfiguration(),
                fileSystem,
                probeCache = cache,
            )
        val session =
            InspectionSession(
                target = TeXTarget.LaTeX(),
                documentClass = DocumentClass("article"),
            )
        val query = Query.Meaning(ControlSequence("section"))

        assertTrue(resolver.resolve(session, query).isComplete)

        val pdfTeXKey = engineProbeKey("executable-version", "pdftex", "/work", "/work")
        val kpseWhichKey = engineProbeKey("executable-version", "kpsewhich", "/work", "/work")
        assertEquals(
            mapOf(
                pdfTeXKey to
                    encodeEngineProbeValues(
                        listOf("/bin/pdftex", "version of /bin/pdftex"),
                    ),
                kpseWhichKey to
                    encodeEngineProbeValues(
                        listOf("/bin/kpsewhich", "version of /bin/kpsewhich"),
                    ),
            ),
            cache.stores
                .filter { store -> store.key == pdfTeXKey || store.key == kpseWhichKey }
                .associate { store -> store.key to store.value },
        )
        assertEquals(
            2,
            cache.stores.count { store -> store.key == pdfTeXKey || store.key == kpseWhichKey },
        )

        cache.stores.clear()
        val warmRunner = FakeEngineRunner(fileSystem)
        val warm =
            EngineAssetResolver(
                warmRunner,
                TeXEngineConfiguration(),
                fileSystem,
                probeCache = cache,
            )
        assertTrue(warm.resolve(session, Query.Meaning(ControlSequence("chapter"))).isComplete)
        assertTrue(cache.stores.isEmpty())
        assertTrue(warmRunner.commands.none { command -> command.arguments == listOf("--version") })

        listOf(
            encodeEngineProbeValues(listOf("/bin/pdftex", "")),
            encodeEngineProbeValues(listOf("", "version of /bin/pdftex")),
            "0",
        ).forEach { malformed ->
            cache.facts[pdfTeXKey] =
                RecordedProbeFact(
                    value = malformed,
                    files = listOf("/bin/pdftex"),
                    environment = emptyMap(),
                )
            val repairedRunner = FakeEngineRunner(fileSystem)
            val repaired =
                EngineAssetResolver(
                    repairedRunner,
                    TeXEngineConfiguration(),
                    fileSystem,
                    probeCache = cache,
                )
            assertTrue(repaired.resolve(session, query).isComplete)
            assertEquals(
                1,
                repairedRunner.commands.count { command ->
                    command.executable == "/bin/pdftex" &&
                        command.arguments == listOf("--version")
                },
            )
            assertEquals(
                encodeEngineProbeValues(listOf("/bin/pdftex", "version of /bin/pdftex")),
                cache.facts[pdfTeXKey]?.value,
            )
        }
    }

    @Test
    fun `batched kpsewhich results are cached individually and reused`() {
        val fileSystem = FakeEngineFileSystem()
        val runner = FakeEngineRunner(fileSystem)
        val cache = FakeEngineProbeCache()
        val session =
            InspectionSession(
                target = TeXTarget.LaTeX(),
                documentClass = DocumentClass("article"),
                dependencies = listOf(PackageDependency("amsmath")),
            )
        val query = Query.Meaning(ControlSequence("section"))

        val first =
            EngineAssetResolver(
                runner,
                TeXEngineConfiguration(),
                fileSystem,
                probeCache = cache,
            )
        assertTrue(first.resolve(session, query).isComplete)
        listOf("article.cls", "amsmath.sty").forEach { fileName ->
            val key =
                engineProbeKey(
                    "kpsewhich",
                    "/bin/kpsewhich",
                    "/work",
                    "--format=tex",
                    fileName,
                )
            assertTrue(cache.facts.containsKey(key), fileName)
        }

        cache.loads.clear()
        val warmRunner = FakeEngineRunner(fileSystem)
        val warm =
            EngineAssetResolver(
                warmRunner,
                TeXEngineConfiguration(),
                fileSystem,
                probeCache = cache,
            )
        assertTrue(warm.resolve(session, query).isComplete)
        assertTrue(warmRunner.commands.isEmpty())
    }

    @Test
    fun `resolver context source lookups reuse the resolved kpsewhich tool probe`() {
        val fileSystem = FakeEngineFileSystem()
        fileSystem.files["/tex/system.tex"] = "system"
        val runner = FakeEngineRunner(fileSystem)
        runner.kpsePaths["system.tex"] = "/tex/system.tex"
        val cache = FakeEngineProbeCache()
        val resolver =
            EngineAssetResolver(
                runner,
                TeXEngineConfiguration(),
                fileSystem,
                probeCache = cache,
            )
        val session = InspectionSession(target = TeXTarget.Context())

        assertTrue(resolver.resolve(session, Query.Origin(ControlSequence("section"))).isComplete)
        val commandsBefore = runner.commands.size
        assertEquals(
            listOf("/tex/system.tex"),
            resolver.resolveContextSourcePaths(listOf("system.tex"), "/work"),
        )
        assertFalse(
            cache.stores.any { store ->
                store.key == engineProbeKey("executable", "kpsewhich", "/work")
            },
        )
        assertFalse(
            runner.commands.drop(commandsBefore).any { command ->
                command.arguments == listOf("--version")
            },
        )
    }

    @Test
    fun `asset resolver tolerates a throwing probe cache`() {
        val fileSystem = FakeEngineFileSystem()
        val runner = FakeEngineRunner(fileSystem)
        val cache = FakeEngineProbeCache(failLoads = true, failStores = true)
        val resolver =
            EngineAssetResolver(
                runner,
                TeXEngineConfiguration(),
                fileSystem,
                probeCache = cache,
            )

        val resolution =
            resolver.resolve(
                InspectionSession(
                    target = TeXTarget.LaTeX(),
                    documentClass = DocumentClass("article"),
                ),
                Query.Meaning(ControlSequence("section")),
            )

        assertTrue(resolution.isComplete)
        assertTrue(cache.loads.isNotEmpty())
        assertTrue(cache.stores.isNotEmpty())
    }

    @Test
    fun `context source resolver caches completed batches and validates paths`() {
        val fileSystem = FakeEngineFileSystem()
        fileSystem.files["/tex/a.tex"] = "a"
        fileSystem.files["/tex/b.tex"] = "b"
        fileSystem.files["/work/local.tex"] = "local"
        val runner = BatchRunner(mapOf("a.tex" to "/tex/a.tex", "b.tex" to "/tex/b.tex"))
        val cache = FakeEngineProbeCache()
        val resolver =
            EngineContextSourceResolver(runner, TeXEngineConfiguration(), fileSystem, cache)
        val inputs = listOf("a.tex", "local.tex", "b.tex")

        assertEquals(
            listOf("/tex/a.tex", "/work/local.tex", "/tex/b.tex"),
            resolver.resolve(inputs, "/work"),
        )
        val batchKey =
            engineProbeKey(
                "kpsewhich-batch",
                "/bin/kpsewhich",
                "/work",
                "--format=tex",
                "--",
                "a.tex",
                "b.tex",
            )
        assertEquals(
            encodeEngineProbeValues(listOf("/tex/a.tex", "/tex/b.tex")),
            cache.facts[batchKey]?.value,
        )
        val commandCount = runner.commands.size

        val secondResolver =
            EngineContextSourceResolver(runner, TeXEngineConfiguration(), fileSystem, cache)
        assertEquals(
            listOf("/tex/a.tex", "/work/local.tex", "/tex/b.tex"),
            secondResolver.resolve(inputs, "/work"),
        )
        assertEquals(commandCount, runner.commands.size)

        fileSystem.files.remove("/tex/b.tex")
        val thirdResolver =
            EngineContextSourceResolver(runner, TeXEngineConfiguration(), fileSystem, cache)
        assertEquals(
            listOf("/tex/a.tex", "/work/local.tex"),
            thirdResolver.resolve(inputs, "/work"),
        )
        assertTrue(runner.commands.size > commandCount)
    }

    @Test
    @Suppress("LongMethod")
    fun `context source resolver rejects malformed cache values and partial batches`() {
        val malformedFiles = FakeEngineFileSystem()
        malformedFiles.files["/tex/a.tex"] = "a"
        val malformedRunner = BatchRunner(mapOf("a.tex" to "/tex/a.tex"))
        val malformedCache = FakeEngineProbeCache()
        val malformedKey =
            engineProbeKey(
                "kpsewhich-batch",
                "/bin/kpsewhich",
                "/work",
                "--format=tex",
                "--",
                "a.tex",
            )
        malformedCache.facts[malformedKey] =
            RecordedProbeFact(
                value = "1|2147483647:a",
                files = emptyList(),
                environment = emptyMap(),
            )
        val malformedResolver =
            EngineContextSourceResolver(
                malformedRunner,
                TeXEngineConfiguration(),
                malformedFiles,
                malformedCache,
            )

        assertEquals(
            listOf("/tex/a.tex"),
            malformedResolver.resolve(listOf("a.tex"), "/work"),
        )
        assertTrue(malformedRunner.commands.isNotEmpty())
        assertEquals(
            encodeEngineProbeValues(listOf("/tex/a.tex")),
            malformedCache.facts[malformedKey]?.value,
        )

        val partialFiles = FakeEngineFileSystem()
        partialFiles.files["/tex/a.tex"] = "a"
        val partialRunner = BatchRunner(mapOf("a.tex" to "/tex/a.tex"))
        val partialCache = FakeEngineProbeCache()
        val partialResolver =
            EngineContextSourceResolver(
                partialRunner,
                TeXEngineConfiguration(),
                partialFiles,
                partialCache,
            )
        val partialKey =
            engineProbeKey(
                "kpsewhich-batch",
                "/bin/kpsewhich",
                "/work",
                "--format=tex",
                "--",
                "a.tex",
                "missing.tex",
            )

        assertEquals(
            listOf("/tex/a.tex"),
            partialResolver.resolve(listOf("a.tex", "missing.tex"), "/work"),
        )
        assertFalse(partialCache.facts.containsKey(partialKey))
    }

    @Test
    fun `context source resolver rejects cached batches with mismatched sizes`() {
        val fileSystem = FakeEngineFileSystem()
        fileSystem.files["/tex/a.tex"] = "a"
        val runner = BatchRunner(mapOf("a.tex" to "/tex/a.tex"))
        val cache = FakeEngineProbeCache()
        val key =
            engineProbeKey(
                "kpsewhich-batch",
                "/bin/kpsewhich",
                "/work",
                "--format=tex",
                "--",
                "a.tex",
            )
        cache.facts[key] =
            RecordedProbeFact(
                value = encodeEngineProbeValues(listOf("/tex/a.tex", "/tex/extra.tex")),
                files = emptyList(),
                environment = emptyMap(),
            )
        val resolver =
            EngineContextSourceResolver(
                runner,
                TeXEngineConfiguration(),
                fileSystem,
                cache,
            )

        assertEquals(listOf("/tex/a.tex"), resolver.resolve(listOf("a.tex"), "/work"))
        assertTrue(runner.commands.isNotEmpty())
        assertEquals(
            encodeEngineProbeValues(listOf("/tex/a.tex")),
            cache.facts[key]?.value,
        )
    }
}

private class BatchRunner(
    private val paths: Map<String, String>,
) : ProcessRunner {
    val commands: MutableList<ProcessCommand> = mutableListOf()

    override fun run(command: ProcessCommand): ProcessResult {
        commands += command
        if (command.arguments == listOf("--version")) {
            return ProcessResult(0, "version ${command.executable.orEmpty()}", "")
        }
        val requested = command.arguments.dropWhile { argument -> argument != "--" }.drop(1)
        val answers = requested.map { name -> paths[name] }
        return ProcessResult(
            exitCode = if (answers.all { path -> path != null }) 0 else 1,
            standardOutput = answers.joinToString("\n") { path -> path.orEmpty() },
            standardError = "",
        )
    }
}
