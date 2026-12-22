// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine.internal

import org.islandoftex.cartouche.ComponentDependency
import org.islandoftex.cartouche.EnvironmentFileDependency
import org.islandoftex.cartouche.InputDependency
import org.islandoftex.cartouche.InspectionContext
import org.islandoftex.cartouche.InspectionSession
import org.islandoftex.cartouche.ModuleDependency
import org.islandoftex.cartouche.PackageDependency
import org.islandoftex.cartouche.ProductDependency
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.QueryKind
import org.islandoftex.cartouche.TeXTarget
import org.islandoftex.cartouche.engine.controlSequence

/** One generated TeX document and its expected asset markers. */
internal data class EngineDocument(
    val text: String,
    val assetMarkers: List<EngineAssetMarker>,
    val contextRanges: List<EngineSourceRange>,
)

/** One expected missing-asset marker and its diagnostic description. */
internal data class EngineAssetMarker(
    val marker: String,
    val description: String,
)

/** One package loaded before the ordinary session dependencies. */
internal data class EngineDocumentPackage(
    val name: String,
    val options: List<String> = emptyList(),
)

/** How a generated value document emits its meaning and value frames. */
internal enum class EngineValueMode {
    VALUE_ONLY,
    COMBINED,
}

/** Optional document features requested by one internal inspection. */
internal data class EngineDocumentOptions(
    val preamblePackages: List<EngineDocumentPackage> = emptyList(),
    val valueMode: EngineValueMode = EngineValueMode.VALUE_ONLY,
)

/** Builds one focused TeX document for one inspection query. */
internal object EngineDocumentBuilder {
    /** Builds the complete document sent to the selected engine. */
    fun build(
        session: InspectionSession,
        query: Query<*>,
        protocol: EngineProtocolSession,
        catalogNames: List<String> = emptyList(),
        options: EngineDocumentOptions = EngineDocumentOptions(),
    ): EngineDocument {
        val assets = assetChecks(session, query, protocol)
        val contexts = Contexts.from(session.contexts, session.target)
        val contextRanges = mutableListOf<EngineSourceRange>()
        val encoded =
            if (query.kind == QueryKind.DEFINITION_CATALOG) {
                null
            } else {
                EngineControlSequenceEncoder.encode(
                    name = query.controlSequence.name,
                    identifier = protocol.identifier,
                    includeExpectedString =
                        query.kind == QueryKind.VALUE &&
                            options.valueMode == EngineValueMode.COMBINED &&
                            EngineValueClassifier.supportsPrimitiveName(query.controlSequence.name),
                )
            }
        val catalogEncodings =
            if (query.kind == QueryKind.DEFINITION_CATALOG) {
                catalogNames.mapIndexed { index, name ->
                    EngineControlSequenceEncoder.encode(name, "${protocol.identifier}catalog$index")
                }
            } else {
                emptyList()
            }
        val context =
            DocumentContext(
                query,
                encoded,
                catalogEncodings,
                protocol,
                contexts,
                options,
                contextRanges,
            )
        val document = StringBuilder()
        appendPreamble(document, assets, context, session.target)
        appendSourceDiscovery(document, session.target, context)
        appendTarget(document, session, context)
        if (session.target !is TeXTarget.Context) {
            appendFallback(document, session.target, protocol)
        }
        return EngineDocument(
            text = document.toString(),
            assetMarkers = assets.map { EngineAssetMarker(it.marker, it.description) },
            contextRanges = contextRanges.toList(),
        )
    }

    private fun appendPreamble(
        document: StringBuilder,
        assets: List<AssetCheck>,
        context: DocumentContext,
        target: TeXTarget,
    ) {
        document.appendLine("% Cartouche engine protocol 1")
        context.encoded?.source?.let { source -> document.appendLine(source) }
        context.catalogEncodings.forEach { encoding -> document.appendLine(encoding.source) }
        if (target is TeXTarget.Context) {
            return
        }
        document.appendLine("\\newif${assetCondition(context.protocol)}")
        document.appendLine(assetTrue(context.protocol))
        if (assets.any { check -> check.usesPlainFileCheck }) {
            document.appendLine("\\newread${plainReadRegister(context.protocol)}")
        }
        assets.forEach { check -> document.appendLine(check.text) }
        document.appendLine(assetCondition(context.protocol))
    }

