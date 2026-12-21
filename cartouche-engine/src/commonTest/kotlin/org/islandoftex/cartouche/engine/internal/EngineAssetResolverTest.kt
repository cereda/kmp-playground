// SPDX-License-Identifier: BSD-3-Clause
@file:Suppress("LargeClass")

package org.islandoftex.cartouche.engine.internal

import org.islandoftex.cartouche.ComponentKind
import org.islandoftex.cartouche.ControlSequence
import org.islandoftex.cartouche.DocumentClass
import org.islandoftex.cartouche.EnvironmentFileDependency
import org.islandoftex.cartouche.InputDependency
import org.islandoftex.cartouche.InspectionSession
import org.islandoftex.cartouche.ModuleDependency
import org.islandoftex.cartouche.PackageDependency
import org.islandoftex.cartouche.ProcessCommand
import org.islandoftex.cartouche.ProcessResult
import org.islandoftex.cartouche.ProcessRunner
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.QueryKind
import org.islandoftex.cartouche.TeXEngine
import org.islandoftex.cartouche.TeXTarget
import org.islandoftex.cartouche.engine.FakeEngineFileSystem
import org.islandoftex.cartouche.engine.TeXEngineConfiguration
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EngineAssetResolverTest {
    @Test
    fun `a complete LaTeX origin session resolves every asset`() {
        val fileSystem = completeFileSystem()
        val runner = ResolverRunner()
        val resolver =
            EngineAssetResolver(
                runner,
                TeXEngineConfiguration(),
                fileSystem,
            )
        val query = query(QueryKind.ORIGIN)
        val session =
            session(
                target = TeXTarget.LaTeX(),
                documentClass = DocumentClass("article"),
                dependencies = listOf(PackageDependency("amsmath")),
            )

        val resolution = resolver.resolve(session, query)

        assertTrue(resolution.isComplete)
        assertTrue(resolution.missing.isEmpty())
        assertEquals("version /bin/pdftex", resolution.engineVersion)
        assertEquals("version /bin/kpsewhich", resolution.toolVersion)
        assertEquals("/work", resolution.workingDirectory)
        assertEquals(TeXEngine.PDF, resolution.engine)
        assertEquals("/bin/pdftex", resolution.resolvedPaths[EngineAssetRequirement.Engine("pdftex")])
        assertEquals("/bin/kpsewhich", resolution.resolvedPaths[EngineAssetRequirement.Tool("kpsewhich")])
        assertEquals(
            "/formats/pdflatex.fmt",
            resolution.resolvedPaths[
                EngineAssetRequirement.Format("pdflatex", "pdftex"),
            ],
        )
        assertEquals(
            "/tex/article.cls",
            resolution.resolvedPaths[EngineAssetRequirement.DocumentClass("article")],
        )
        assertEquals(
            "/tex/amsmath.sty",
            resolution.resolvedPaths[EngineAssetRequirement.Package("amsmath")],
        )
        assertEquals(
            "/tex/filehook.sty",
            resolution.resolvedPaths[EngineAssetRequirement.SourcePackage("filehook")],
        )
        assertEquals(
            "/tex/latex.ltx",
            resolution.resolvedPaths[EngineAssetRequirement.SourceFile("latex.ltx")],
        )
    }

    @Test
    fun `a complete plain origin session resolves the format source and engine source`() {
        val fileSystem = completeFileSystem()
        val runner = ResolverRunner()
        val resolver = EngineAssetResolver(runner, TeXEngineConfiguration(), fileSystem)
        val session = session(TeXTarget.Plain())

        val resolution = resolver.resolve(session, query(QueryKind.ORIGIN))

        assertTrue(resolution.isComplete)
        assertEquals(
            "/tex/plain.tex",
            resolution.resolvedPaths[EngineAssetRequirement.SourceFile("plain.tex")],
        )
        assertEquals(
            "/tex/pdftex.tex",
            resolution.resolvedPaths[EngineAssetRequirement.OptionalSourceFile("pdftex.tex")],
        )
        assertEquals(
            listOf(
                "TeX engine: pdftex",
                "host tool: kpsewhich",
                "writable working directory: /work",
                "TeX format: pdftex",
                "format source file: plain.tex",
            ),
            resolution.requirements.map { requirement -> requirement.displayName }.take(5),
        )
        assertFalse(
            resolution.requirements.any { requirement ->
                requirement is EngineAssetRequirement.SourcePackage
            },
        )
    }

    @Test
    fun `a plain meaning inventory still omits format source files`() {
        val fileSystem = completeFileSystem()
        val runner = ResolverRunner()
        val resolver = EngineAssetResolver(runner, TeXEngineConfiguration(), fileSystem)

        val resolution = resolver.resolve(session(TeXTarget.Plain()), query(QueryKind.MEANING))

        assertFalse(
            resolution.requirements.any { requirement ->
                requirement is EngineAssetRequirement.SourceFile ||
                    requirement is EngineAssetRequirement.OptionalSourceFile
            },
        )
    }

    @Test
    fun `a complete ConTeXt session resolves modules and environment files without a format`() {
        val fileSystem = FakeEngineFileSystem()
        val runner = ResolverRunner()
        runner.paths["t-mymodule.tex"] = "/tex/t-mymodule.tex"
        runner.paths["myenv.tex"] = "/tex/myenv.tex"
        fileSystem.files["/tex/t-mymodule.tex"] = "module"
        fileSystem.files["/tex/myenv.tex"] = "environment"
        val resolver = EngineAssetResolver(runner, TeXEngineConfiguration(), fileSystem)
        val query = query(QueryKind.MEANING)
        val session =
            session(
                target = TeXTarget.Context(),
                dependencies =
                    listOf(
                        ModuleDependency("mymodule"),
                        EnvironmentFileDependency("myenv"),
                    ),
            )

        val resolution = resolver.resolve(session, query)

        assertTrue(resolution.isComplete)
        assertTrue(resolution.missing.isEmpty())
        assertEquals(TeXEngine.LUAMETATEX, resolution.engine)
        assertEquals(
            "/bin/context",
            resolution.resolvedPaths[EngineAssetRequirement.Engine("context")],
        )
        assertEquals(
            "/tex/t-mymodule.tex",
            resolution.resolvedPaths[EngineAssetRequirement.Module("mymodule")],
        )
        assertEquals(
            "/tex/myenv.tex",
            resolution.resolvedPaths[EngineAssetRequirement.EnvironmentFile("myenv")],
        )
        assertEquals(
            listOf(
                "TeX engine: context",
                "host tool: kpsewhich",
                "writable working directory: /work",
                "ConTeXt module: mymodule",
                "ConTeXt environment file: myenv",
            ),
            resolution.requirements.map { requirement -> requirement.displayName },
        )
        assertFalse(
            runner.commands.any { command ->
                command.arguments.any { argument -> argument.startsWith("--format=fmt") }
            },
        )
    }

    @Test
    fun `ConTeXt module and environment candidates are searched in order`() {
        val fileSystem = FakeEngineFileSystem()
        val runner = ResolverRunner()
        runner.paths["t-mymodule.tex"] = "/tex/t-mymodule.tex"
        runner.paths["myenv.tex"] = "/tex/myenv.tex"
        fileSystem.files["/tex/t-mymodule.tex"] = "module"
        fileSystem.files["/tex/myenv.tex"] = "environment"
        val resolver = EngineAssetResolver(runner, TeXEngineConfiguration(), fileSystem)
        val session =
            session(
                target = TeXTarget.Context(),
                dependencies =
                    listOf(
                        ModuleDependency("mymodule"),
                        EnvironmentFileDependency("myenv"),
                    ),
            )

        resolver.resolve(session, query(QueryKind.MEANING))

        val lookups =
            runner.commands
                .filter { command ->
                    command.executable == "/bin/kpsewhich" &&
                        command.arguments.firstOrNull() == "--format=tex"
                }.map { command -> command.arguments }
        assertEquals(
            listOf(
                listOf("--format=tex", "t-mymodule.mkxl"),
                listOf("--format=tex", "t-mymodule.mkiv"),
                listOf("--format=tex", "t-mymodule.tex"),
                listOf("--format=tex", "myenv"),
                listOf("--format=tex", "myenv.tex"),
            ),
            lookups,
        )
    }

    @Test
    fun `missing ConTeXt assets are named deterministically`() {
        val fileSystem = FakeEngineFileSystem()
        val resolver = EngineAssetResolver(ResolverRunner(), TeXEngineConfiguration(), fileSystem)
        val session =
            session(
                target = TeXTarget.Context(),
                dependencies =
                    listOf(
                        ModuleDependency("missingmodule"),
                        EnvironmentFileDependency("missingenv"),
                    ),
            )

        val resolution = resolver.resolve(session, query(QueryKind.MEANING))

        assertFalse(resolution.isComplete)
        assertEquals(
            listOf(
                "ConTeXt module: missingmodule",
                "ConTeXt environment file: missingenv",
            ),
            resolution.missing.map { requirement -> requirement.displayName },
        )
    }

    @Test
    fun `requirements and missing assets are deterministic`() {
        val fileSystem = FakeEngineFileSystem()
        fileSystem.executables.clear()
        val resolver =
            EngineAssetResolver(
                ResolverRunner(),
                TeXEngineConfiguration(),
                fileSystem,
            )
        val query = query(QueryKind.MEANING)
        val session =
            session(
                target = TeXTarget.LaTeX(),
                documentClass = DocumentClass("missingclass"),
                dependencies = listOf(PackageDependency("missingpackage")),
            )

        val resolution = resolver.resolve(session, query)

        assertEquals(
            listOf(
                "TeX engine: pdftex",
                "host tool: kpsewhich",
                "TeX format: pdflatex",
                "LaTeX document class: missingclass.cls",
                "LaTeX package: missingpackage.sty",
            ),
            resolution.missing.map { it.displayName },
        )
        assertEquals(
            listOf(
                "TeX engine: pdftex",
                "host tool: kpsewhich",
                "writable working directory: /work",
                "TeX format: pdflatex",
                "LaTeX document class: missingclass.cls",
                "LaTeX package: missingpackage.sty",
            ),
            resolution.requirements.map { it.displayName },
        )
    }

    @Test
    fun `an unavailable working directory is reported before tex assets`() {
        val fileSystem = completeFileSystem()
        fileSystem.directories.remove("/missing")
        val resolver =
            EngineAssetResolver(
                ResolverRunner(),
                TeXEngineConfiguration(workingDirectory = "/missing"),
                fileSystem,
            )
        val query = query(QueryKind.MEANING)
        val resolution = resolver.resolve(session(TeXTarget.LaTeX()), query)

        assertEquals("/missing", resolution.workingDirectory)
        assertEquals(
            listOf("writable working directory: /missing"),
            resolution.missing.map { it.displayName },
        )
    }

    @Test
    fun `a session temporary directory is separate from the configured working directory`() {
        val fileSystem = completeFileSystem()
        fileSystem.directories += "/configured"
        fileSystem.directories += "/temporary"
        val resolver =
            EngineAssetResolver(
                ResolverRunner(),
                TeXEngineConfiguration(workingDirectory = "/configured"),
                fileSystem,
            )
        val query = query(QueryKind.MEANING)

        val resolution =
            resolver.resolve(
                session(TeXTarget.LaTeX(), temporaryDirectory = "/temporary"),
                query,
            )

        assertEquals("/configured", resolution.workingDirectory)
        assertEquals("/temporary", resolution.documentDirectory)
    }

    @Test
    fun `an unavailable tool makes every kpathsea asset unavailable`() {
        val fileSystem = completeFileSystem()
        fileSystem.executables.remove("kpsewhich")
        val resolver =
            EngineAssetResolver(
                ResolverRunner(),
                TeXEngineConfiguration(),
                fileSystem,
            )
        val query = query(QueryKind.MEANING)
        val resolution = resolver.resolve(session(TeXTarget.LaTeX()), query)

        assertContains(resolution.missing.map { it.displayName }, "host tool: kpsewhich")
        assertContains(resolution.missing.map { it.displayName }, "TeX format: pdflatex")
        assertContains(resolution.missing.map { it.displayName }, "LaTeX document class: article.cls")
    }

    @Test
    fun `failed version probes make the corresponding executable unavailable`() {
        val fileSystem = completeFileSystem()
        val runner = ResolverRunner()
        runner.versionFailures += "/bin/pdftex"
        runner.versionFailures += "/bin/kpsewhich"
        val resolver = EngineAssetResolver(runner, TeXEngineConfiguration(), fileSystem)
        val query = query(QueryKind.MEANING)
        val resolution = resolver.resolve(session(TeXTarget.LaTeX()), query)

        assertContains(resolution.missing.map { it.displayName }, "TeX engine: pdftex")
        assertContains(resolution.missing.map { it.displayName }, "host tool: kpsewhich")
        assertNull(resolution.engineVersion)
        assertNull(resolution.toolVersion)
    }

    @Test
    fun `plain input names may omit the TeX extension`() {
        val fileSystem = completeFileSystem()
        val runner = ResolverRunner()
        runner.paths["answers.tex"] = "/tex/answers.tex"
        fileSystem.files["/tex/answers.tex"] = "answers"
        val resolver = EngineAssetResolver(runner, TeXEngineConfiguration(), fileSystem)
        val query = query(QueryKind.MEANING)
        val session =
            session(
                target = TeXTarget.Plain(),
                dependencies = listOf(InputDependency("answers")),
            )

        val resolution = resolver.resolve(session, query)

        assertEquals(
            "/tex/answers.tex",
            resolution.resolvedPaths[EngineAssetRequirement.Input("answers")],
        )
    }

    @Test
    fun `a relative extensionless input is normalized before it is read`() {
        val fileSystem = completeFileSystem()
        val runner = ResolverRunner()
        runner.paths["answers.tex"] = "./answers.tex"
        fileSystem.files["/work/answers.tex"] = "answers"
        val resolver = EngineAssetResolver(runner, TeXEngineConfiguration(), fileSystem)
        val query = query(QueryKind.MEANING)
        val session =
            session(
                target = TeXTarget.Plain(),
                dependencies = listOf(InputDependency("answers")),
            )

        val resolution = resolver.resolve(session, query)

        assertEquals(
            "/work/answers.tex",
            resolution.resolvedPaths[EngineAssetRequirement.Input("answers")],
        )
    }

    @Test
    fun `a TeX input extension is not searched twice`() {
        val fileSystem = completeFileSystem()
        val runner = ResolverRunner()
        runner.paths["answers.tex"] = "/tex/answers.tex"
        fileSystem.files["/tex/answers.tex"] = "answers"
        val resolver = EngineAssetResolver(runner, TeXEngineConfiguration(), fileSystem)
        val query = query(QueryKind.MEANING)
        val session =
            session(
                target = TeXTarget.Plain(),
                dependencies = listOf(InputDependency("answers.tex")),
            )

        val resolution = resolver.resolve(session, query)

        assertEquals(
            "/tex/answers.tex",
            resolution.resolvedPaths[EngineAssetRequirement.Input("answers.tex")],
        )
        assertFalse(runner.commands.any { command -> "answers.tex.tex" in command.arguments })
    }

    @Test
    fun `an input name with an extension is resolved verbatim`() {
        val fileSystem = completeFileSystem()
        val runner = ResolverRunner()
        runner.paths["answers.custom"] = "/tex/answers.custom"
        fileSystem.files["/tex/answers.custom"] = "answers"
        val resolver = EngineAssetResolver(runner, TeXEngineConfiguration(), fileSystem)
        val query = query(QueryKind.MEANING)
        val session =
            session(
                target = TeXTarget.Plain(),
                dependencies = listOf(InputDependency("answers.custom")),
            )

        val resolution = resolver.resolve(session, query)

        assertEquals(
            "/tex/answers.custom",
            resolution.resolvedPaths[EngineAssetRequirement.Input("answers.custom")],
        )
    }

    @Test
    fun `relative tool output is resolved against the working directory`() {
        val fileSystem = completeFileSystem()
        val runner = ResolverRunner()
        runner.paths["article.cls"] = "tex/article.cls"
        fileSystem.files["/work/tex/article.cls"] = "class"
        val resolver = EngineAssetResolver(runner, TeXEngineConfiguration(), fileSystem)
        val query = query(QueryKind.MEANING)
        val session =
            session(
                target = TeXTarget.LaTeX(),
                documentClass = DocumentClass("article"),
            )

        val resolution = resolver.resolve(session, query)

        assertEquals(
            "/work/tex/article.cls",
            resolution.resolvedPaths[EngineAssetRequirement.DocumentClass("article")],
        )
    }

    @Test
    fun `a Windows absolute tool output remains absolute`() {
        val fileSystem = completeFileSystem()
        val runner = ResolverRunner()
        runner.paths["article.cls"] = "C:\\tex\\article.cls"
        fileSystem.files["C:\\tex\\article.cls"] = "class"
        val resolver = EngineAssetResolver(runner, TeXEngineConfiguration(), fileSystem)
        val query = query(QueryKind.MEANING)
        val session =
            session(
                target = TeXTarget.LaTeX(),
                documentClass = DocumentClass("article"),
            )

        val resolution = resolver.resolve(session, query)

        assertEquals(
            "C:\\tex\\article.cls",
            resolution.resolvedPaths[EngineAssetRequirement.DocumentClass("article")],
        )
    }

    @Test
    fun `the format search uses the format's producing engine`() {
        val fileSystem = completeFileSystem()
        val runner = ResolverRunner()
        runner.paths["dvilualatex"] = "/formats/dvilualatex.fmt"
        fileSystem.files["/formats/dvilualatex.fmt"] = "format"
        val resolver = EngineAssetResolver(runner, TeXEngineConfiguration(), fileSystem)
        val query = query(QueryKind.MEANING)
        val resolution =
            resolver.resolve(
                session(TeXTarget.LaTeX(TeXEngine.LUA)),
                query,
            )

        assertEquals(
            "/formats/dvilualatex.fmt",
            resolution.resolvedPaths[
                EngineAssetRequirement.Format("dvilualatex", "luatex"),
            ],
        )
        val formatCommand =
            runner.commands.first {
                it.arguments.contains("dvilualatex") &&
                    it.arguments.any { argument -> argument.startsWith("-engine=") }
            }
        assertEquals(
            listOf("-engine=luatex", "--format=fmt", "dvilualatex"),
            formatCommand.arguments,
        )
    }

    @Test
    fun `a development format uses the stable LaTeX source file`() {
        val fileSystem = completeFileSystem()
        val runner = ResolverRunner()
        runner.paths["pdflatex-dev"] = "/formats/pdflatex-dev.fmt"
        fileSystem.files["/formats/pdflatex-dev.fmt"] = "format"
        val resolver = EngineAssetResolver(runner, TeXEngineConfiguration(), fileSystem)
        val query = query(QueryKind.ORIGIN)
        val resolution =
            resolver.resolve(
                session(TeXTarget.LaTeX(development = true)),
                query,
            )

        assertEquals(
            "/tex/latex.ltx",
            resolution.resolvedPaths[EngineAssetRequirement.SourceFile("latex.ltx")],
        )
    }

    @Test
    fun `engine version and tool availability can be probed independently`() {
        val fileSystem = completeFileSystem()
        val runner = ResolverRunner()
        val resolver = EngineAssetResolver(runner, TeXEngineConfiguration(), fileSystem)

        assertEquals("version /bin/pdftex", resolver.engineVersion(TeXEngine.PDF))
        assertTrue(resolver.isToolAvailable())

        runner.versionFailures += "/bin/pdftex"
        runner.versionFailures += "/bin/kpsewhich"
        assertEquals("version /bin/pdftex", resolver.engineVersion(TeXEngine.PDF))
        assertTrue(resolver.isToolAvailable())

        val fresh = EngineAssetResolver(runner, TeXEngineConfiguration(), fileSystem)
        assertNull(fresh.engineVersion(TeXEngine.PDF))
        assertFalse(fresh.isToolAvailable())
    }

    @Test
    fun `version probes are memoized once per executable and directory`() {
        val fileSystem = completeFileSystem()
        val runner = ResolverRunner()
        val resolver = EngineAssetResolver(runner, TeXEngineConfiguration(), fileSystem)
        val session = session(TeXTarget.LaTeX(), DocumentClass("article"))

        resolver.resolve(session, query(QueryKind.MEANING))
        resolver.resolve(session, query(QueryKind.MEANING))
        resolver.engineVersion(TeXEngine.PDF)
        resolver.isToolAvailable()

        assertEquals(
            2,
            runner.commands.count { command -> command.arguments == listOf("--version") },
        )
    }

    @Test
    fun `asset resolution is reused across control sequences in one session`() {
        val fileSystem = completeFileSystem()
        val runner = ResolverRunner()
        val resolver = EngineAssetResolver(runner, TeXEngineConfiguration(), fileSystem)
        val session =
            session(
                TeXTarget.LaTeX(),
                DocumentClass("article"),
                dependencies = listOf(PackageDependency("amsmath")),
            )

        val first = resolver.resolve(session, Query.Meaning(ControlSequence("section")))
        val commandsAfterFirst = runner.commands.size
        val second = resolver.resolve(session, Query.Meaning(ControlSequence("chapter")))

        assertEquals(first, second)
        assertEquals(commandsAfterFirst, runner.commands.size)
    }

    @Test
    fun `failed version probes are memoized as unavailable`() {
        val fileSystem = completeFileSystem()
        val runner = ResolverRunner()
        runner.versionFailures += "/bin/pdftex"
        val resolver = EngineAssetResolver(runner, TeXEngineConfiguration(), fileSystem)

        assertNull(resolver.engineVersion(TeXEngine.PDF))
        assertNull(resolver.engineVersion(TeXEngine.PDF))
        assertEquals(1, runner.commands.count { command -> command.arguments == listOf("--version") })
    }

    @Test
    fun `LaTeX file requirements share one kpsewhich batch and preserve missing entries`() {
        val fileSystem = completeFileSystem()
        val runner = ResolverRunner()
        val resolver = EngineAssetResolver(runner, TeXEngineConfiguration(), fileSystem)
        val session =
            session(
                TeXTarget.LaTeX(),
                DocumentClass("missingclass"),
                dependencies = listOf(PackageDependency("amsmath")),
            )

        val resolution = resolver.resolve(session, query(QueryKind.MEANING))

        assertFalse(resolution.isComplete)
        assertEquals(
            "/tex/amsmath.sty",
            resolution.resolvedPaths[EngineAssetRequirement.Package("amsmath")],
        )
        assertEquals(
            listOf("LaTeX document class: missingclass.cls"),
            resolution.missing.map { requirement -> requirement.displayName },
        )
        val batches =
            runner.commands.filter { command ->
                command.executable == "/bin/kpsewhich" &&
                    command.arguments.firstOrNull() == "--format=tex" &&
                    "--" in command.arguments
            }
        assertEquals(1, batches.size)
        assertEquals(
            listOf("--format=tex", "--", "missingclass.cls", "amsmath.sty"),
            batches.single().arguments,
        )
    }

    @Test
    fun `legacy kpsewhich batch output falls back to per-file lookups`() {
        val fileSystem = completeFileSystem()
        val runner =
            ResolverRunner().apply {
                blanksForMissing = false
            }
        val resolver = EngineAssetResolver(runner, TeXEngineConfiguration(), fileSystem)
        val session =
            session(
                TeXTarget.LaTeX(),
                DocumentClass("missingclass"),
                dependencies = listOf(PackageDependency("amsmath")),
            )

        val resolution = resolver.resolve(session, query(QueryKind.MEANING))

        assertFalse(resolution.isComplete)
        assertEquals(
            "/tex/amsmath.sty",
            resolution.resolvedPaths[EngineAssetRequirement.Package("amsmath")],
        )
        assertEquals(
            listOf("LaTeX document class: missingclass.cls"),
            resolution.missing.map { requirement -> requirement.displayName },
        )
        val individual =
            runner.commands
                .filter { command ->
                    command.executable == "/bin/kpsewhich" &&
                        command.arguments.firstOrNull() == "--format=tex" &&
                        "--" !in command.arguments
                }.map { command -> command.arguments }
        assertTrue(listOf("--format=tex", "missingclass.cls") in individual)
        assertTrue(listOf("--format=tex", "amsmath.sty") in individual)
    }

    @Test
    fun `kpathsea lookups are shared across distinct sessions`() {
        val fileSystem = completeFileSystem()
        fileSystem.files["/tex/book.cls"] = "class"
        val runner = ResolverRunner()
        runner.paths["book.cls"] = "/tex/book.cls"
        val resolver = EngineAssetResolver(runner, TeXEngineConfiguration(), fileSystem)

        resolver.resolve(
            session(
                TeXTarget.LaTeX(),
                DocumentClass("article"),
                dependencies = listOf(PackageDependency("amsmath")),
            ),
            query(QueryKind.MEANING),
        )
        resolver.resolve(
            session(
                TeXTarget.LaTeX(),
                DocumentClass("book"),
                dependencies = listOf(PackageDependency("amsmath")),
            ),
            query(QueryKind.MEANING),
        )

        assertEquals(
            1,
            runner.commands.count { command ->
                command.executable == "/bin/kpsewhich" &&
                    command.arguments.firstOrNull() == "--format=tex" &&
                    "amsmath.sty" in command.arguments
            },
        )
        assertEquals(2, runner.commands.count { command -> command.arguments == listOf("--version") })
    }

    @Test
    fun `different query kinds share probes and kpathsea lookups`() {
        val fileSystem = completeFileSystem()
        val runner = ResolverRunner()
        val resolver = EngineAssetResolver(runner, TeXEngineConfiguration(), fileSystem)
        val session =
            session(
                TeXTarget.LaTeX(),
                DocumentClass("article"),
                dependencies = listOf(PackageDependency("amsmath")),
            )

        resolver.resolve(session, query(QueryKind.MEANING))
        val commandsAfterMeaning = runner.commands.size
        val origin = resolver.resolve(session, query(QueryKind.ORIGIN))

        assertTrue(origin.isComplete)
        assertTrue(runner.commands.size > commandsAfterMeaning)
        assertEquals(
            2,
            runner.commands.count { command -> command.arguments == listOf("--version") },
        )
        assertEquals(
            1,
            runner.commands.count { command ->
                command.executable == "/bin/kpsewhich" &&
                    command.arguments.any { argument -> argument.startsWith("--format=fmt") }
            },
        )
    }

    @Test
    fun `different sessions still resolve their own requirements`() {
        val fileSystem = completeFileSystem()
        fileSystem.files["/tex/book.cls"] = "class"
        val runner = ResolverRunner()
        runner.paths["book.cls"] = "/tex/book.cls"
        val resolver = EngineAssetResolver(runner, TeXEngineConfiguration(), fileSystem)

        val article =
            resolver.resolve(
                session(TeXTarget.LaTeX(), DocumentClass("article")),
                query(QueryKind.MEANING),
            )
        val firstCount = runner.commands.size
        val articleAgain =
            resolver.resolve(
                session(TeXTarget.LaTeX(), DocumentClass("article")),
                query(QueryKind.MEANING),
            )
        val book =
            resolver.resolve(
                session(TeXTarget.LaTeX(), DocumentClass("book")),
                query(QueryKind.MEANING),
            )

        assertTrue(article.isComplete)
        assertEquals(article, articleAgain)
        assertEquals(firstCount, runner.commands.size - 1)
        assertTrue(book.isComplete)
        assertFalse(article == book)
    }

    @Test
    fun `component metadata resolution keys include component identity`() {
        val fileSystem = completeFileSystem()
        val runner = ResolverRunner()
        runner.paths["amsmath.sty"] = "/tex/amsmath.sty"
        runner.paths["article.cls"] = "/tex/article.cls"
        val resolver = EngineAssetResolver(runner, TeXEngineConfiguration(), fileSystem)
        val session = session(TeXTarget.LaTeX())

        val packageResolution =
            resolver.resolve(
                session,
                Query.ComponentMetadata("amsmath", ComponentKind.PACKAGE),
            )
        val classResolution =
            resolver.resolve(
                session,
                Query.ComponentMetadata("article", ComponentKind.CLASS),
            )
        val repeatedPackage =
            resolver.resolve(
                session,
                Query.ComponentMetadata("amsmath", ComponentKind.PACKAGE),
            )

        assertTrue(packageResolution.isComplete)
        assertTrue(classResolution.isComplete)
        assertEquals(packageResolution, repeatedPackage)
        val packageRequirement =
            EngineAssetRequirement.ComponentFile(
                "amsmath",
                ComponentKind.PACKAGE,
            )
        assertTrue(packageRequirement in packageResolution.resolvedPaths)
    }

    @Test
    fun `every requirement has a deterministic diagnostic name`() {
        assertEquals(
            "plain-TeX input: answers.tex",
            EngineAssetRequirement.Input("answers.tex").displayName,
        )
        assertEquals(
            "source-location package: filehook.sty",
            EngineAssetRequirement.SourcePackage("filehook").displayName,
        )
        assertEquals(
            "format source file: latex.ltx",
            EngineAssetRequirement.SourceFile("latex.ltx").displayName,
        )
        assertEquals(
            "ConTeXt module: mymodule",
            EngineAssetRequirement.Module("mymodule").displayName,
        )
        assertEquals(
            "ConTeXt environment file: myenv",
            EngineAssetRequirement.EnvironmentFile("myenv").displayName,
        )
        assertEquals(
            "ConTeXt product: myproduct",
            EngineAssetRequirement.Product("myproduct").displayName,
        )
        assertEquals(
            "ConTeXt component: mycomponent",
            EngineAssetRequirement.Component("mycomponent").displayName,
        )
        assertEquals(
            "LaTeX package: example.sty",
            EngineAssetRequirement.ComponentFile("example", ComponentKind.PACKAGE).displayName,
        )
        assertEquals(
            "LaTeX document class: example.cls",
            EngineAssetRequirement.ComponentFile("example", ComponentKind.CLASS).displayName,
        )
        assertEquals(
            "ConTeXt product: myproduct",
            EngineAssetRequirement.ComponentFile("myproduct", ComponentKind.PRODUCT).displayName,
        )
        assertEquals(
            "ConTeXt component: mycomponent",
            EngineAssetRequirement.ComponentFile("mycomponent", ComponentKind.COMPONENT).displayName,
        )
    }

    @Test
    fun `a blank tool answer leaves the asset unresolved`() {
        val fileSystem = completeFileSystem()
        val runner = ResolverRunner()
        runner.paths["article.cls"] = ""
        val resolver = EngineAssetResolver(runner, TeXEngineConfiguration(), fileSystem)
        val query = query(QueryKind.MEANING)
        val session =
            session(
                target = TeXTarget.LaTeX(),
                documentClass = DocumentClass("article"),
            )

        val resolution = resolver.resolve(session, query)

        assertContains(resolution.missing.map { it.displayName }, "LaTeX document class: article.cls")
    }

    @Test
    fun `standalone probes fall back to the current directory`() {
        val fileSystem = completeFileSystem()
        val resolver =
            EngineAssetResolver(
                ResolverRunner(),
                TeXEngineConfiguration(workingDirectory = "/missing"),
                fileSystem,
            )

        assertEquals("version /bin/pdftex", resolver.engineVersion(TeXEngine.PDF))
        assertTrue(resolver.isToolAvailable())
    }

    @Test
    fun `the inventory tool can be unavailable on its own`() {
        val fileSystem = completeFileSystem()
        fileSystem.executables.remove("kpsewhich")
        val resolver = EngineAssetResolver(ResolverRunner(), TeXEngineConfiguration(), fileSystem)

        assertFalse(resolver.isToolAvailable())
    }

    @Test
    fun `an unreadable resolved file is missing`() {
        val fileSystem = completeFileSystem()
        val runner = ResolverRunner()
        runner.paths["article.cls"] = "/tex/unreadable.cls"
        val resolver = EngineAssetResolver(runner, TeXEngineConfiguration(), fileSystem)
        val query = query(QueryKind.MEANING)
        val session =
            session(
                target = TeXTarget.LaTeX(),
                documentClass = DocumentClass("article"),
            )

        val resolution = resolver.resolve(session, query)

        assertContains(resolution.missing.map { it.displayName }, "LaTeX document class: article.cls")
    }

    @Test
    fun `LaTeX sessions without an explicit class resolve article by default`() {
        val resolver =
            EngineAssetResolver(
                ResolverRunner(),
                TeXEngineConfiguration(),
                completeFileSystem(),
            )

        val resolution = resolver.resolve(session(TeXTarget.LaTeX()), query(QueryKind.MEANING))

        assertTrue(EngineAssetRequirement.DocumentClass("article") in resolution.resolvedPaths)
    }

    @Test
    fun `missing optional format sources are omitted from missing assets`() {
        val runner = ResolverRunner()
        runner.paths.remove("pdftex.tex")
        val resolver =
            EngineAssetResolver(
                runner,
                TeXEngineConfiguration(),
                completeFileSystem(),
            )

        val resolution = resolver.resolve(session(TeXTarget.Plain()), Query.DefinitionCatalog())

        assertFalse(EngineAssetRequirement.OptionalSourceFile("pdftex.tex") in resolution.resolvedPaths)
        assertFalse(EngineAssetRequirement.OptionalSourceFile("pdftex.tex") in resolution.missing)
        assertTrue(EngineAssetRequirement.OptionalSourceFile("plain.tex") in resolution.resolvedPaths)
    }

    @Test
    fun `ConTeXt metadata resolves product and component files`() {
        val fileSystem = completeFileSystem()
        fileSystem.files["/tex/myproduct.tex"] = "product"
        fileSystem.files["/tex/mycomponent.tex"] = "component"
        val runner = ResolverRunner()
        runner.paths["myproduct.tex"] = "/tex/myproduct.tex"
        runner.paths["mycomponent.tex"] = "/tex/mycomponent.tex"
        val resolver = EngineAssetResolver(runner, TeXEngineConfiguration(), fileSystem)
        val session = session(TeXTarget.Context())

        val product =
            resolver.resolve(
                session,
                Query.ComponentMetadata("myproduct", ComponentKind.PRODUCT),
            )
        val component =
            resolver.resolve(
                session,
                Query.ComponentMetadata("mycomponent", ComponentKind.COMPONENT),
            )

        assertTrue(
            EngineAssetRequirement.ComponentFile("myproduct", ComponentKind.PRODUCT) in product.resolvedPaths,
        )
        assertTrue(
            EngineAssetRequirement.ComponentFile("mycomponent", ComponentKind.COMPONENT) in component.resolvedPaths,
        )
    }

    private fun completeFileSystem(): FakeEngineFileSystem {
        val fileSystem = FakeEngineFileSystem()
        fileSystem.files["/formats/pdflatex.fmt"] = "format"
        fileSystem.files["/formats/pdftex.fmt"] = "format"
        fileSystem.files["/tex/article.cls"] = "class"
        fileSystem.files["/tex/amsmath.sty"] = "package"
        fileSystem.files["/tex/filehook.sty"] = "package"
        fileSystem.files["/tex/currfile.sty"] = "package"
        fileSystem.files["/tex/latex.ltx"] = "source"
        fileSystem.files["/tex/plain.tex"] = "source"
        fileSystem.files["/tex/pdftex.tex"] = "source"
        return fileSystem
    }

    private fun query(kind: QueryKind): Query<*> {
        val controlSequence = ControlSequence("section")
        return when (kind) {
            QueryKind.MEANING -> Query.Meaning(controlSequence)
            QueryKind.ORIGIN -> Query.Origin(controlSequence)
            else -> error("The test query kind has no asset-resolver variant: $kind")
        }
    }

    private fun session(
        target: TeXTarget,
        documentClass: DocumentClass? = null,
        dependencies: List<org.islandoftex.cartouche.TeXDependency<*>> = emptyList(),
        temporaryDirectory: String? = null,
    ): InspectionSession =
        InspectionSession(
            target = target,
            documentClass = documentClass,
            dependencies = dependencies,
            contexts = emptyList(),
            temporaryDirectory = temporaryDirectory,
        )
}

