// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine

import org.islandoftex.cartouche.ComponentDependency
import org.islandoftex.cartouche.EnvironmentFileDependency
import org.islandoftex.cartouche.InputDependency
import org.islandoftex.cartouche.InspectionContext
import org.islandoftex.cartouche.ModuleDependency
import org.islandoftex.cartouche.PackageDependency
import org.islandoftex.cartouche.ProcessCommand
import org.islandoftex.cartouche.ProductDependency
import org.islandoftex.cartouche.QueryKind
import org.islandoftex.cartouche.TeXEngine
import org.islandoftex.cartouche.TeXTarget
import org.islandoftex.cartouche.engine.internal.EngineControlSequenceEncoder
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Verifies the generated documents and commands of resource-backed corpus cases. */
internal class EngineCorpusDocumentAssertions {
    fun assertGeneratedDocuments(
        case: EngineCorpusCase,
        runner: FakeEngineRunner,
    ) {
        val expectedCount = EXPECTED_ENGINE_CALL_COUNT
        val calls = engineCalls(runner)
        assertEquals(expectedCount, runner.documents.size, "${case.id}: wrong engine-call count.")
        assertEquals(expectedCount, calls.size, "${case.id}: wrong engine-command count.")
        val combinedValue = case.query.kind == QueryKind.VALUE
        calls.zip(runner.documents).forEach { (command, document) ->
            val identifier = commandIdentifier(command)
            assertEquals(identifier, protocolIdentifier(document), "${case.id}: wrong protocol identifier.")
            assertEncodedRequest(case, identifier, document)
            assertProbe(case, combinedValue, identifier, document)
            assertPlanFragments(case, document, combinedValue)
        }
    }

    private fun assertEncodedRequest(
        case: EngineCorpusCase,
        identifier: String,
        document: String,
    ) {
        val macroIdentifier = EngineControlSequenceEncoder.alphabeticIdentifier(identifier)
        val name = case.query.controlSequence.name
        if (EngineControlSequenceEncoder.isRegisterAlias(name)) {
            val meaningDefinition = "\\def\\cartouchemeaning$macroIdentifier{\\meaning\\$name}"
            val valueDefinition = "\\def\\cartouchevalue$macroIdentifier{\\the\\$name}"
            assertTrue(meaningDefinition in document, "${case.id}: wrong encoded meaning request.")
            assertTrue(valueDefinition in document, "${case.id}: wrong encoded value request.")
            assertFalse(
                "\\ifcsname $name\\endcsname" in meaningDefinition,
                "${case.id}: register alias used csname encoding.",
            )
            assertFalse(
                "\\csname $name\\endcsname" in valueDefinition,
                "${case.id}: register alias used a csname surrogate.",
            )
        } else if (name.length == 1) {
            val meaningDefinition = "\\def\\cartouchemeaning$macroIdentifier{\\meaning\\$name}"
            val valueDefinition = "\\def\\cartouchevalue$macroIdentifier{\\the\\$name}"
            assertTrue(meaningDefinition in document, "${case.id}: wrong encoded meaning request.")
            assertTrue(valueDefinition in document, "${case.id}: wrong encoded value request.")
            assertFalse(
                "\\ifcsname $name\\endcsname" in document,
                "${case.id}: direct control sequence used csname encoding.",
            )
            assertFalse(
                "\\csname $name\\endcsname" in document,
                "${case.id}: direct control sequence used a csname surrogate.",
            )
        } else {
            val meaningDefinition =
                "\\def\\cartouchemeaning$macroIdentifier{\\ifcsname $name\\endcsname" +
                    "\\expandafter\\meaning\\csname $name\\endcsname\\else undefined\\fi}"
            val valueDefinition =
                "\\def\\cartouchevalue$macroIdentifier{" +
                    "\\expandafter\\the\\csname $name\\endcsname}"
            assertTrue(meaningDefinition in document, "${case.id}: wrong encoded meaning request.")
            assertTrue(valueDefinition in document, "${case.id}: wrong encoded value request.")
            assertEquals(
                1,
                document.lines().count { line -> "\\ifcsname $name\\endcsname" in line },
                "${case.id}: wrong encoded request count.",
            )
        }
    }