    private fun appendSourceDiscovery(
        document: StringBuilder,
        target: TeXTarget,
        context: DocumentContext,
    ) {
        val encoded = context.encoded
        if (requiresSourceDiscovery(target, context.query, encoded)) {
            document.appendLine("\\RequirePackage{filehook}")
            document.appendLine("\\RequirePackage[abspath]{currfile}")
            document.appendLine(sourceDiscovery(requireNotNull(encoded), context.protocol))
        }
    }

    private fun requiresSourceDiscovery(
        target: TeXTarget,
        query: Query<*>,
        encoded: EngineEncodedControlSequence?,
    ): Boolean =
        when {
            target !is TeXTarget.LaTeX -> false
            encoded == null -> false
            query.kind == QueryKind.ORIGIN -> true
            query.kind == QueryKind.SOURCE -> true
            else -> false
        }

    private fun appendTarget(
        document: StringBuilder,
        session: InspectionSession,
        context: DocumentContext,
    ) {
        when (session.target) {
            is TeXTarget.Plain -> appendPlainTarget(document, session, context)
            is TeXTarget.LaTeX -> appendLatexTarget(document, session, context)
            is TeXTarget.Context -> appendContextTarget(document, session, context)
        }
    }

    private fun appendContextTarget(
        document: StringBuilder,
        session: InspectionSession,
        context: DocumentContext,
    ) {
        if (
            context.query.kind == QueryKind.ORIGIN ||
            context.query.kind == QueryKind.SOURCE
        ) {
            appendContextFormatLog(document, context.protocol)
        }
        session.dependencies.forEach { dependency ->
            when (dependency) {
                is ModuleDependency -> {
                    document.appendLine("\\usemodule[${dependency.name}]")
                }

                is EnvironmentFileDependency -> {
                    document.appendLine("\\environment ${dependency.name}")
                }

                is ProductDependency -> {
                    document.appendLine("\\product ${dependency.name}")
                }

                is ComponentDependency -> {
                    document.appendLine("\\component ${dependency.name}")
                }

                is PackageDependency,
                is InputDependency,
                -> {}
            }
        }
        context.contexts.otherCode.forEach { snippet ->
            appendContextSnippet(document, snippet, context)
        }
        document.appendLine("\\starttext")
        appendProbe(document, context)
        document.appendLine("\\immediate\\write16{${context.protocol.done}}")
        document.appendLine("\\stoptext")
    }

    private fun appendPlainTarget(
        document: StringBuilder,
        session: InspectionSession,
        context: DocumentContext,
    ) {
        session.dependencies.filterIsInstance<InputDependency>().forEach { dependency ->
            document.appendLine("\\input{${dependency.name}}")
        }
        context.contexts.otherCode.forEach { snippet ->
            appendContextSnippet(document, snippet, context)
        }
        appendProbe(document, context)
        document.appendLine("\\immediate\\write16{${context.protocol.done}}")
        document.appendLine("\\bye")
    }

    private fun appendLatexTarget(
        document: StringBuilder,
        session: InspectionSession,
        context: DocumentContext,
    ) {
        val className = session.documentClass?.name ?: "article"
        val classOptions = session.documentClass?.options.orEmpty()
        if (context.contexts.beforeClass) {
            appendBeforeClass(document, session, context, className, classOptions)
        } else {
            appendAfterClass(document, session, context, className, classOptions)
        }
    }

    private fun appendBeforeClass(
        document: StringBuilder,
        session: InspectionSession,
        context: DocumentContext,
        className: String,
        classOptions: List<String>,
    ) {
        appendPreamblePackages(document, context.options)
        appendRequiredPackages(document, session, context.options)
        context.contexts.otherCode.forEach { snippet ->
            appendContextSnippet(document, snippet, context)
        }
        appendProbe(document, context)
        document.appendLine(documentClass(className, classOptions))
        document.appendLine("\\begin{document}")
        document.appendLine("\\immediate\\write16{${context.protocol.done}}")
        document.appendLine("\\end{document}")
    }

