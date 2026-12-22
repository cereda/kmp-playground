// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine

import org.islandoftex.cartouche.ControlSequence
import org.islandoftex.cartouche.ProcessCommand
import org.islandoftex.cartouche.ProcessException
import org.islandoftex.cartouche.ProcessResult
import org.islandoftex.cartouche.ProcessRunner
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.QueryKind
import org.islandoftex.cartouche.engine.internal.EngineFileSystem
import org.islandoftex.cartouche.engine.internal.EngineInvocationLayoutParser
import org.islandoftex.cartouche.engine.internal.EngineValueClassifier
import org.islandoftex.cartouche.engine.internal.joinEnginePath

internal fun engineQuery(
    name: String,
    kind: QueryKind,
): Query<*> =
    when (kind) {
        QueryKind.INSPECT -> Query.Inspect(ControlSequence(name))
        QueryKind.MEANING -> Query.Meaning(ControlSequence(name))
        QueryKind.VALUE -> Query.Value(ControlSequence(name))
        QueryKind.ORIGIN -> Query.Origin(ControlSequence(name))
        QueryKind.SOURCE -> Query.Source(ControlSequence(name))
        else -> error("The test query kind has no control-sequence query: $kind")
    }

internal class FakeEngineFileSystem : EngineFileSystem {
    var currentDirectory: String = "/work"
    val files: MutableMap<String, String> = mutableMapOf()
    val directories: MutableSet<String> = mutableSetOf("/work")
    val executables: MutableSet<String> = mutableSetOf("pdftex", "luatex", "xetex", "context", "kpsewhich")
    val undeletableFiles: MutableSet<String> = mutableSetOf()
    val environment: MutableMap<String, String> = mutableMapOf()
    val nonExecutableFiles: MutableSet<String> = mutableSetOf()
    var writesSucceed: Boolean = true
    var deletionsSucceed: Boolean = true

    override fun currentDirectory(): String = currentDirectory

    override fun absolutePath(path: String): String =
        normalize(
            if (
                path.startsWith('/') ||
                path.startsWith('\\') ||
                WINDOWS_ABSOLUTE.matches(path)
            ) {
                path
            } else {
                joinEnginePath(currentDirectory, path)
            },
        )

    override fun isDirectory(path: String): Boolean = path in directories

    override fun isReadableFile(path: String): Boolean = path in files

    override fun isWritableDirectory(path: String): Boolean = path in directories

    override fun findExecutable(
        name: String,
        workingDirectory: String,
    ): String? =
        when {
            name.startsWith('/') && name in executables -> name
            name in executables -> "/bin/$name"
            else -> null
        }

    override fun isExecutableFile(path: String): Boolean =
        path !in nonExecutableFiles &&
            (
                (path.startsWith('/') && path in executables) ||
                    (path.startsWith("/bin/") && path.removePrefix("/bin/") in executables)
            )

    override fun environmentVariable(name: String): String? = environment[name]

    override fun readText(path: String): String? = files[path]

    override fun writeText(
        path: String,
        text: String,
    ): Boolean {
        if (!writesSucceed) {
            return false
        }
        files[path] = text
        return true
    }

    override fun delete(path: String): Boolean =
        deletionsSucceed &&
            path !in undeletableFiles &&
            files.remove(path) != null

    private fun normalize(path: String): String {
        if (WINDOWS_ABSOLUTE.matches(path)) {
            return path
        }
        val absolute = path.startsWith('/')
        val segments = mutableListOf<String>()
        path.split('/').forEach { segment ->
            when (segment) {
                "" -> {}

                "." -> {}

                ".." -> {
                    if (segments.isNotEmpty() && segments.last() != "..") {
                        segments.removeAt(segments.lastIndex)
                    } else if (!absolute) {
                        segments += segment
                    }
                }

                else -> {
                    segments += segment
                }
            }
        }
        return (if (absolute) "/" else "") + segments.joinToString("/")
    }

    private companion object {
        val WINDOWS_ABSOLUTE = Regex("^[A-Za-z]:[\\\\/].*")
    }
}

internal data class RecordedProbeFact(
    val value: String,
    val files: List<String>,
    val environment: Map<String, String>,
)

internal data class RecordedProbeStore(
    val key: String,
    val value: String,
    val files: List<String>,
    val environment: Map<String, String>,
)