    private fun assertProbe(
        case: EngineCorpusCase,
        combinedValue: Boolean,
        identifier: String,
        document: String,
    ) {
        val protocol = "@@CARTOUCHE-PROTOCOL/1:$identifier:"
        val macroIdentifier = EngineControlSequenceEncoder.alphabeticIdentifier(identifier)
        val expectedMeaningPayload =
            "\\immediate\\write16{${protocol}MEANING-PAYLOAD@@\\cartouchemeaning$macroIdentifier}"
        val expectedValuePayload =
            "\\immediate\\write16{${protocol}VALUE-PAYLOAD@@\\cartouchevalue$macroIdentifier}"
        assertTrue(expectedMeaningPayload in document, "${case.id}: wrong meaning probe payload.")
        assertEquals(
            1,
            document.lines().count { line -> "MEANING-PAYLOAD@@" in line },
            "${case.id}: wrong meaning-payload count.",
        )
        if (combinedValue) {
            assertTrue(expectedValuePayload in document, "${case.id}: wrong value probe payload.")
            assertEquals(
                1,
                document.lines().count { line -> "VALUE-PAYLOAD@@" in line },
                "${case.id}: wrong value-payload count.",
            )
        } else {
            assertEquals(
                0,
                document.lines().count { line -> "VALUE-PAYLOAD@@" in line },
                "${case.id}: wrong value-payload count.",
            )
        }
    }

    private fun assertPlanFragments(
        case: EngineCorpusCase,
        document: String,
        combinedValue: Boolean,
    ) {
        val lines = document.lines()
        val payloadIndex = lines.indexOfFirst { line -> "MEANING-PAYLOAD@@" in line }
        assertTrue(payloadIndex >= 1, "${case.id}: the generated document has no probe.")
        val probeStart = payloadIndex - 1
        val probeEnd =
            if (combinedValue) {
                val valueEndIndex = lines.indexOfFirst { line -> "VALUE-END@@" in line }
                assertTrue(valueEndIndex > payloadIndex, "${case.id}: missing combined value frame.")
                assertEquals("\\fi", lines.getOrNull(valueEndIndex + 1)?.trim(), case.id)
                assertEquals("}", lines.getOrNull(valueEndIndex + 2)?.trim(), case.id)
                valueEndIndex + 2
            } else {
                payloadIndex + 1
            }
        assertTrue(probeEnd < lines.size, "${case.id}: the generated document has an incomplete probe.")
        val (otherCode, prefix, suffix) = expectedContexts(case)
        assertBlock(lines, prefix, probeStart, case.id)
        assertBlock(lines, suffix, probeEnd + 1 + suffix.size, case.id)
        val prefixStart = probeStart - prefix.size
        val otherRange = assertOrderedBlock(lines, otherCode, case.id)
        if (otherRange != null) {
            assertTrue(otherRange.last < prefixStart, "${case.id}: wrong other-code placement.")
        }
        val layout =
            ProbeLayout(
                prefixStart = prefixStart,
                otherRange = otherRange,
                probeStart = probeStart,
                probeEnd = probeEnd,
            )

        when (case.target) {
            is TeXTarget.Plain -> {
                assertPlainPlanFragments(case, document, lines, layout)
            }

            is TeXTarget.LaTeX -> {
                assertLatexPlanFragments(case, lines, layout)
            }

            is TeXTarget.Context -> {
                assertContextPlanFragments(case, lines, layout)
            }
        }
    }

