// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine.assets

import org.islandoftex.cartouche.ControlSequence
import org.islandoftex.cartouche.DocumentClass
import org.islandoftex.cartouche.InspectionSession
import org.islandoftex.cartouche.ProcessCommand
import org.islandoftex.cartouche.ProcessException
import org.islandoftex.cartouche.ProcessRunner
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.QueryKind
import org.islandoftex.cartouche.TeXEngine
import org.islandoftex.cartouche.TeXTarget
import org.islandoftex.cartouche.engine.TeXEngineBackend
import org.islandoftex.cartouche.engine.TeXEngineConfiguration
import org.islandoftex.cartouche.engine.TeXEngineExecutables
import org.islandoftex.cartouche.engine.jvm.JvmProcessRunner
import java.nio.file.Files
import java.nio.file.Path
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Generates deterministic review candidates from installed TeX engines.
 *
 * @param args the single output-directory argument.
 */
public fun main(args: Array<String>) {
    require(args.size == 1) { "The asset generator requires one output directory." }
    generateAssets(Path.of(args.single()))
}

private fun generateAssets(outputDirectory: Path) {
    Files.createDirectories(outputDirectory)
    Files.deleteIfExists(outputDirectory.resolve("candidates.json"))
    val executables = TeXEngineExecutables()
    val availability = mutableListOf<AssetAvailability>()
    val toolAvailable = commandIsAvailable("kpsewhich", JvmProcessRunner)
    availability += AssetAvailability("kpsewhich", toolAvailable)
    val engineAvailability =
        TeXEngine.entries.associateWith { engine ->
            val available = commandIsAvailable(executables[engine], JvmProcessRunner)
            availability += AssetAvailability(executables[engine], available)
            available
        }
    val candidates = mutableListOf<AssetCandidate>()
    val workingDirectory = Files.createTempDirectory("cartouche-tex-assets")
    try {
        TeXEngine.entries.forEach { engine ->
            if (toolAvailable && engineAvailability.getValue(engine)) {
                candidates += generateEngineAssets(engine, executables, workingDirectory)
            }
        }
    } finally {
        deleteTree(workingDirectory)
    }
    AssetCandidateWriter.write(outputDirectory, availability, candidates)
}

private fun generateEngineAssets(
    engine: TeXEngine,
    executables: TeXEngineExecutables,
    workingDirectory: Path,
): List<AssetCandidate> {
    val backend =
        TeXEngineBackend(
            runner = JvmProcessRunner,
            configuration =
                TeXEngineConfiguration(
                    executables = executables,
                    workingDirectory = workingDirectory.toString(),
                    timeout = PROCESS_TIMEOUT,
                ),
        )
    return ASSET_PROBES.map { probe ->
        val query = query(probe.request, probe.kind)
        val session =
            InspectionSession(
                target = probe.target.toTarget(engine),
                documentClass = if (probe.target == AssetTarget.LATEX) DocumentClass("article") else null,
                dependencies = emptyList(),
                contexts = emptyList(),
            )
        AssetCandidate(
            engine = engine,
            target = probe.target,
            kind = probe.kind,
            request = probe.request,
            outcome =
                JvmProcessRunner.withinInspection(INSPECTION_TIMEOUT) {
                    backend.execute(session, query).toAssetOutcome()
                },
        )
    }
}

private fun query(
    name: String,
    kind: QueryKind,
): Query<*> =
    when (kind) {
        QueryKind.MEANING -> Query.Meaning(ControlSequence(name))
        QueryKind.VALUE -> Query.Value(ControlSequence(name))
        QueryKind.ORIGIN -> Query.Origin(ControlSequence(name))
        QueryKind.SOURCE -> Query.Source(ControlSequence(name))
        else -> error("The asset generator does not support query kind $kind.")
    }

private fun AssetTarget.toTarget(engine: TeXEngine): TeXTarget =
    when (this) {
        AssetTarget.PLAIN -> TeXTarget.Plain(engine)
        AssetTarget.LATEX -> TeXTarget.LaTeX(engine)
    }

private fun commandIsAvailable(
    command: String,
    runner: ProcessRunner,
): Boolean =
    try {
        val result =
            runner.run(
                ProcessCommand(
                    arguments = listOf("--version"),
                    executable = command,
                    timeout = AVAILABILITY_TIMEOUT,
                ),
            )
        result.exitCode == 0
    } catch (_: ProcessException) {
        false
    }

private fun deleteTree(root: Path) {
    if (!Files.exists(root)) {
        return
    }
    val paths = Files.walk(root)
    try {
        paths.sorted(Comparator.reverseOrder()).forEach { path -> Files.deleteIfExists(path) }
    } finally {
        paths.close()
    }
}

private val AVAILABILITY_TIMEOUT = 10.seconds
private val INSPECTION_TIMEOUT = 1.minutes
private val PROCESS_TIMEOUT = 1.minutes
