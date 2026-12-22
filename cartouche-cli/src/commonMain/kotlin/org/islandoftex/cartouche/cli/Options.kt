// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cli

import com.github.ajalt.clikt.core.UsageError
import com.github.ajalt.clikt.parameters.groups.OptionGroup
import com.github.ajalt.clikt.parameters.options.counted
import com.github.ajalt.clikt.parameters.options.flag
import com.github.ajalt.clikt.parameters.options.multiple
import com.github.ajalt.clikt.parameters.options.option
import org.islandoftex.cartouche.ComponentDependency
import org.islandoftex.cartouche.DocumentClass
import org.islandoftex.cartouche.EnvironmentFileDependency
import org.islandoftex.cartouche.InputDependency
import org.islandoftex.cartouche.InspectionContext
import org.islandoftex.cartouche.InspectionSession
import org.islandoftex.cartouche.ModuleDependency
import org.islandoftex.cartouche.PackageDependency
import org.islandoftex.cartouche.ProductDependency
import org.islandoftex.cartouche.TeXDependency
import org.islandoftex.cartouche.TeXEngine
import org.islandoftex.cartouche.TeXFormat
import org.islandoftex.cartouche.TeXTarget

internal fun usageError(message: String): Nothing =
    throw UsageError(
        message = message,
        statusCode = ExitCode.USAGE.code,
    )

internal fun List<String>.singleOptionOrNull(name: String): String? =
    when (size) {
        0 -> null
        1 -> single()
        else -> usageError("The $name option may be specified only once.")
    }

internal fun <T> List<String>.singleChoice(
    name: String,
    choices: Map<String, T>,
): T {
    val value =
        singleOptionOrNull(name)
            ?: usageError("The $name option requires a value.")
    return choices[value]
        ?: usageError(
            "Invalid value for $name: '$value'. Expected one of: ${choices.keys.sorted().joinToString(", ")}.",
        )
}

internal fun List<String>.singleTargetFormat(): TeXFormat =
    singleChoice(
        "--target",
        mapOf(
            "plain" to TeXFormat.PLAIN,
            "latex" to TeXFormat.LATEX,
            "context" to TeXFormat.CONTEXT,
        ),
    )

internal fun List<String>.singleEngine(): TeXEngine =
    singleChoice(
        "--engine",
        mapOf(
            "pdf" to TeXEngine.PDF,
            "lua" to TeXEngine.LUA,
            "xe" to TeXEngine.XE,
            "luametatex" to TeXEngine.LUAMETATEX,
        ),
    )

internal fun buildTeXTarget(
    targetFormat: TeXFormat,
    engine: TeXEngine,
    development: Boolean,
): TeXTarget =
    try {
        when (targetFormat) {
            TeXFormat.PLAIN -> {
                TeXTarget.Plain(engine)
            }

            TeXFormat.LATEX -> {
                TeXTarget.LaTeX(engine, development)
            }

            TeXFormat.CONTEXT -> {
                TeXTarget.Context(engine)
            }
        }
    } catch (failure: IllegalArgumentException) {
        usageError(failure.message ?: "The selected target configuration is invalid.")
    }