    private fun assertContextPlanFragments(
        case: EngineCorpusCase,
        lines: List<String>,
        layout: ProbeLayout,
    ) {
        val dependencies =
            case.dependencies.map { dependency ->
                when (dependency) {
                    is ModuleDependency -> "\\usemodule[${dependency.name}]"

                    is EnvironmentFileDependency -> "\\environment ${dependency.name}"

                    is ProductDependency -> "\\product ${dependency.name}"

                    is ComponentDependency -> "\\component ${dependency.name}"

                    is PackageDependency,
                    is InputDependency,
                    -> error("${case.id}: unsupported ConTeXt dependency $dependency.")
                }
            }
        val dependencyRange = assertOrderedBlock(lines, dependencies, case.id)
        if (dependencyRange != null) {
            val firstOther = layout.otherRange?.first ?: layout.prefixStart
            assertTrue(dependencyRange.last < firstOther, "${case.id}: wrong dependency placement.")
        }
        assertTrue(
            "\\documentclass" !in lines.joinToString("\n"),
            "${case.id}: a ConTeXt document contains a document class.",
        )
        assertTrue(
            "\\begin{document}" !in lines.joinToString("\n"),
            "${case.id}: a ConTeXt document contains a LaTeX environment.",
        )
        assertTrue("\\starttext" in lines, "${case.id}: missing ConTeXt document start.")
        assertTrue("\\stoptext" in lines, "${case.id}: missing ConTeXt document stop.")
        assertFalse(
            lines.any { line -> "\\RequirePackage" in line },
            "${case.id}: a ConTeXt document contains a LaTeX package.",
        )
    }

    private fun assertPlainPlanFragments(
        case: EngineCorpusCase,
        document: String,
        lines: List<String>,
        layout: ProbeLayout,
    ) {
        val inputs =
            case.dependencies.filterIsInstance<InputDependency>().map { dependency ->
                "\\input{${dependency.name}}"
            }
        val inputRange = assertOrderedBlock(lines, inputs, case.id)
        if (inputRange != null) {
            val firstOther = layout.otherRange?.first ?: layout.prefixStart
            assertTrue(inputRange.last < firstOther, "${case.id}: wrong input placement.")
        }
        assertTrue(
            "\\documentclass" !in document,
            "${case.id}: a plain-TeX document contains a document class.",
        )
        assertTrue(
            "\\begin{document}" !in document,
            "${case.id}: a plain-TeX document contains a LaTeX environment.",
        )
    }

    private fun assertLatexPlanFragments(
        case: EngineCorpusCase,
        lines: List<String>,
        layout: ProbeLayout,
    ) {
        val classCommand = documentClassCommand(case)
        val beforeClass = hasBeforeClassContext(case)
        val packages =
            case.dependencies.filterIsInstance<PackageDependency>().map { dependency ->
                packageCommand(dependency, beforeClass)
            }
        val packageRange = assertOrderedBlock(lines, packages, case.id)
        assertEquals(
            1,
            lines.count { line -> line == classCommand },
            "${case.id}: wrong class '$classCommand' in " +
                lines.filter { line -> "documentclass" in line },
        )
        val classIndex = lines.indexOf(classCommand)
        if (beforeClass) {
            assertTrue(classIndex > layout.probeEnd, "${case.id}: wrong before-class context.")
            if (packageRange != null) {
                assertTrue(packageRange.last < layout.probeStart, "${case.id}: wrong package placement.")
                assertTrue(packageRange.last < classIndex, "${case.id}: wrong package placement.")
            }
        } else {
            val firstDependency =
                packageRange?.first ?: layout.otherRange?.first ?: layout.prefixStart
            assertTrue(classIndex < firstDependency, "${case.id}: wrong class placement.")
        }
        val documentIndex = lines.indexOf("\\begin{document}")
        assertTrue(documentIndex >= 0, "${case.id}: missing document environment.")
        if (hasPreambleContext(case) && !beforeClass) {
            assertTrue(documentIndex > layout.probeEnd, "${case.id}: wrong preamble context.")
        } else if (!beforeClass) {
            assertTrue(documentIndex < layout.probeStart, "${case.id}: wrong document placement.")
        }
    }

    private fun expectedContexts(case: EngineCorpusCase): Triple<List<String>, List<String>, List<String>> {
        val otherCode = mutableListOf<String>()
        val prefix = mutableListOf<String>()
        val postProbe = mutableListOf<String>()
        case.contexts.forEach { context ->
            when (context) {
                is InspectionContext.Before -> {
                    prefix += context.code
                }

                is InspectionContext.After -> {
                    postProbe += context.code
                }

                is InspectionContext.Environment -> {
                    val (begin, end) =
                        if (case.target is TeXTarget.Context) {
                            "\\start${context.name}" to "\\stop${context.name}"
                        } else {
                            "\\begin{${context.name}}" to "\\end{${context.name}}"
                        }
                    prefix += begin
                    postProbe += end
                }

                is InspectionContext.OtherCode -> {
                    otherCode += context.code
                }

                InspectionContext.BeforeClass,
                InspectionContext.Preamble,
                -> {}
            }
        }
        return Triple(otherCode, prefix, postProbe.asReversed())
    }