    private fun appendAfterClass(
        document: StringBuilder,
        session: InspectionSession,
        context: DocumentContext,
        className: String,
        classOptions: List<String>,
    ) {
        document.appendLine(documentClass(className, classOptions))
        appendPreamblePackages(document, context.options)
        appendPackages(document, session, context.options)
        context.contexts.otherCode.forEach { snippet ->
            appendContextSnippet(document, snippet, context)
        }
        if (context.contexts.preamble) {
            appendProbe(document, context)
            document.appendLine("\\begin{document}")
        } else {
            document.appendLine("\\begin{document}")
            appendProbe(document, context)
        }
        document.appendLine("\\immediate\\write16{${context.protocol.done}}")
        document.appendLine("\\end{document}")
    }

    private fun appendContextFormatLog(
        document: StringBuilder,
        protocol: EngineProtocolSession,
    ) {
        document.appendLine("\\startluacode")
        document.appendLine("local log = resolvers.findfile(\"cont-en.log\")")
        document.appendLine("if log and log ~= \"\" then")
        document.appendLine("  texio.write_nl(\"term\", \"${protocol.formatLogBegin}\")")
        document.appendLine(
            "  texio.write_nl(\"term\", \"${protocol.formatLogPayload}\" .. log)",
        )
        document.appendLine("  texio.write_nl(\"term\", \"${protocol.formatLogEnd}\")")
        document.appendLine("end")
        document.appendLine("\\stopluacode")
    }

    private fun appendContextSnippet(
        document: StringBuilder,
        snippet: ContextSnippet,
        context: DocumentContext,
    ) {
        val start = document.length
        document.appendLine(snippet.code)
        if (snippet.scanDefinitions && snippet.code.isNotEmpty()) {
            context.contextRanges +=
                EngineSourceRange(
                    start = start,
                    endExclusive = start + snippet.code.length,
                )
        }
    }

    private fun appendProbe(
        document: StringBuilder,
        context: DocumentContext,
    ) {
        context.contexts.prefix.forEach { snippet ->
            appendContextSnippet(document, snippet, context)
        }
        document.appendLine(probe(context))
        context.contexts.suffix.forEach { snippet ->
            appendContextSnippet(document, snippet, context)
        }
    }

    private fun appendPackages(
        document: StringBuilder,
        session: InspectionSession,
        options: EngineDocumentOptions,
    ) {
        val preloaded = options.preamblePackages.map { pkg -> pkg.name }.toSet()
        session.dependencies
            .filterIsInstance<PackageDependency>()
            .filterNot { dependency -> dependency.name in preloaded }
            .forEach { dependency -> document.appendLine(packageCommand(dependency)) }
    }

    private fun appendRequiredPackages(
        document: StringBuilder,
        session: InspectionSession,
        options: EngineDocumentOptions,
    ) {
        val preloaded = options.preamblePackages.map { pkg -> pkg.name }.toSet()
        session.dependencies
            .filterIsInstance<PackageDependency>()
            .filterNot { dependency -> dependency.name in preloaded }
            .forEach { dependency -> document.appendLine(requiredPackageCommand(dependency)) }
    }

    private fun appendPreamblePackages(
        document: StringBuilder,
        options: EngineDocumentOptions,
    ) {
        options.preamblePackages.forEach { pkg ->
            document.appendLine(preamblePackageCommand(pkg))
        }
    }

    private fun appendFallback(
        document: StringBuilder,
        target: TeXTarget,
        protocol: EngineProtocolSession,
    ) {
        document.appendLine("\\else")
        document.appendLine("\\immediate\\write16{${protocol.done}}")
        if (target is TeXTarget.Plain) {
            document.appendLine("\\bye")
        } else {
            document.appendLine("\\csname @@end\\endcsname")
        }
        document.appendLine("\\fi")
    }