internal class CliGlobalOptions :
    OptionGroup(
        name = "Global options",
        help = "Options that apply to the whole invocation.",
    ) {
    private val backendValues by option(
        "--backend",
        help = "Selects the backend: texdef or engine.",
        metavar = "BACKEND",
    ).multiple()

    private val outputValues by option(
        "--output",
        help = "Writes plain text or versioned JSON.",
        metavar = "FORMAT",
    ).multiple()

    private val colorValues by option(
        "--color",
        help = "Controls color output: auto, always, or never.",
        metavar = "POLICY",
    ).multiple()

    private val progressValues by option(
        "--progress",
        help = "Controls progress output on standard error: auto, always, or never.",
        metavar = "POLICY",
    ).multiple()

    private val animationValues by option(
        "--animation",
        help = "Controls progress animation: auto, always, or never.",
        metavar = "POLICY",
    ).multiple()

    private val unicodeValues by option(
        "--unicode",
        help = "Controls Unicode glyph output: auto, always, or never.",
        metavar = "POLICY",
    ).multiple()

    private val wrapValues by option(
        "--wrap",
        help = "Controls simple-result wrapping: auto, always, or never.",
        metavar = "POLICY",
    ).multiple()

    private val noWrapMarker by option(
        "--no-wrap-marker",
        help = "Hides continuation markers on wrapped simple results.",
    ).flag()

    private val jobsValues by option(
        "--jobs",
        help = "Sets the maximum number of concurrent inspections; default: 1.",
        metavar = "N",
    ).multiple()

    fun explicitBackend(): String? = backendValues.singleOptionOrNull("--backend")

    fun hasExplicitOptions(): Boolean =
        backendValues.isNotEmpty() ||
            outputValues.isNotEmpty() ||
            colorValues.isNotEmpty() ||
            progressValues.isNotEmpty() ||
            animationValues.isNotEmpty() ||
            unicodeValues.isNotEmpty() ||
            wrapValues.isNotEmpty() ||
            noWrapMarker ||
            jobsValues.isNotEmpty()

    fun resolve(fallback: CliGlobalOptions): ResolvedGlobalOptions {
        val backendName =
            backendValues.singleOptionOrNull("--backend")
                ?: fallback.backendValues.singleOptionOrNull("--backend")
                ?: "texdef"
        val backend =
            BackendChoice.fromCliName(backendName)
                ?: usageError("Invalid value for --backend: '$backendName'. Expected one of: engine, texdef.")
        val outputName =
            outputValues.singleOptionOrNull("--output")
                ?: fallback.outputValues.singleOptionOrNull("--output")
                ?: "text"
        val output =
            OutputFormat.fromCliName(outputName)
                ?: usageError("Invalid value for --output: '$outputName'. Expected one of: json, text.")
        val colorName =
            colorValues.singleOptionOrNull("--color")
                ?: fallback.colorValues.singleOptionOrNull("--color")
                ?: "auto"
        val color =
            ColorPolicy.fromCliName(colorName)
                ?: usageError("Invalid value for --color: '$colorName'. Expected one of: always, auto, never.")
        return ResolvedGlobalOptions(
            backend = backend,
            output = output,
            color = color,
            progress = resolveProgress(fallback),
            animation = resolveAnimation(fallback),
            unicode = resolveUnicode(fallback),
            wrap = resolveWrap(fallback),
            wrapMarker = !noWrapMarker && !fallback.noWrapMarker,
            jobs = resolveJobs(fallback),
        )
    }

    private fun resolveProgress(fallback: CliGlobalOptions): ProgressPolicy {
        val progressName =
            progressValues.singleOptionOrNull("--progress")
                ?: fallback.progressValues.singleOptionOrNull("--progress")
                ?: "auto"
        return ProgressPolicy.fromCliName(progressName)
            ?: usageError(
                "Invalid value for --progress: '$progressName'. Expected one of: always, auto, never.",
            )
    }

    private fun resolveAnimation(fallback: CliGlobalOptions): AnimationPolicy {
        val animationName =
            animationValues.singleOptionOrNull("--animation")
                ?: fallback.animationValues.singleOptionOrNull("--animation")
                ?: "auto"
        return AnimationPolicy.fromCliName(animationName)
            ?: usageError(
                "Invalid value for --animation: '$animationName'. Expected one of: always, auto, never.",
            )
    }

    private fun resolveUnicode(fallback: CliGlobalOptions): UnicodePolicy {
        val unicodeName =
            unicodeValues.singleOptionOrNull("--unicode")
                ?: fallback.unicodeValues.singleOptionOrNull("--unicode")
                ?: "auto"
        return UnicodePolicy.fromCliName(unicodeName)
            ?: usageError(
                "Invalid value for --unicode: '$unicodeName'. Expected one of: always, auto, never.",
            )
    }

    private fun resolveWrap(fallback: CliGlobalOptions): WrapPolicy {
        val wrapName =
            wrapValues.singleOptionOrNull("--wrap")
                ?: fallback.wrapValues.singleOptionOrNull("--wrap")
                ?: "auto"
        return WrapPolicy.fromCliName(wrapName)
            ?: usageError(
                "Invalid value for --wrap: '$wrapName'. Expected one of: always, auto, never.",
            )
    }

    private fun resolveJobs(fallback: CliGlobalOptions): Int {
        val jobsName =
            jobsValues.singleOptionOrNull("--jobs")
                ?: fallback.jobsValues.singleOptionOrNull("--jobs")
                ?: "1"
        return jobsName.toIntOrNull()?.takeIf { value -> value > 0 }
            ?: usageError("Invalid value for --jobs: '$jobsName'. Expected a positive integer.")
    }
}