    private fun assertBlock(
        lines: List<String>,
        expected: List<String>,
        endExclusive: Int,
        caseId: String,
    ) {
        if (expected.isEmpty()) {
            return
        }
        val start = endExclusive - expected.size
        assertTrue(start >= 0, "$caseId: missing ordered block $expected.")
        assertEquals(expected, lines.subList(start, endExclusive), "$caseId: wrong ordered block.")
    }

    private fun assertOrderedBlock(
        lines: List<String>,
        expected: List<String>,
        caseId: String,
    ): IntRange? {
        if (expected.isEmpty()) {
            return null
        }
        val start = lines.indexOf(expected.first())
        assertTrue(start >= 0, "$caseId: missing ordered block $expected.")
        val endExclusive = start + expected.size
        assertTrue(endExclusive <= lines.size, "$caseId: truncated ordered block $expected.")
        assertEquals(expected, lines.subList(start, endExclusive), "$caseId: wrong ordered block.")
        return start until endExclusive
    }

    private fun hasBeforeClassContext(case: EngineCorpusCase): Boolean =
        case.contexts.any { context -> context == InspectionContext.BeforeClass }

    private fun hasPreambleContext(case: EngineCorpusCase): Boolean = case.contexts.contains(InspectionContext.Preamble)

    fun assertEngineCommands(
        case: EngineCorpusCase,
        runner: FakeEngineRunner,
    ) {
        val calls = engineCalls(runner)
        val expectedCount = EXPECTED_ENGINE_CALL_COUNT
        assertEquals(expectedCount, calls.size, "${case.id}: wrong engine command count.")
        calls.forEach { command ->
            assertEquals("/bin/${case.target.engine.executableName()}", command.executable, case.id)
            assertEquals("/work", command.workingDirectory, case.id)
            assertEquals(null, command.timeout, case.id)
            val job = jobName(command)
            assertTrue(
                JOB_NAME.matches("${if (case.target is TeXTarget.Context) "--" else "-"}jobname=$job"),
                "${case.id}: wrong job name.",
            )
            assertEquals(
                expectedArguments(case, job),
                command.arguments,
                "${case.id}: wrong engine arguments.",
            )
        }
    }

    private fun expectedArguments(
        case: EngineCorpusCase,
        job: String,
    ): List<String> =
        if (case.target is TeXTarget.Context) {
            contextArguments(case, job)
        } else {
            texArguments(case, job)
        }

    private fun contextArguments(
        case: EngineCorpusCase,
        job: String,
    ): List<String> =
        buildList {
            add("--batchmode")
            add("--once")
            add("--jobname=$job")
            if (case.query.kind in CONTEXT_RECORDER_KINDS) {
                add("--recorder")
            }
            add("/work/$job.tex")
        }

    private fun texArguments(
        case: EngineCorpusCase,
        job: String,
    ): List<String> =
        buildList {
            addAll(BASE_ARGUMENTS)
            add("-jobname=$job")
            add(formatArgument(case.target))
            if (case.query.kind in TEX_RECORDER_KINDS) {
                add("-recorder")
            }
            add("/work/$job.tex")
        }

    private fun engineCalls(runner: FakeEngineRunner): List<ProcessCommand> =
        runner.commands.filter { command ->
            command.arguments.any { argument ->
                argument.startsWith("-jobname=") || argument.startsWith("--jobname=")
            }
        }

    private fun commandIdentifier(command: ProcessCommand): String {
        val job = jobName(command)
        require(job.startsWith(JOB_NAME_PREFIX)) { "The corpus engine command has an invalid job name." }
        return job.removePrefix(JOB_NAME_PREFIX)
    }

