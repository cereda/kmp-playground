// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine

import org.islandoftex.cartouche.ComponentDependency
import org.islandoftex.cartouche.ComponentKind
import org.islandoftex.cartouche.ControlSequence
import org.islandoftex.cartouche.EnvironmentFileDependency
import org.islandoftex.cartouche.InputDependency
import org.islandoftex.cartouche.InspectionEvent
import org.islandoftex.cartouche.InspectionEventSink
import org.islandoftex.cartouche.InspectionSession
import org.islandoftex.cartouche.ModuleDependency
import org.islandoftex.cartouche.PackageDependency
import org.islandoftex.cartouche.ProcessResult
import org.islandoftex.cartouche.ProcessUnavailableException
import org.islandoftex.cartouche.ProductDependency
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.QueryResult
import org.islandoftex.cartouche.TeXTarget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class TeXEngineBackendEventTest {
    @Test
    fun `engine events follow asset process protocol and cleanup order`() {
        val events = mutableListOf<InspectionEvent>()
        val fileSystem = FakeEngineFileSystem()
        val runner = FakeEngineRunner(fileSystem)
        val backend = backend(runner, fileSystem, events)

        val result =
            backend.execute(
                InspectionSession(target = TeXTarget.Plain()),
                Query.Meaning(ControlSequence("section")),
            )

        assertIs<QueryResult.Meaning>(result)
        assertEquals(
            listOf(
                "asset:working_directory:resolved",
                "process:started",
                "process:completed",
                "asset:kpathsea:resolved",
                "process:started",
                "process:completed",
                "asset:engine:resolved",
                "process:started",
                "process:completed",
                "asset:format_source:resolved",
                "process:started",
                "process:completed",
                "protocol:parsed",
                "cleanup:completed",
            ),
            events.map { event -> event.signature() },
        )
    }

    @Test
    fun `a failed process is reported without a completion event`() {
        val events = mutableListOf<InspectionEvent>()
        val fileSystem = FakeEngineFileSystem()
        val runner = FakeEngineRunner(fileSystem)
        val backend = backend(runner, fileSystem, events)
        runner.engineProcessFailure = ProcessUnavailableException("missing")

        assertFailsWith<ProcessUnavailableException> {
            backend.execute(
                InspectionSession(target = TeXTarget.Plain()),
                Query.Meaning(ControlSequence("section")),
            )
        }

        assertEquals(
            listOf(
                "process:started",
                "process:failed",
                "cleanup:completed",
            ),
            events.takeLast(3).map { event -> event.signature() },
        )
    }

    @Test
    fun `a missing asset has a typed failure event`() {
        val events = mutableListOf<InspectionEvent>()
        val fileSystem = FakeEngineFileSystem()
        val runner = FakeEngineRunner(fileSystem)
        val backend = backend(runner, fileSystem, events)
        runner.kpsePaths.remove("amsmath.sty")

        val missing =
            backend.execute(
                InspectionSession(
                    target = TeXTarget.LaTeX(),
                    dependencies = listOf(PackageDependency("amsmath")),
                ),
                Query.Meaning(ControlSequence("section")),
            )

        assertIs<QueryResult.Failure>(missing)
        assertTrue(
            events.contains(
                InspectionEvent.Asset(
                    kind = InspectionEvent.Asset.Kind.PACKAGE,
                    phase = InspectionEvent.Asset.Phase.MISSING,
                ),
            ),
        )
    }

    @Test
    fun `every required asset category reports a missing outcome`() {
        val scenarios:
            List<Triple<InspectionEvent.Asset.Kind, String, (Fixture) -> Unit>> =
            listOf(
                Triple(
                    InspectionEvent.Asset.Kind.WORKING_DIRECTORY,
                    "missing working directory",
                    { fixture -> fixture.fileSystem.directories.remove("/work") },
                ),
                Triple(
                    InspectionEvent.Asset.Kind.KPATHSEA,
                    "missing Kpathsea executable",
                    { fixture -> fixture.fileSystem.executables.remove("kpsewhich") },
                ),
                Triple(
                    InspectionEvent.Asset.Kind.ENGINE,
                    "missing TeX engine",
                    { fixture -> fixture.fileSystem.executables.remove("pdftex") },
                ),
                Triple(
                    InspectionEvent.Asset.Kind.FORMAT_SOURCE,
                    "missing format source",
                    { fixture -> fixture.runner.kpsePaths.remove("pdftex") },
                ),
            )

        scenarios.forEach { (kind, description, arrange) ->
            val events = mutableListOf<InspectionEvent>()
            val fileSystem = FakeEngineFileSystem()
            val runner = FakeEngineRunner(fileSystem)
            val backend = backend(runner, fileSystem, events)
            arrange(Fixture(runner, fileSystem))

            val result =
                backend.execute(
                    InspectionSession(target = TeXTarget.Plain()),
                    Query.Meaning(ControlSequence("section")),
                )

            assertIs<QueryResult.Failure>(result, description)
            assertTrue(
                events.contains(
                    InspectionEvent.Asset(
                        kind = kind,
                        phase = InspectionEvent.Asset.Phase.MISSING,
                    ),
                ),
                description,
            )
        }
    }

    @Test
    fun `a missing document class has a missing asset event`() {
        val events = mutableListOf<InspectionEvent>()
        val fileSystem = FakeEngineFileSystem()
        val runner = FakeEngineRunner(fileSystem)
        runner.kpsePaths.remove("article.cls")
        val backend = backend(runner, fileSystem, events)

        val result =
            backend.execute(
                InspectionSession(target = TeXTarget.LaTeX()),
                Query.Meaning(ControlSequence("section")),
            )

        assertIs<QueryResult.Failure>(result)
        assertTrue(
            events.contains(
                InspectionEvent.Asset(
                    kind = InspectionEvent.Asset.Kind.DOCUMENT_CLASS,
                    phase = InspectionEvent.Asset.Phase.MISSING,
                ),
            ),
        )
    }

    @Test
    fun `a missing plain input has a missing asset event`() {
        val events = mutableListOf<InspectionEvent>()
        val fileSystem = FakeEngineFileSystem()
        val runner = FakeEngineRunner(fileSystem)
        val backend = backend(runner, fileSystem, events)

        val result =
            backend.execute(
                InspectionSession(
                    target = TeXTarget.Plain(),
                    dependencies = listOf(InputDependency("missing")),
                ),
                Query.Meaning(ControlSequence("section")),
            )

        assertIs<QueryResult.Failure>(result)
        assertTrue(
            events.contains(
                InspectionEvent.Asset(
                    kind = InspectionEvent.Asset.Kind.INPUT,
                    phase = InspectionEvent.Asset.Phase.MISSING,
                ),
            ),
        )
    }

    @Test
    fun `ConTeXt modules and environment files report package and input asset events`() {
        val events = mutableListOf<InspectionEvent>()
        val fileSystem = FakeEngineFileSystem()
        val runner = FakeEngineRunner(fileSystem)
        runner.kpsePaths["t-mymodule.tex"] = "/tex/t-mymodule.tex"
        runner.kpsePaths["myenv.tex"] = "/tex/myenv.tex"
        runner.kpsePaths["myproduct.tex"] = "/tex/myproduct.tex"
        runner.kpsePaths["mycomponent.tex"] = "/tex/mycomponent.tex"
        fileSystem.files["/tex/t-mymodule.tex"] = "module"
        fileSystem.files["/tex/myenv.tex"] = "environment"
        fileSystem.files["/tex/myproduct.tex"] = "product"
        fileSystem.files["/tex/mycomponent.tex"] = "component"
        val backend = backend(runner, fileSystem, events)

        val result =
            backend.execute(
                InspectionSession(
                    target = TeXTarget.Context(),
                    dependencies =
                        listOf(
                            ModuleDependency("mymodule"),
                            EnvironmentFileDependency("myenv"),
                            ProductDependency("myproduct.tex"),
                            ComponentDependency("mycomponent.tex"),
                        ),
                ),
                Query.Meaning(ControlSequence("section")),
            )

        assertIs<QueryResult.Meaning>(result)
        assertTrue(
            events.contains(
                InspectionEvent.Asset(
                    kind = InspectionEvent.Asset.Kind.PACKAGE,
                    phase = InspectionEvent.Asset.Phase.RESOLVED,
                ),
            ),
        )
        assertTrue(
            events.contains(
                InspectionEvent.Asset(
                    kind = InspectionEvent.Asset.Kind.INPUT,
                    phase = InspectionEvent.Asset.Phase.RESOLVED,
                ),
            ),
        )
        val document = runner.documents.single()
        assertTrue("\\usemodule[mymodule]" in document)
        assertTrue("\\environment myenv" in document)
        assertTrue("\\product myproduct.tex" in document)
        assertTrue("\\component mycomponent.tex" in document)
        assertFalse(document.contains("ASSET-MISSING"))
    }

    @Test
    fun `missing ConTeXt dependencies report package and input asset events`() {
        val events = mutableListOf<InspectionEvent>()
        val fileSystem = FakeEngineFileSystem()
        val runner = FakeEngineRunner(fileSystem)
        val backend = backend(runner, fileSystem, events)

        val result =
            backend.execute(
                InspectionSession(
                    target = TeXTarget.Context(),
                    dependencies =
                        listOf(
                            ModuleDependency("missingmodule"),
                            EnvironmentFileDependency("missingenv"),
                            ProductDependency("missingproduct"),
                            ComponentDependency("missingcomponent"),
                        ),
                ),
                Query.Meaning(ControlSequence("section")),
            )

        assertIs<QueryResult.Failure>(result)
        assertTrue(
            events.contains(
                InspectionEvent.Asset(
                    kind = InspectionEvent.Asset.Kind.PACKAGE,
                    phase = InspectionEvent.Asset.Phase.MISSING,
                ),
            ),
        )
        assertTrue(
            events.contains(
                InspectionEvent.Asset(
                    kind = InspectionEvent.Asset.Kind.INPUT,
                    phase = InspectionEvent.Asset.Phase.MISSING,
                ),
            ),
        )
    }

    @Test
    fun `a missing metadata component has a missing asset event`() {
        val events = mutableListOf<InspectionEvent>()
        val fileSystem = FakeEngineFileSystem()
        val runner = FakeEngineRunner(fileSystem)
        runner.kpsePaths.remove("example.sty")
        val backend = backend(runner, fileSystem, events)

        val result =
            backend.execute(
                InspectionSession(target = TeXTarget.LaTeX()),
                Query.ComponentMetadata("example", ComponentKind.PACKAGE),
            )

        assertIs<QueryResult.Failure>(result)
        assertTrue(
            events.contains(
                InspectionEvent.Asset(
                    kind = InspectionEvent.Asset.Kind.PACKAGE,
                    phase = InspectionEvent.Asset.Phase.MISSING,
                ),
            ),
        )
    }

    @Test
    fun `a missing ConTeXt metadata component has a missing input asset event`() {
        val events = mutableListOf<InspectionEvent>()
        val fileSystem = FakeEngineFileSystem()
        val runner = FakeEngineRunner(fileSystem)
        val backend = backend(runner, fileSystem, events)

        val result =
            backend.execute(
                InspectionSession(target = TeXTarget.Context()),
                Query.ComponentMetadata("missing", ComponentKind.PRODUCT),
            )

        assertIs<QueryResult.Failure>(result)
        assertTrue(
            events.contains(
                InspectionEvent.Asset(
                    kind = InspectionEvent.Asset.Kind.INPUT,
                    phase = InspectionEvent.Asset.Phase.MISSING,
                ),
            ),
        )
    }

    @Test
    fun `a temporary inspection directory has a resolved asset event`() {
        val events = mutableListOf<InspectionEvent>()
        val fileSystem = FakeEngineFileSystem()
        fileSystem.directories += "/temporary"
        val runner = FakeEngineRunner(fileSystem)
        val backend = backend(runner, fileSystem, events)

        backend.execute(
            InspectionSession(
                target = TeXTarget.Plain(),
                temporaryDirectory = "/temporary",
            ),
            Query.Meaning(ControlSequence("section")),
        )

        assertTrue(
            events.contains(
                InspectionEvent.Asset(
                    kind = InspectionEvent.Asset.Kind.TEMPORARY_DIRECTORY,
                    phase = InspectionEvent.Asset.Phase.RESOLVED,
                ),
            ),
        )
    }

    @Test
    fun `a missing temporary inspection directory has a missing asset event`() {
        val events = mutableListOf<InspectionEvent>()
        val fileSystem = FakeEngineFileSystem()
        val runner = FakeEngineRunner(fileSystem)
        val backend = backend(runner, fileSystem, events)

        val result =
            backend.execute(
                InspectionSession(
                    target = TeXTarget.Plain(),
                    temporaryDirectory = "/missing",
                ),
                Query.Meaning(ControlSequence("section")),
            )

        assertIs<QueryResult.Failure>(result)
        assertTrue(
            events.contains(
                InspectionEvent.Asset(
                    kind = InspectionEvent.Asset.Kind.TEMPORARY_DIRECTORY,
                    phase = InspectionEvent.Asset.Phase.MISSING,
                ),
            ),
        )
    }

    @Test
    fun `a document write failure has cleanup but no protocol event`() {
        val events = mutableListOf<InspectionEvent>()
        val fileSystem = FakeEngineFileSystem()
        fileSystem.writesSucceed = false
        val runner = FakeEngineRunner(fileSystem)
        val backend = backend(runner, fileSystem, events)

        val result =
            backend.execute(
                InspectionSession(target = TeXTarget.Plain()),
                Query.Meaning(ControlSequence("section")),
            )

        assertIs<QueryResult.Failure>(result)
        assertTrue(events.none { event -> event is InspectionEvent.Protocol })
        assertEquals(
            InspectionEvent.Cleanup(InspectionEvent.Cleanup.Phase.COMPLETED),
            events.last(),
        )
    }

    @Test
    fun `a cleanup failure has a typed failure event`() {
        val events = mutableListOf<InspectionEvent>()
        val fileSystem = FakeEngineFileSystem()
        fileSystem.deletionsSucceed = false
        val runner = FakeEngineRunner(fileSystem)
        val backend = backend(runner, fileSystem, events)

        val result =
            backend.execute(
                InspectionSession(target = TeXTarget.Plain()),
                Query.Meaning(ControlSequence("section")),
            )

        assertIs<QueryResult.Meaning>(result)
        assertEquals(
            InspectionEvent.Cleanup(InspectionEvent.Cleanup.Phase.FAILED),
            events.last(),
        )
    }

    @Test
    fun `cleanup attempts every artifact after one deletion fails`() {
        val events = mutableListOf<InspectionEvent>()
        val fileSystem = FakeEngineFileSystem()
        val runner = FakeEngineRunner(fileSystem)
        var documentPath = ""
        var recorderPath = ""
        runner.onEngineCall = { currentRunner ->
            val command = currentRunner.commands.last()
            documentPath = command.arguments.last()
            val jobName =
                command.arguments
                    .first { argument -> argument.startsWith("-jobname=") }
                    .substringAfter('=')
            recorderPath = "/work/$jobName.fls"
            fileSystem.undeletableFiles += documentPath
        }
        val backend = backend(runner, fileSystem, events)

        backend.execute(
            InspectionSession(target = TeXTarget.LaTeX()),
            Query.Source(ControlSequence("section")),
        )

        assertEquals(
            InspectionEvent.Cleanup(InspectionEvent.Cleanup.Phase.FAILED),
            events.last(),
        )
        assertTrue(documentPath in fileSystem.files)
        assertTrue(recorderPath !in fileSystem.files)
    }

    @Test
    fun `a malformed protocol has a typed failure event`() {
        val events = mutableListOf<InspectionEvent>()
        val fileSystem = FakeEngineFileSystem()
        val runner = FakeEngineRunner(fileSystem)
        val backend = backend(runner, fileSystem, events)
        runner.engineResult = ProcessResult(0, "not a protocol answer", "")

        val malformed =
            backend.execute(
                InspectionSession(target = TeXTarget.Plain()),
                Query.Meaning(ControlSequence("section")),
            )

        assertIs<QueryResult.Failure>(malformed)
        assertTrue(
            events.contains(
                InspectionEvent.Protocol(
                    phase = InspectionEvent.Protocol.Phase.FAILED,
                ),
            ),
        )
    }

    private fun backend(
        runner: FakeEngineRunner,
        fileSystem: FakeEngineFileSystem,
        events: MutableList<InspectionEvent>,
    ): TeXEngineBackend =
        TeXEngineBackend(
            runner = runner,
            configuration =
                TeXEngineConfiguration(
                    executables = TeXEngineExecutables(),
                    kpseWhich = "kpsewhich",
                    workingDirectory = null,
                    timeout = null,
                ),
            fileSystem = fileSystem,
            eventSink = InspectionEventSink { event -> events += event },
        )
}

private data class Fixture(
    val runner: FakeEngineRunner,
    val fileSystem: FakeEngineFileSystem,
)

private fun InspectionEvent.signature(): String =
    when (this) {
        is InspectionEvent.Process -> "process:${phase.name.lowercase()}"
        is InspectionEvent.Asset -> "asset:${kind.name.lowercase()}:${phase.name.lowercase()}"
        is InspectionEvent.Protocol -> "protocol:${phase.name.lowercase()}"
        is InspectionEvent.Cleanup -> "cleanup:${phase.name.lowercase()}"
    }