internal sealed interface PackageEvent {
    data class Package(
        val name: String,
    ) : PackageEvent

    data class Option(
        val option: String,
    ) : PackageEvent

    data class Module(
        val name: String,
    ) : PackageEvent

    data class EnvironmentFile(
        val name: String,
    ) : PackageEvent

    data class Product(
        val name: String,
    ) : PackageEvent

    data class Component(
        val name: String,
    ) : PackageEvent
}

internal class PreParsedPackageOptions {
    val events: MutableList<PackageEvent> = mutableListOf()
}

internal fun preprocessArguments(
    args: List<String>,
    state: PreParsedPackageOptions,
): List<String> {
    val result = mutableListOf<String>()
    var index = 0
    while (index < args.size) {
        val argument = args[index]
        if (argument == "--") {
            result.addAll(args.subList(index, args.size))
            break
        }
        val nextIndex = consumeEvent(args, index, state)
        if (nextIndex == null) {
            result += argument
            val next = args.getOrNull(index + 1)
            if (argument in SEPARATED_VALUE_OPTIONS && next != null) {
                result += next
                index += 2
            } else {
                index += 1
            }
        } else {
            index = nextIndex
        }
    }
    return result
}

// Options whose values are separate argv items. The preprocessor must preserve
// those values verbatim, even when they look like dependency flags.
private val SEPARATED_VALUE_OPTIONS =
    setOf(
        "--backend",
        "--output",
        "--color",
        "--progress",
        "--animation",
        "--unicode",
        "--wrap",
        "--jobs",
        "--target",
        "--engine",
        "--class",
        "--class-option",
        "--input",
        "--module",
        "--environment-file",
        "--product",
        "--component",
        "--context",
        "--tex-option",
        "--temporary-directory",
        "--scope",
        "--visibility",
        "--detail",
        "--ignore-command",
        "--ignore-pattern",
        "--search",
        "--search-mode",
        "--mode",
        "--editor",
        "--editor-argument",
    )

private fun consumeEvent(
    args: List<String>,
    index: Int,
    state: PreParsedPackageOptions,
): Int? {
    val argument = args[index]
    when {
        argument.startsWith("--package=") -> {
            state.events += PackageEvent.Package(argument.removePrefix("--package="))
        }

        argument.startsWith("--package-option=") -> {
            state.events += PackageEvent.Option(argument.removePrefix("--package-option="))
        }

        argument.startsWith("--module=") -> {
            state.events += PackageEvent.Module(argument.removePrefix("--module="))
        }

        argument.startsWith("--environment-file=") -> {
            state.events += PackageEvent.EnvironmentFile(argument.removePrefix("--environment-file="))
        }

        argument.startsWith("--product=") -> {
            state.events += PackageEvent.Product(argument.removePrefix("--product="))
        }

        argument.startsWith("--component=") -> {
            state.events += PackageEvent.Component(argument.removePrefix("--component="))
        }

        else -> {
            return consumeSeparatedEvent(args, index, state)
        }
    }
    return index + 1
}