    private fun documentClassCommand(case: EngineCorpusCase): String {
        val className = case.documentClass?.name ?: "article"
        val options = case.documentClass?.options.orEmpty()
        return if (options.isEmpty()) {
            "\\documentclass{$className}"
        } else {
            "\\documentclass[${options.joinToString(",")}]{$className}"
        }
    }

    private fun packageCommand(
        dependency: PackageDependency,
        beforeClass: Boolean,
    ): String {
        val options =
            if (dependency.options.isEmpty()) {
                ""
            } else {
                "[${dependency.options.joinToString(",")}]"
            }
        val command = if (beforeClass) "\\RequirePackage" else "\\usepackage"
        return "$command$options{${dependency.name}}"
    }

    private fun formatArgument(target: TeXTarget): String =
        when (target) {
            is TeXTarget.Plain -> plainFormatArgument(target.engine)
            is TeXTarget.LaTeX -> latexFormatArgument(target.engine, target.development)
            is TeXTarget.Context -> error("ConTeXt has no format argument.")
        }

    private fun plainFormatArgument(engine: TeXEngine): String =
        when (engine) {
            TeXEngine.PDF -> "-fmt=pdftex"
            TeXEngine.LUA -> "--fmt=luatex"
            TeXEngine.XE -> "-fmt=xetex"
            TeXEngine.LUAMETATEX -> error("Plain TeX does not support LuaMetaTeX.")
        }

    private fun latexFormatArgument(
        engine: TeXEngine,
        development: Boolean,
    ): String {
        val base =
            when (engine) {
                TeXEngine.PDF -> "pdflatex"
                TeXEngine.LUA -> "dvilualatex"
                TeXEngine.XE -> "xelatex"
                TeXEngine.LUAMETATEX -> error("LaTeX does not support LuaMetaTeX.")
            }
        val format = if (development) "$base-dev" else base
        return when (engine) {
            TeXEngine.PDF -> "-fmt=$format"
            TeXEngine.LUA -> "--fmt=$format"
            TeXEngine.XE -> "-fmt=$format"
            TeXEngine.LUAMETATEX -> error("LaTeX does not support LuaMetaTeX.")
        }
    }

    private fun protocolIdentifier(document: String): String =
        requireNotNull(PROTOCOL_IDENTIFIER.find(document)?.groupValues?.get(1)) {
            "The generated corpus document has no protocol identifier."
        }

    private fun jobName(command: ProcessCommand): String =
        requireNotNull(
            command.arguments
                .lastOrNull { argument ->
                    argument.startsWith("-jobname=") || argument.startsWith("--jobname=")
                }?.substringAfter('='),
        ) {
            "The corpus engine command has no job name."
        }

    private fun TeXEngine.executableName(): String =
        when (this) {
            TeXEngine.PDF -> "pdftex"
            TeXEngine.LUA -> "luatex"
            TeXEngine.XE -> "xetex"
            TeXEngine.LUAMETATEX -> "context"
        }

    private data class ProbeLayout(
        val prefixStart: Int,
        val otherRange: IntRange?,
        val probeStart: Int,
        val probeEnd: Int,
    )

    private companion object {
        const val EXPECTED_ENGINE_CALL_COUNT = 1
        const val JOB_NAME_PREFIX = "cartouche-engine-"
        val CONTEXT_RECORDER_KINDS =
            setOf(
                QueryKind.ORIGIN,
                QueryKind.SOURCE,
                QueryKind.DEFINITION_CATALOG,
            )
        val TEX_RECORDER_KINDS = setOf(QueryKind.ORIGIN, QueryKind.SOURCE)
        val BASE_ARGUMENTS =
            listOf(
                "-interaction=nonstopmode",
                "-halt-on-error",
                "-no-shell-escape",
                "--draftmode",
                "-file-line-error",
                "-cnf-line=max_print_line=1000000",
            )
        val JOB_NAME = Regex("--?jobname=cartouche-engine-[A-Za-z0-9]+")
        val PROTOCOL_IDENTIFIER = Regex("@@CARTOUCHE-PROTOCOL/1:([A-Za-z0-9]+):")
    }
}