    private fun assetChecks(
        session: InspectionSession,
        query: Query<*>,
        protocol: EngineProtocolSession,
    ): List<AssetCheck> {
        val checks = mutableListOf<AssetCheck>()
        if (session.target is TeXTarget.LaTeX) {
            val className = session.documentClass?.name ?: "article"
            checks += assetCheck(AssetKind.DOCUMENT_CLASS, "$className.cls", protocol)
        }
        session.dependencies.forEach { dependency ->
            if (dependency is PackageDependency) {
                checks += assetCheck(AssetKind.PACKAGE, "${dependency.name}.sty", protocol)
            } else if (dependency is InputDependency) {
                checks += inputChecks(dependency, protocol, session.target is TeXTarget.Plain)
            }
        }
        if (session.target is TeXTarget.LaTeX &&
            (query.kind == QueryKind.ORIGIN || query.kind == QueryKind.SOURCE)
        ) {
            checks += assetCheck(AssetKind.SOURCE_PACKAGE, "filehook.sty", protocol)
            checks += assetCheck(AssetKind.SOURCE_PACKAGE, "currfile.sty", protocol)
        }
        return checks
    }

    private fun inputChecks(
        dependency: InputDependency,
        protocol: EngineProtocolSession,
        plainTeX: Boolean,
    ): List<AssetCheck> {
        val marker = protocol.assetMissing(AssetKind.INPUT.protocolName, dependency.name)
        val failure =
            assetFalse(protocol) +
                "\\immediate\\write16{$marker}"
        val candidates = inputCandidates(dependency.name)
        val check =
            if (plainTeX) {
                val register = plainReadRegister(protocol)
                plainInputCheck(candidates, register, failure)
            } else {
                latexInputCheck(candidates, failure)
            }
        return listOf(
            AssetCheck(
                name = dependency.name,
                marker = marker,
                description = description(AssetKind.INPUT, dependency.name),
                text = check,
                usesPlainFileCheck = plainTeX,
            ),
        )
    }

    private fun inputCandidates(name: String): List<String> =
        if (name.endsWith(".tex")) {
            listOf(name)
        } else {
            listOf(name, name + ".tex")
        }

    private fun plainInputCheck(
        candidates: List<String>,
        register: String,
        failure: String,
    ): String =
        buildString {
            append("\\openin$register=${candidates.first()}")
            if (candidates.size > 1) {
                append(" \\ifeof $register ")
                append("\\openin$register=${candidates[1]}")
                append(" \\ifeof $register $failure\\fi ")
                append("\\fi ")
            } else {
                append(" \\ifeof $register $failure\\fi ")
            }
            append("\\closein$register")
        }

    private fun latexInputCheck(
        candidates: List<String>,
        failure: String,
    ): String =
        candidates
            .dropLast(1)
            .foldRight(
                "\\IfFileExists{${candidates.last()}}{}{$failure}",
            ) { candidate, fallback ->
                "\\IfFileExists{$candidate}{}{$fallback}"
            }

    private fun plainReadRegister(protocol: EngineProtocolSession): String =
        "\\cartoucheassetread" +
            EngineControlSequenceEncoder.alphabeticIdentifier(protocol.identifier)

    private fun assetCondition(protocol: EngineProtocolSession): String =
        "\\ifcartoucheassetsok" +
            EngineControlSequenceEncoder.alphabeticIdentifier(protocol.identifier)

    private fun assetTrue(protocol: EngineProtocolSession): String =
        "\\cartoucheassetsok" +
            EngineControlSequenceEncoder.alphabeticIdentifier(protocol.identifier) +
            "true"

    private fun assetFalse(protocol: EngineProtocolSession): String =
        "\\cartoucheassetsok" +
            EngineControlSequenceEncoder.alphabeticIdentifier(protocol.identifier) +
            "false"

    private fun assetCheck(
        kind: AssetKind,
        name: String,
        protocol: EngineProtocolSession,
    ): AssetCheck {
        val marker = protocol.assetMissing(kind.protocolName, name)
        return AssetCheck(
            name = name,
            marker = marker,
            description = description(kind, name),
            text =
                "\\IfFileExists{$name}{}{" +
                    assetFalse(protocol) +
                    "\\immediate\\write16{$marker}}",
        )
    }

