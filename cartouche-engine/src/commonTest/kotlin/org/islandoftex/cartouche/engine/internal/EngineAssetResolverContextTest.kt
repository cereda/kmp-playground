// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine.internal

import org.islandoftex.cartouche.ComponentDependency
import org.islandoftex.cartouche.ComponentKind
import org.islandoftex.cartouche.ControlSequence
import org.islandoftex.cartouche.EnvironmentFileDependency
import org.islandoftex.cartouche.InspectionSession
import org.islandoftex.cartouche.ModuleDependency
import org.islandoftex.cartouche.ProcessCommand
import org.islandoftex.cartouche.ProcessResult
import org.islandoftex.cartouche.ProcessRunner
import org.islandoftex.cartouche.ProductDependency
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.TeXEngine
import org.islandoftex.cartouche.TeXTarget
import org.islandoftex.cartouche.engine.FakeEngineFileSystem
import org.islandoftex.cartouche.engine.TeXEngineConfiguration
import org.islandoftex.cartouche.engine.TeXEngineExecutables
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class EngineAssetResolverContextTest {
    @Test
    fun `ConTeXt origin inspection needs no LaTeX source packages or format`() {
        val fileSystem = FakeEngineFileSystem()
        val resolver =
            EngineAssetResolver(
                ContextResolverRunner(),
                TeXEngineConfiguration(),
                fileSystem,
            )

        val resolution =
            resolver.resolve(
                InspectionSession(target = TeXTarget.Context()),
                Query.Origin(ControlSequence("section")),
            )

        assertTrue(resolution.isComplete)
        assertEquals(
            listOf(
                "TeX engine: context",
                "host tool: kpsewhich",
                "writable working directory: /work",
            ),
            resolution.requirements.map { requirement -> requirement.displayName },
        )
    }

    @Test
    fun `ConTeXt loaded source paths resolve absolute local and kpsewhich files in order`() {
        val fileSystem = FakeEngineFileSystem()
        val runner = ContextResolverRunner()
        runner.paths["system.tex"] = "/tex/system.tex"
        runner.paths["unreadable.tex"] = "/tex/unreadable.tex"
        fileSystem.files["/tex/absolute.tex"] = "absolute"
        fileSystem.files["/work/local.tex"] = "local"
        fileSystem.files["/tex/system.tex"] = "system"
        val resolver = EngineAssetResolver(runner, TeXEngineConfiguration(), fileSystem)

        val resolved =
            resolver.resolveContextSourcePaths(
                paths =
                    listOf(
                        "/tex/base/../absolute.tex",
                        "local.tex",
                        "system.tex",
                        "unreadable.tex",
                        "missing.tex",
                    ),
                workingDirectory = "/work",
            )

        assertEquals(
            listOf("/tex/absolute.tex", "/work/local.tex", "/tex/system.tex"),
            resolved,
        )
        assertEquals(
            listOf("--format=tex", "--", "system.tex", "unreadable.tex", "missing.tex"),
            runner.commands.single().arguments,
        )
    }

    @Test
    fun `legacy kpsewhich context lookup falls back to individual files`() {
        val fileSystem = FakeEngineFileSystem()
        val runner =
            ContextResolverRunner().apply {
                blanksForMissing = false
            }
        runner.paths["system.tex"] = "/tex/system.tex"
        fileSystem.files["/tex/system.tex"] = "system"
        val resolver = EngineAssetResolver(runner, TeXEngineConfiguration(), fileSystem)

        val resolved =
            resolver.resolveContextSourcePaths(
                paths = listOf("missing.tex", "system.tex"),
                workingDirectory = "/work",
            )

        assertEquals(listOf("/tex/system.tex"), resolved)
        assertEquals(
            listOf(
                listOf("--format=tex", "--", "missing.tex", "system.tex"),
                listOf("--format=tex", "--", "missing.tex"),
                listOf("--format=tex", "--", "system.tex"),
            ),
            runner.commands.map { command -> command.arguments },
        )
    }

    @Test
    fun `ConTeXt loaded source resolution handles empty inputs and missing tools`() {
        val fileSystem = FakeEngineFileSystem()
        fileSystem.executables.remove("kpsewhich")
        val resolver =
            EngineAssetResolver(
                ContextResolverRunner(),
                TeXEngineConfiguration(),
                fileSystem,
            )

        assertTrue(resolver.resolveContextSourcePaths(emptyList(), "/work").isEmpty())
        assertTrue(
            resolver.resolveContextSourcePaths(listOf("missing.tex"), "/work").isEmpty(),
        )
    }

    @Test
    fun `ConTeXt loaded source lookup handles empty tool output`() {
        val fileSystem = FakeEngineFileSystem()
        val runner = ContextResolverRunner()
        val resolver = EngineAssetResolver(runner, TeXEngineConfiguration(), fileSystem)

        assertTrue(
            resolver.resolveContextSourcePaths(listOf("missing.tex"), "/work").isEmpty(),
        )
    }

    @Test
    fun `ConTeXt format log sources resolve in log order through kpsewhich`() {
        val fileSystem = FakeEngineFileSystem()
        val runner = ContextResolverRunner()
        runner.paths["relative.mkxl"] = "/tex/relative.mkxl"
        runner.paths["relative-to-work.mkxl"] = "relative-to-work.mkxl"
        runner.paths["unreadable.mkxl"] = "/tex/unreadable.mkxl"
        fileSystem.files["/tex/absolute.mkxl"] = "absolute"
        fileSystem.files["/tex/relative.mkxl"] = "relative"
        fileSystem.files["/work/relative-to-work.mkxl"] = "local-relative"
        fileSystem.files["/cache/cont-en.log"] =
            "open source     > level 1, order 1, name '/tex/absolute.mkxl'\n" +
            "open source     > level 1, order 2, name '/tex/missing-absolute.mkxl'\n" +
            "ignored\n" +
            "open source     > level 1, order 3, name 'relative.mkxl'\n" +
            "open source     > level 1, order 4, name 'relative-to-work.mkxl'\n" +
            "open source     > level 1, order 5, name 'unreadable.mkxl'\n" +
            "open source     > level 1, order 6, name 'missing.mkxl'\n"
        val resolver = EngineAssetResolver(runner, TeXEngineConfiguration(), fileSystem)

        val resolved =
            resolver.resolveContextFormatSourcePaths("/cache/cont-en.log", "/work")

        assertEquals(
            listOf(
                "/tex/absolute.mkxl",
                "/tex/relative.mkxl",
                "/work/relative-to-work.mkxl",
            ),
            resolved,
        )
        assertEquals(
            listOf(
                "--format=tex",
                "--",
                "relative.mkxl",
                "relative-to-work.mkxl",
                "unreadable.mkxl",
                "missing.mkxl",
            ),
            runner.commands.single().arguments,
        )
    }

    @Test
    fun `ConTeXt format source resolution degrades on missing logs and tools`() {
        val fileSystem = FakeEngineFileSystem()
        fileSystem.executables.remove("kpsewhich")
        val resolver =
            EngineAssetResolver(
                ContextResolverRunner(),
                TeXEngineConfiguration(),
                fileSystem,
            )

        assertTrue(resolver.resolveContextFormatSourcePaths("", "/work").isEmpty())
        assertTrue(
            resolver.resolveContextFormatSourcePaths("/cache/missing.log", "/work").isEmpty(),
        )
    }

    @Test
    fun `a ConTeXt environment file ending in tex is searched verbatim`() {
        val fileSystem = FakeEngineFileSystem()
        val runner = ContextResolverRunner()
        runner.paths["myenv.tex"] = "/tex/myenv.tex"
        fileSystem.files["/tex/myenv.tex"] = "environment"
        val resolver = EngineAssetResolver(runner, TeXEngineConfiguration(), fileSystem)
        val session =
            InspectionSession(
                target = TeXTarget.Context(),
                dependencies = listOf(EnvironmentFileDependency("myenv.tex")),
            )

        val resolution = resolver.resolve(session, Query.Meaning(ControlSequence("section")))

        assertEquals(
            "/tex/myenv.tex",
            resolution.resolvedPaths[EngineAssetRequirement.EnvironmentFile("myenv.tex")],
        )
        assertEquals(
            listOf(listOf("--format=tex", "myenv.tex")),
            texLookups(runner),
        )
    }

    @Test
    fun `ConTeXt module resolution falls back to plain module filenames`() {
        val fileSystem = FakeEngineFileSystem()
        val runner = ContextResolverRunner()
        runner.paths["mymodule.tex"] = "/tex/mymodule.tex"
        fileSystem.files["/tex/mymodule.tex"] = "module"
        val resolver = EngineAssetResolver(runner, TeXEngineConfiguration(), fileSystem)
        val session =
            InspectionSession(
                target = TeXTarget.Context(),
                dependencies = listOf(ModuleDependency("mymodule")),
            )

        val resolution = resolver.resolve(session, Query.Meaning(ControlSequence("section")))

        assertEquals(
            "/tex/mymodule.tex",
            resolution.resolvedPaths[EngineAssetRequirement.Module("mymodule")],
        )
        assertEquals(
            listOf(
                listOf("--format=tex", "t-mymodule.mkxl"),
                listOf("--format=tex", "t-mymodule.mkiv"),
                listOf("--format=tex", "t-mymodule.tex"),
                listOf("--format=tex", "mymodule.mkxl"),
                listOf("--format=tex", "mymodule.mkiv"),
                listOf("--format=tex", "mymodule.tex"),
            ),
            texLookups(runner),
        )
    }

    @Test
    fun `a ConTeXt product ending in tex is searched verbatim`() {
        val fileSystem = FakeEngineFileSystem()
        val runner = ContextResolverRunner()
        runner.paths["myproduct.tex"] = "/tex/myproduct.tex"
        fileSystem.files["/tex/myproduct.tex"] = "product"
        val resolver = EngineAssetResolver(runner, TeXEngineConfiguration(), fileSystem)
        val session =
            InspectionSession(
                target = TeXTarget.Context(),
                dependencies = listOf(ProductDependency("myproduct.tex")),
            )

        val resolution = resolver.resolve(session, Query.Meaning(ControlSequence("section")))

        assertEquals(
            "/tex/myproduct.tex",
            resolution.resolvedPaths[EngineAssetRequirement.Product("myproduct.tex")],
        )
        assertEquals(
            listOf(listOf("--format=tex", "myproduct.tex")),
            texLookups(runner),
        )
    }

    @Test
    fun `a ConTeXt component resolves tex fallback names in order`() {
        val fileSystem = FakeEngineFileSystem()
        val runner = ContextResolverRunner()
        runner.paths["mycomponent.tex"] = "/tex/mycomponent.tex"
        fileSystem.files["/tex/mycomponent.tex"] = "component"
        val resolver = EngineAssetResolver(runner, TeXEngineConfiguration(), fileSystem)
        val session =
            InspectionSession(
                target = TeXTarget.Context(),
                dependencies = listOf(ComponentDependency("mycomponent")),
            )

        val resolution = resolver.resolve(session, Query.Meaning(ControlSequence("section")))

        assertEquals(
            "/tex/mycomponent.tex",
            resolution.resolvedPaths[EngineAssetRequirement.Component("mycomponent")],
        )
        assertEquals(
            listOf(
                listOf("--format=tex", "mycomponent"),
                listOf("--format=tex", "mycomponent.tex"),
            ),
            texLookups(runner),
        )
    }

    @Test
    fun `ConTeXt product and component metadata use structure file resolution`() {
        val fileSystem = FakeEngineFileSystem()
        val runner = ContextResolverRunner()
        runner.paths["myproduct"] = "/tex/myproduct"
        runner.paths["mycomponent.tex"] = "/tex/mycomponent.tex"
        fileSystem.files["/tex/myproduct"] = "product"
        fileSystem.files["/tex/mycomponent.tex"] = "component"
        val resolver = EngineAssetResolver(runner, TeXEngineConfiguration(), fileSystem)
        val session = InspectionSession(target = TeXTarget.Context())

        val productResolution =
            resolver.resolve(
                session,
                Query.ComponentMetadata("myproduct", ComponentKind.PRODUCT),
            )
        val componentResolution =
            resolver.resolve(
                session,
                Query.ComponentMetadata("mycomponent", ComponentKind.COMPONENT),
            )

        assertTrue(productResolution.isComplete)
        assertTrue(componentResolution.isComplete)
        assertEquals(
            "/tex/myproduct",
            productResolution.resolvedPaths[
                EngineAssetRequirement.ComponentFile("myproduct", ComponentKind.PRODUCT),
            ],
        )
        assertEquals(
            "/tex/mycomponent.tex",
            componentResolution.resolvedPaths[
                EngineAssetRequirement.ComponentFile("mycomponent", ComponentKind.COMPONENT),
            ],
        )
        assertEquals(
            listOf(
                listOf("--format=tex", "myproduct"),
                listOf("--format=tex", "mycomponent"),
                listOf("--format=tex", "mycomponent.tex"),
            ),
            texLookups(runner),
        )
    }

    @Test
    fun `ConTeXt metadata resolution reports missing files and skips the engine`() {
        val fileSystem = FakeEngineFileSystem()
        fileSystem.executables.remove("context")
        val resolver =
            EngineAssetResolver(
                ContextResolverRunner(),
                TeXEngineConfiguration(executables = TeXEngineExecutables()),
                fileSystem,
            )
        val session = InspectionSession(target = TeXTarget.Context())

        val resolution =
            resolver.resolve(
                session,
                Query.ComponentMetadata("missing", ComponentKind.PRODUCT),
            )

        assertTrue(resolution.missing.contains(EngineAssetRequirement.ComponentFile("missing", ComponentKind.PRODUCT)))
        assertTrue(resolution.resolvedPaths.values.none { path -> path.endsWith("context") })
        assertEquals(TeXEngine.LUAMETATEX, resolution.engine)
    }

    private fun texLookups(runner: ContextResolverRunner): List<List<String>> =
        runner.commands
            .filter { command ->
                command.executable == "/bin/kpsewhich" &&
                    command.arguments.firstOrNull() == "--format=tex"
            }.map { command -> command.arguments }
}

private class ContextResolverRunner : ProcessRunner {
    val commands: MutableList<ProcessCommand> = mutableListOf()
    var blanksForMissing: Boolean = true
    val paths: MutableMap<String, String> = mutableMapOf()

    override fun run(command: ProcessCommand): ProcessResult {
        commands += command
        val executable = command.executable.orEmpty()
        if (command.arguments == listOf("--version")) {
            return ProcessResult(0, "version $executable", "")
        }
        val batch = "--" in command.arguments
        val requested =
            if (batch) {
                command.arguments.dropWhile { argument -> argument != "--" }.drop(1)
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
            ProcessResult(1, output, "")
        }
    }
}