private class ResolverRunner : ProcessRunner {
    val commands: MutableList<ProcessCommand> = mutableListOf()
    var blanksForMissing: Boolean = true
    val paths: MutableMap<String, String> =
        mutableMapOf(
            "pdflatex" to "/formats/pdflatex.fmt",
            "pdftex" to "/formats/pdftex.fmt",
            "dvilualatex" to "/formats/dvilualatex.fmt",
            "luatex" to "/formats/luatex.fmt",
            "xelatex" to "/formats/xelatex.fmt",
            "xetex" to "/formats/xetex.fmt",
            "article.cls" to "/tex/article.cls",
            "amsmath.sty" to "/tex/amsmath.sty",
            "filehook.sty" to "/tex/filehook.sty",
            "currfile.sty" to "/tex/currfile.sty",
            "latex.ltx" to "/tex/latex.ltx",
            "plain.tex" to "/tex/plain.tex",
            "pdftex.tex" to "/tex/pdftex.tex",
        )
    val versionFailures: MutableSet<String> = mutableSetOf()

    override fun run(command: ProcessCommand): ProcessResult {
        commands += command
        val executable = command.executable.orEmpty()
        if (command.arguments == listOf("--version")) {
            return if (executable in versionFailures) {
                ProcessResult(1, "", "version failed")
            } else {
                ProcessResult(0, "version $executable", "")
            }
        }
        val separator = command.arguments.indexOf("--")
        val requested =
            if (separator >= 0) {
                command.arguments.drop(separator + 1)
            } else {
                listOf(command.arguments.last())
            }
        val answers = requested.map { name -> paths[name] }
        val output =
            if (blanksForMissing) {
                answers.joinToString("\n") { path -> path.orEmpty() }
            } else {
                answers.filterNotNull().joinToString("\n")
            }
        return if (answers.all { path -> path != null }) {
            ProcessResult(0, output, "")
        } else {
            ProcessResult(1, output, "not found")
        }
    }
}