    private fun description(
        kind: AssetKind,
        name: String,
    ): String =
        when (kind) {
            AssetKind.DOCUMENT_CLASS -> "LaTeX document class: $name"
            AssetKind.PACKAGE -> "LaTeX package: $name"
            AssetKind.INPUT -> "plain-TeX input: $name"
            AssetKind.SOURCE_PACKAGE -> "source-location package: $name"
        }

    private fun documentClass(
        name: String,
        options: List<String>,
    ): String =
        if (options.isEmpty()) {
            "\\documentclass{$name}"
        } else {
            "\\documentclass[${options.joinToString(",")}]{$name}"
        }

    private fun packageCommand(dependency: PackageDependency): String =
        if (dependency.options.isEmpty()) {
            "\\usepackage{${dependency.name}}"
        } else {
            "\\usepackage[${dependency.options.joinToString(",")}]{${dependency.name}}"
        }

    private fun requiredPackageCommand(dependency: PackageDependency): String =
        if (dependency.options.isEmpty()) {
            "\\RequirePackage{${dependency.name}}"
        } else {
            "\\RequirePackage[${dependency.options.joinToString(",")}]{${dependency.name}}"
        }

    private fun preamblePackageCommand(pkg: EngineDocumentPackage): String =
        if (pkg.options.isEmpty()) {
            "\\RequirePackage{${pkg.name}}"
        } else {
            "\\RequirePackage[${pkg.options.joinToString(",")}]{${pkg.name}}"
        }

    private fun probe(context: DocumentContext): String =
        when (context.query.kind) {
            QueryKind.INSPECT,
            QueryKind.MEANING,
            QueryKind.ORIGIN,
            QueryKind.SOURCE,
            -> meaningProbe(requireNotNull(context.encoded), context.protocol)

            QueryKind.VALUE -> valueProbe(context, requireNotNull(context.encoded))

            QueryKind.DEFINITION_CATALOG -> catalogProbe(context)

            else -> error("The query cannot be represented by the engine protocol.")
        }

    private fun catalogProbe(context: DocumentContext): String =
        buildString {
            context.catalogEncodings.forEach { encoding ->
                appendLine("\\immediate\\write16{${context.protocol.catalogBegin}}")
                appendLine(
                    "\\immediate\\write16{" +
                        "${context.protocol.catalogNamePayload}${encoding.nameMacro}}",
                )
                appendLine(
                    "\\immediate\\write16{" +
                        "${context.protocol.catalogMeaningPayload}${encoding.meaningMacro}}",
                )
                appendLine("\\immediate\\write16{${context.protocol.catalogEnd}}")
            }
        }.trimEnd()

    private fun meaningProbe(
        encoded: EngineEncodedControlSequence,
        protocol: EngineProtocolSession,
    ): String =
        buildString {
            appendLine("\\immediate\\write16{${protocol.meaningBegin}}")
            appendLine("\\immediate\\write16{${protocol.meaningPayload}${encoded.meaningMacro}}")
            appendLine("\\immediate\\write16{${protocol.meaningEnd}}")
        }.trimEnd()

    private fun valueProbe(
        context: DocumentContext,
        encoded: EngineEncodedControlSequence,
    ): String =
        when (context.options.valueMode) {
            EngineValueMode.VALUE_ONLY -> valueFrame(encoded, context.protocol)
            EngineValueMode.COMBINED -> EngineCombinedValueProbe.build(encoded, context.protocol)
        }

    private fun valueFrame(
        encoded: EngineEncodedControlSequence,
        protocol: EngineProtocolSession,
    ): String =
        buildString {
            appendLine("\\immediate\\write16{${protocol.valueBegin}}")
            appendLine("\\immediate\\write16{${protocol.valuePayload}${encoded.valueMacro}}")
            appendLine("\\immediate\\write16{${protocol.valueEnd}}")
        }.trimEnd()