private fun consumeSeparatedEvent(
    args: List<String>,
    index: Int,
    state: PreParsedPackageOptions,
): Int? {
    val value = args.getOrNull(index + 1)
    val event = value?.let { argument -> SEPARATED_PACKAGE_EVENTS[args[index]]?.invoke(argument) }
    if (event != null) {
        state.events += event
    }
    return if (event == null) null else index + 2
}

internal class SessionOptions(
    private val packageEvents: PreParsedPackageOptions,
    componentOnly: Boolean = false,
) : OptionGroup(
        name = "Inspection options",
        help = "Configures the immutable inspection session.",
    ) {
    private val targetValues by option(
        "--target",
        help = "Selects plain TeX, LaTeX, or ConTeXt.",
        metavar = "FORMAT",
    ).multiple(default = listOf("plain"))

    private val engineValues by option(
        "--engine",
        help = "Selects the TeX engine.",
        metavar = "ENGINE",
    ).multiple(default = listOf("pdf"))

    private val developmentCount by option(
        "--development",
        help = "Loads the LaTeX development format.",
    ).counted()

    private val classValues by option(
        "--class",
        help = "Selects a LaTeX document class.",
        metavar = "NAME",
    ).multiple()

    private val classOptionValues by option(
        "--class-option",
        help = "Adds one ordered document-class option.",
        metavar = "OPTION",
    ).multiple()

    private val packageValues by option(
        "--package",
        help = "Loads one LaTeX package.",
        metavar = "NAME",
    ).multiple()

    private val packageOptionValues by option(
        "--package-option",
        help = "Adds one option to the most recently declared package.",
        metavar = "OPTION",
    ).multiple()

    private val inputValues by option(
        "--input",
        help = "Loads one plain-TeX input file.",
        metavar = "FILE",
    ).multiple()

    private val moduleValues by option(
        "--module",
        help = "Loads one ConTeXt module.",
        metavar = "NAME",
    ).multiple()

    private val environmentFileValues by option(
        "--environment-file",
        help = "Loads one ConTeXt environment file.",
        metavar = "FILE",
    ).multiple()

    private val productValues by option(
        "--product",
        help = "Loads one ConTeXt product file.",
        metavar = "FILE",
    ).multiple()

    private val componentValues by option(
        "--component",
        help = "Loads one ConTeXt component file.",
        metavar = "FILE",
    ).multiple()

    private val contextValues by option(
        "--context",
        help = "Adds one ordered context as TYPE:VALUE.",
        metavar = "SPECIFICATION",
        hidden = componentOnly,
    ).multiple()

    private val texOptionValues by option(
        "--tex-option",
        help = "Adds one exact TeX invocation argument.",
        metavar = "ARGUMENT",
        hidden = componentOnly,
    ).multiple()

    private val temporaryDirectoryValues by option(
        "--temporary-directory",
        help = "Selects the temporary inspection directory.",
        metavar = "DIRECTORY",
        hidden = componentOnly,
    ).multiple()

    fun toComponentSession(): InspectionSession {
        if (contextValues.isNotEmpty()) {
            usageError("The --context option is not valid for components.")
        }
        if (texOptionValues.isNotEmpty()) {
            usageError("The --tex-option option is not valid for components.")
        }
        if (temporaryDirectoryValues.isNotEmpty()) {
            usageError("The --temporary-directory option is not valid for components.")
        }
        return toSession()
    }

    fun toSession(): InspectionSession {
        val targetFormat = targetValues.singleTargetFormat()
        val engine = engineValues.singleEngine()
        val development = resolveDevelopment()
        val className = classValues.singleOptionOrNull("--class")
        val classOptions = classOptionValues.toList()
        val packageSpecs = buildPackageSpecs()
        val moduleNames = buildModuleNames()
        val environmentFiles = buildEnvironmentFileNames()
        val products = buildProductNames()
        val components = buildComponentNames()
        validateTargetOptions(
            targetFormat = targetFormat,
            development = development,
            className = className,
            packageSpecs = packageSpecs,
            hasContextSelection =
                moduleNames.isNotEmpty() ||
                    environmentFiles.isNotEmpty() ||
                    products.isNotEmpty() ||
                    components.isNotEmpty(),
        )
        val target = buildTeXTarget(targetFormat, engine, development)
        return try {
            InspectionSession(
                target = target,
                documentClass = buildDocumentClass(className, classOptions),
                dependencies =
                    buildDependencies(
                        targetFormat = targetFormat,
                        packageSpecs = packageSpecs,
                        contextDependencies =
                            buildContextDependencies(
                                moduleNames = moduleNames,
                                environmentFiles = environmentFiles,
                                products = products,
                                components = components,
                            ),
                    ),
                contexts = buildContexts(),
                texOptions = texOptionValues.toList(),
                temporaryDirectory = temporaryDirectoryValues.singleOptionOrNull("--temporary-directory"),
            )
        } catch (failure: IllegalArgumentException) {
            usageError(failure.message ?: "The inspection session is invalid.")
        }
    }

    private fun resolveDevelopment(): Boolean {
        if (developmentCount > 1) {
            usageError("The --development option may be specified only once.")
        }
        return developmentCount == 1
    }

    private fun validateTargetOptions(
        targetFormat: TeXFormat,
        development: Boolean,
        className: String?,
        packageSpecs: List<PackageSpec>,
        hasContextSelection: Boolean,
    ) {
        if (development && targetFormat != TeXFormat.LATEX) {
            usageError("The development format is available only for LaTeX targets.")
        }
        if (temporaryDirectoryValues.size > 1) {
            usageError("The --temporary-directory option may be specified only once.")
        }
        if ((className != null || packageSpecs.isNotEmpty()) && targetFormat != TeXFormat.LATEX) {
            usageError("Document classes and packages require a LaTeX target.")
        }
        if (inputValues.isNotEmpty() && targetFormat != TeXFormat.PLAIN) {
            usageError("Plain TeX input files require a plain TeX target.")
        }
        if (hasContextSelection && targetFormat != TeXFormat.CONTEXT) {
            usageError("ConTeXt dependencies require a ConTeXt target.")
        }
    }

    private fun buildDocumentClass(
        className: String?,
        classOptions: List<String>,
    ): DocumentClass? {
        if (classOptions.isNotEmpty() && className == null) {
            usageError("A --class-option requires a --class.")
        }
        return className?.let { DocumentClass(it, classOptions) }
    }

    private fun buildDependencies(
        targetFormat: TeXFormat,
        packageSpecs: List<PackageSpec>,
        contextDependencies: List<TeXDependency<*>>,
    ): List<TeXDependency<*>> =
        when (targetFormat) {
            TeXFormat.PLAIN -> {
                inputValues.map { InputDependency(it) }
            }

            TeXFormat.LATEX -> {
                packageSpecs.map { PackageDependency(it.name, it.options) }
            }

            TeXFormat.CONTEXT -> {
                contextDependencies
            }
        }

    private fun buildContextDependencies(
        moduleNames: List<String>,
        environmentFiles: List<String>,
        products: List<String>,
        components: List<String>,
    ): List<TeXDependency<*>> {
        if (packageEvents.events.isEmpty()) {
            return moduleNames.map { ModuleDependency(it) } +
                environmentFiles.map { EnvironmentFileDependency(it) } +
                products.map { ProductDependency(it) } +
                components.map { ComponentDependency(it) }
        }
        return packageEvents.events.mapNotNull { event ->
            when (event) {
                is PackageEvent.Module -> ModuleDependency(event.name)

                is PackageEvent.EnvironmentFile -> EnvironmentFileDependency(event.name)

                is PackageEvent.Product -> ProductDependency(event.name)

                is PackageEvent.Component -> ComponentDependency(event.name)

                is PackageEvent.Package,
                is PackageEvent.Option,
                -> null
            }
        }
    }

    private fun buildModuleNames(): List<String> =
        if (packageEvents.events.isEmpty()) {
            moduleValues
        } else {
            packageEvents.events.filterIsInstance<PackageEvent.Module>().map { it.name }
        }

    private fun buildEnvironmentFileNames(): List<String> =
        if (packageEvents.events.isEmpty()) {
            environmentFileValues
        } else {
            packageEvents.events.filterIsInstance<PackageEvent.EnvironmentFile>().map { it.name }
        }

    private fun buildProductNames(): List<String> =
        if (packageEvents.events.isEmpty()) {
            productValues
        } else {
            packageEvents.events.filterIsInstance<PackageEvent.Product>().map { it.name }
        }

    private fun buildComponentNames(): List<String> =
        if (packageEvents.events.isEmpty()) {
            componentValues
        } else {
            packageEvents.events.filterIsInstance<PackageEvent.Component>().map { it.name }
        }

    private fun buildPackageSpecs(): List<PackageSpec> {
        val specs = mutableListOf<PackageSpec>()
        if (packageEvents.events.isNotEmpty()) {
            packageEvents.events.forEach { event -> applyPackageEvent(specs, event) }
        } else {
            packageValues.forEach { name -> specs += PackageSpec(name, mutableListOf()) }
            packageOptionValues.forEach { option -> addPackageOption(specs, option) }
        }
        if (specs.map { it.name }.size != specs.map { it.name }.distinct().size) {
            usageError("A package may be selected only once.")
        }
        return specs
    }

    private fun applyPackageEvent(
        specs: MutableList<PackageSpec>,
        event: PackageEvent,
    ) {
        when (event) {
            is PackageEvent.Package -> specs += PackageSpec(event.name, mutableListOf())

            is PackageEvent.Option -> addPackageOption(specs, event.option)

            is PackageEvent.Module,
            is PackageEvent.EnvironmentFile,
            is PackageEvent.Product,
            is PackageEvent.Component,
            -> Unit
        }
    }

    private fun addPackageOption(
        specs: MutableList<PackageSpec>,
        option: String,
    ) {
        val mostRecent =
            specs.lastOrNull()
                ?: usageError("A --package-option must follow a --package option.")
        mostRecent.options += option
    }

    private fun buildContexts(): List<InspectionContext<*>> =
        contextValues.map { specification ->
            try {
                parseContext(specification)
            } catch (failure: IllegalArgumentException) {
                usageError(failure.message ?: "The inspection context is invalid.")
            }
        }

    private fun parseContext(specification: String): InspectionContext<*> {
        val separator = specification.indexOf(':')
        val type = if (separator < 0) specification else specification.substring(0, separator)
        val value = if (separator < 0) null else specification.substring(separator + 1)
        return when (type) {
            "environment" -> {
                InspectionContext.Environment(requireContextValue(value, "environment:NAME"))
            }

            "before" -> {
                InspectionContext.Before(requireContextValue(value, "before:CODE"))
            }

            "after" -> {
                InspectionContext.After(requireContextValue(value, "after:CODE"))
            }

            "other" -> {
                InspectionContext.OtherCode(requireContextValue(value, "other:CODE"))
            }

            "preamble" -> {
                requireMarkerValue(value, "preamble")
                InspectionContext.Preamble
            }

            "before-class" -> {
                requireMarkerValue(value, "before-class")
                InspectionContext.BeforeClass
            }

            else -> {
                usageError("Unknown inspection context type: '$type'.")
            }
        }
    }

    private fun requireContextValue(
        value: String?,
        expected: String,
    ): String = value ?: usageError("An inspection context must use $expected.")

    private fun requireMarkerValue(
        value: String?,
        name: String,
    ) {
        if (value != null) {
            usageError("The $name context does not accept a value.")
        }
    }
}

private data class PackageSpec(
    val name: String,
    val options: MutableList<String>,
)

private val SEPARATED_PACKAGE_EVENTS: Map<String, (String) -> PackageEvent> =
    mapOf(
        "--package" to PackageEvent::Package,
        "--package-option" to PackageEvent::Option,
        "--module" to PackageEvent::Module,
        "--environment-file" to PackageEvent::EnvironmentFile,
        "--product" to PackageEvent::Product,
        "--component" to PackageEvent::Component,
    )