internal class FakeEngineProbeCache(
    var failLoads: Boolean = false,
    var failStores: Boolean = false,
) : EngineProbeCache {
    val facts: MutableMap<String, RecordedProbeFact> = mutableMapOf()
    val loads: MutableList<Pair<String, Map<String, String>>> = mutableListOf()
    val stores: MutableList<RecordedProbeStore> = mutableListOf()

    override fun load(
        key: String,
        environment: Map<String, String>,
    ): String? {
        loads += key to environment.toMap()
        if (failLoads) {
            error("probe load failed")
        }
        val fact = facts[key] ?: return null
        return fact.value.takeIf { fact.environment == environment }
    }

    override fun store(
        key: String,
        value: String,
        files: List<String>,
        environment: Map<String, String>,
    ) {
        stores += RecordedProbeStore(key, value, files.toList(), environment.toMap())
        if (failStores) {
            error("probe store failed")
        }
        facts[key] = RecordedProbeFact(value, files.toList(), environment.toMap())
    }
}

internal class FakeEngineRunner(
    private val fileSystem: FakeEngineFileSystem,
) : ProcessRunner {
    val commands: MutableList<ProcessCommand> = mutableListOf()
    val documents: MutableList<String> = mutableListOf()
    val kpsePaths: MutableMap<String, String> =
        mutableMapOf(
            "pdflatex" to "/formats/pdflatex.fmt",
            "pdftex" to "/formats/pdftex.fmt",
            "dvilualatex" to "/formats/dvilualatex.fmt",
            "luatex" to "/formats/luatex.fmt",
            "xelatex" to "/formats/xelatex.fmt",
            "xetex" to "/formats/xetex.fmt",
            "article.cls" to "/tex/article.cls",
            "amsmath.sty" to "/tex/amsmath.sty",
            "first.sty" to "/tex/first.sty",
            "last.sty" to "/tex/last.sty",
            "filehook.sty" to "/tex/filehook.sty",
            "currfile.sty" to "/tex/currfile.sty",
            "latex.ltx" to "/tex/latex.ltx",
            "plain.tex" to "/tex/plain.tex",
            "pdftex.tex" to "/tex/pdftex.tex",
            "luatex.tex" to "/tex/luatex.tex",
            "xetex.tex" to "/tex/xetex.tex",
            "pgf.sty" to "/tex/pgf.sty",
            "pgfkeys.sty" to "/tex/pgfkeys.sty",
            "example.sty" to "/tex/example.sty",
            "example.cls" to "/tex/example.cls",
            "broken.sty" to "/tex/broken.sty",
            "answers.tex" to "/tex/answers.tex",
            "input.tex" to "/tex/input.tex",
        )
    var meaningText: String = "macro:->section"
    var valueText: String = "345.0pt"
    var originFile: String = "/tex/article.cls"
    var formatLogPath: String? = null
    var openedSourceFiles: List<String> = emptyList()
    var recorderInputs: List<String> = listOf("/tex/article.cls")
    var recorderJobNameOverride: String? = null
    var engineResult: ProcessResult? = null
    var valueEngineResult: ProcessResult? = null
    var emitValueMissingAssetMarker: Boolean = false
    var definitionEngineResult: ProcessResult? = null
    var processFailure: Exception? = null
    var engineProcessFailure: ProcessException? = null
    var versionFailures: MutableSet<String> = mutableSetOf()
    var omitAnswer: Boolean = false
    var omitOriginFile: Boolean = false
    var emitMissingAssetMarker: Boolean = false
    var missingAssetName: String? = null
    var onEngineCall: ((FakeEngineRunner) -> Unit)? = null
    var engineOutputProvider: ((ProcessCommand, String) -> ProcessResult)? = null
    var omitCombinedValueFrame: Boolean = false
    var catalogMeanings: Map<String, String> = emptyMap()

    override fun run(command: ProcessCommand): ProcessResult {
        commands += command
        processFailure?.let { failure -> throw failure }
        return when {
            command.arguments == listOf("--version") -> {
                versionResult(command)
            }

            command.executable?.endsWith("kpsewhich") == true -> {
                resolveWithKpseWhich(command)
            }

            else -> {
                engineProcessFailure?.let { failure -> throw failure }
                engineResult ?: defaultEngineResult(command)
            }
        }
    }

    private fun versionResult(command: ProcessCommand): ProcessResult =
        if (command.executable in versionFailures) {
            ProcessResult(1, "", "version unavailable")
        } else {
            ProcessResult(
                exitCode = 0,
                standardOutput = "version of ${command.executable ?: "tool"}",
                standardError = "",
            )
        }

    private fun resolveWithKpseWhich(command: ProcessCommand): ProcessResult {
        if ("--" in command.arguments) {
            val requested = command.arguments.dropWhile { argument -> argument != "--" }.drop(1)
            val paths = requested.map { name -> kpsePaths[name] }
            paths.filterNotNull().forEach { path -> fileSystem.files.getOrPut(path) { "" } }
            return ProcessResult(
                exitCode = if (paths.all { path -> path != null }) 0 else 1,
                standardOutput = paths.joinToString("\n") { path -> path.orEmpty() },
                standardError = "",
            )
        }
        val requested = command.arguments.last()
        val path = kpsePaths[requested]
        if (path != null) {
            fileSystem.files.getOrPut(path) { "" }
        }
        return ProcessResult(
            exitCode = if (path == null) 1 else 0,
            standardOutput = path.orEmpty(),
            standardError = "",
        )
    }

    private fun defaultEngineResult(command: ProcessCommand): ProcessResult {
        val documentPath = command.arguments.last()
        val document = fileSystem.files[documentPath].orEmpty()
        documents += document
        onEngineCall?.invoke(this)
        val providedResult = engineOutputProvider?.invoke(command, document)
        val identifier = PROTOCOL_IDENTIFIER.find(document)?.groupValues?.get(1) ?: "unknown"
        val prefix = "@@CARTOUCHE-PROTOCOL/1:$identifier:"
        val output = StringBuilder()
        val customResult =
            if (providedResult == null) {
                customResult(document, prefix, output)
            } else {
                null
            }
        return when {
            providedResult != null -> {
                providedResult
            }

            customResult != null -> {
                writeRecorder(command)
                customResult
            }

            else -> {
                defaultProtocolResult(command, document, prefix, output)
            }
        }
    }

    private fun defaultProtocolResult(
        command: ProcessCommand,
        document: String,
        prefix: String,
        output: StringBuilder,
    ): ProcessResult {
        appendDefaultAnswer(document, prefix, output)
        appendOptionalFrames(document, prefix, output)
        output.appendLine("${prefix}DONE@@")
        writeRecorder(command)
        val opened =
            openedSourceFiles
                .mapIndexed { index, path ->
                    "open source     > level 2, order ${index + 5}, name '$path'\n"
                }.joinToString("")
        return ProcessResult(
            exitCode = 0,
            standardOutput = opened + output.toString(),
            standardError = "",
        )
    }

    private fun appendDefaultAnswer(
        document: String,
        prefix: String,
        output: StringBuilder,
    ) {
        when {
            omitAnswer -> {}

            "CATALOG-BEGIN@@" in document -> {
                appendCatalogAnswer(output, prefix)
            }

            "MEANING-BEGIN@@" in document && "VALUE-BEGIN@@" in document -> {
                appendCombinedValueAnswer(output, prefix, document)
            }

            "VALUE-BEGIN@@" in document -> {
                appendValueAnswer(output, prefix, document)
            }

            "MEANING-BEGIN@@" !in document -> {}

            else -> {
                appendMeaningAnswer(output, prefix)
            }
        }
    }

    private fun appendOptionalFrames(
        document: String,
        prefix: String,
        output: StringBuilder,
    ) {
        if ("ORIGIN-FILE-BEGIN@@" in document && !omitOriginFile) {
            output.appendLine("${prefix}ORIGIN-FILE-BEGIN@@")
            output.appendLine("${prefix}ORIGIN-FILE-PAYLOAD@@$originFile")
            output.appendLine("${prefix}ORIGIN-FILE-END@@")
        }
        formatLogPath?.takeIf { "FORMAT-LOG-BEGIN@@" in document }?.let { path ->
            output.appendLine("${prefix}FORMAT-LOG-BEGIN@@")
            output.appendLine("${prefix}FORMAT-LOG-PAYLOAD@@$path")
            output.appendLine("${prefix}FORMAT-LOG-END@@")
        }
    }

    private fun customResult(
        document: String,
        prefix: String,
        output: StringBuilder,
    ): ProcessResult? {
        val selectedMarker = selectedMissingAssetMarker(document)
        return when {
            selectedMarker != null -> {
                output.appendLine(selectedMarker)
                output.appendLine("${prefix}DONE@@")
                ProcessResult(0, output.toString(), "")
            }

            "VALUE-BEGIN@@" in document -> {
                val result = valueEngineResult
                if (
                    result != null &&
                    "MEANING-BEGIN@@" in document
                ) {
                    appendMeaningAnswer(output, prefix)
                    output.append(result.standardOutput)
                    if (result.exitCode == 0 && "${prefix}DONE@@" !in result.standardOutput) {
                        output.appendLine("${prefix}DONE@@")
                    }
                    ProcessResult(result.exitCode, output.toString(), result.standardError)
                } else {
                    result
                }
            }

            "ORIGIN-FILE-BEGIN@@" in document -> {
                definitionEngineResult
            }

            else -> {
                null
            }
        }
    }

    private fun selectedMissingAssetMarker(document: String): String? {
        if (!emitMissingAssetMarker) {
            return null
        }
        val selected =
            if (missingAssetName == null) {
                ASSET_MARKER.find(document)
            } else {
                ASSET_MARKER
                    .findAll(document)
                    .firstOrNull { match -> match.groupValues[2] == missingAssetName }
            }
        return selected?.groupValues?.get(0)
    }

    private fun appendMeaningAnswer(
        output: StringBuilder,
        prefix: String,
    ) {
        output.appendLine("${prefix}MEANING-BEGIN@@")
        output.appendLine("${prefix}MEANING-PAYLOAD@@$meaningText")
        output.appendLine("${prefix}MEANING-END@@")
    }

    private fun appendCatalogAnswer(
        output: StringBuilder,
        prefix: String,
    ) {
        catalogMeanings.forEach { (name, meaning) ->
            output.appendLine("${prefix}CATALOG-BEGIN@@")
            output.appendLine("${prefix}CATALOG-NAME-PAYLOAD@@$name")
            output.appendLine("${prefix}CATALOG-MEANING-PAYLOAD@@$meaning")
            output.appendLine("${prefix}CATALOG-END@@")
        }
    }

    internal fun writeRecorder(command: ProcessCommand) {
        if ("-recorder" !in command.arguments && "--recorder" !in command.arguments) {
            return
        }
        val workingDirectory = command.workingDirectory ?: fileSystem.currentDirectory
        val layout =
            EngineInvocationLayoutParser.parse(
                arguments = command.arguments,
                fallbackJobName = "",
                workingDirectory = workingDirectory,
                fileSystem = fileSystem,
            )
        val recorderJobName = recorderJobNameOverride ?: layout.jobName
        if (recorderJobName.isNotEmpty()) {
            writeRecorder(
                jobName = recorderJobName,
                outputDirectory = layout.outputDirectory,
                baseDirectory = workingDirectory,
            )
        }
    }

    private fun appendCombinedValueAnswer(
        output: StringBuilder,
        prefix: String,
        document: String,
    ) {
        if (emitValueMissingAssetMarker) {
            ASSET_MARKER.find(document)?.groupValues?.get(0)?.let { marker ->
                output.appendLine(marker)
            }
            return
        }
        appendMeaningAnswer(output, prefix)
        if (!omitCombinedValueFrame && EngineValueClassifier.supports(meaningText)) {
            appendValueFrames(output, prefix)
        }
    }

    private fun appendValueAnswer(
        output: StringBuilder,
        prefix: String,
        document: String,
    ) {
        if (emitValueMissingAssetMarker) {
            ASSET_MARKER.find(document)?.groupValues?.get(0)?.let { marker ->
                output.appendLine(marker)
            }
        } else {
            appendValueFrames(output, prefix)
        }
    }

    private fun appendValueFrames(
        output: StringBuilder,
        prefix: String,
    ) {
        output.appendLine("${prefix}VALUE-BEGIN@@")
        output.appendLine("${prefix}VALUE-PAYLOAD@@$valueText")
        output.appendLine("${prefix}VALUE-END@@")
    }

    internal fun writeRecorder(
        jobName: String,
        outputDirectory: String? = null,
        baseDirectory: String? = null,
    ) {
        val directory = outputDirectory ?: baseDirectory ?: fileSystem.currentDirectory
        val path = joinEnginePath(directory, "$jobName.fls")
        fileSystem.files[path] =
            buildString {
                appendLine("PWD ${baseDirectory ?: directory}")
                recorderInputs.forEach { input -> appendLine("INPUT $input") }
            }
    }

    private companion object {
        val PROTOCOL_IDENTIFIER = Regex("@@CARTOUCHE-PROTOCOL/1:([A-Za-z0-9]+):")
        val ASSET_MARKER =
            Regex("@@CARTOUCHE-PROTOCOL/1:[A-Za-z0-9]+:ASSET-MISSING:([^:]+):([^@]+)@@")
    }
}