    private fun sourceDiscovery(
        encoded: EngineEncodedControlSequence,
        protocol: EngineProtocolSession,
    ): String {
        val identifier = EngineControlSequenceEncoder.alphabeticIdentifier(protocol.identifier)
        val currentFile = "\\cartouchecurrentfile$identifier"
        return buildString {
            appendLine("\\makeatletter")
            appendLine("\\newif\\ifcartouchefound$identifier")
            appendLine("\\cartouchefound${identifier}false")
            appendLine("\\edef\\cartoucheprevious$identifier{${encoded.meaningMacro}}")
            appendLine("\\AtEndOfEveryFile{%")
            appendLine("  \\edef\\cartouchecurrent$identifier{${encoded.meaningMacro}}")
            appendLine("  \\ifx\\cartouchecurrent$identifier\\cartoucheprevious$identifier\\else")
            appendLine("    \\ifcartouchefound$identifier\\else")
            appendLine("      \\global\\cartouchefound${identifier}true")
            appendLine("      \\ifx\\currfileabspath\\@empty")
            appendLine("        \\edef$currentFile{\\currfilepath}")
            appendLine("      \\else")
            appendLine("        \\edef$currentFile{\\currfileabspath}")
            appendLine("      \\fi")
            appendLine("      \\immediate\\write16{${protocol.originFileBegin}}")
            appendLine("      \\immediate\\write16{${protocol.originFilePayload}$currentFile}")
            appendLine("      \\immediate\\write16{${protocol.originFileEnd}}")
            appendLine("    \\fi")
            appendLine("  \\fi")
            appendLine("}")
            appendLine("\\makeatother")
        }.trimEnd()
    }
}

private enum class AssetKind(
    val protocolName: String,
) {
    DOCUMENT_CLASS("document-class"),
    PACKAGE("package"),
    INPUT("input"),
    SOURCE_PACKAGE("source-package"),
}

private data class DocumentContext(
    val query: Query<*>,
    val encoded: EngineEncodedControlSequence?,
    val catalogEncodings: List<EngineEncodedControlSequence>,
    val protocol: EngineProtocolSession,
    val contexts: Contexts,
    val options: EngineDocumentOptions,
    val contextRanges: MutableList<EngineSourceRange>,
)

private data class AssetCheck(
    val name: String,
    val marker: String,
    val description: String,
    val text: String,
    val usesPlainFileCheck: Boolean = false,
)

/** One caller-provided context fragment and its catalog role. */
private data class ContextSnippet(
    val code: String,
    val scanDefinitions: Boolean,
)

/** The ordered context placements used by one generated document. */
private data class Contexts(
    val otherCode: List<ContextSnippet>,
    val beforeClass: Boolean,
    val preamble: Boolean,
    val prefix: List<ContextSnippet>,
    val suffix: List<ContextSnippet>,
) {
    /** Builds the context model from the public ordered context list. */
    companion object {
        fun from(
            contexts: List<InspectionContext<*>>,
            target: TeXTarget,
        ): Contexts {
            val otherCode = mutableListOf<ContextSnippet>()
            val prefix = mutableListOf<ContextSnippet>()
            val suffix = mutableListOf<ContextSnippet>()
            var beforeClass = false
            var preamble = false
            contexts.forEach { context ->
                when (context) {
                    is InspectionContext.OtherCode -> {
                        otherCode += ContextSnippet(context.code, scanDefinitions = true)
                    }

                    is InspectionContext.Before -> {
                        prefix += ContextSnippet(context.code, scanDefinitions = true)
                    }

                    is InspectionContext.Environment -> {
                        val (begin, end) =
                            if (target is TeXTarget.Context) {
                                "\\start${context.name}" to "\\stop${context.name}"
                            } else {
                                "\\begin{${context.name}}" to "\\end{${context.name}}"
                            }
                        prefix += ContextSnippet(begin, scanDefinitions = false)
                        suffix += ContextSnippet(end, scanDefinitions = false)
                    }

                    is InspectionContext.After -> {
                        suffix += ContextSnippet(context.code, scanDefinitions = true)
                    }

                    InspectionContext.BeforeClass -> {
                        beforeClass = true
                    }

                    InspectionContext.Preamble -> {
                        preamble = true
                    }
                }
            }
            return Contexts(
                otherCode = otherCode,
                beforeClass = beforeClass,
                preamble = preamble && !beforeClass,
                prefix = prefix,
                // `texdef` composes environment, before, and after options in
                // caller order and reverses the post-probe actions. This also
                // closes nested environments in the required reverse order.
                suffix = suffix.asReversed(),
            )
        }
    }
}
