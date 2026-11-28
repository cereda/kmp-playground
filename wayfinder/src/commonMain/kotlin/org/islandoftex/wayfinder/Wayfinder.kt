// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.wayfinder

/**
 * The wayfinder: a wrapper around kpsewhich, the TeX distribution's
 * path finder. It probes the tool's availability, resolves the
 * distribution's variables and paths, and answers file lookups in
 * the TeX tree — the de facto wrapper over the tool's two verbs,
 * expansion and lookup.
 *
 * The semantics are the API's own, not the tool's accent: an unset
 * variable and a missed lookup both answer the language's idiom for
 * absence (null), never the tool's blank lines.
 *
 * The paths answer as kpsewhich speaks them (plain strings) — the
 * platform's path type is the caller's business.
 *
 * @param runner the process runner used for the kpsewhich calls.
 */
public class Wayfinder(
    private val runner: ProcessRunner = DefaultProcessRunner,
) {
    /**
     * Gets the kpsewhich version line.
     * @return the first line of the version output, or the empty
     * string when the tool answers nothing (the availability probe
     * reads it as false).
     * @throws [ProcessException] in case the
     * command is not found.
     */
    public val version: String
        get() =
            runner
                .getCommandOutput(listOf("kpsewhich", "--version"))
                .firstOrNull()
                .orEmpty()

    /**
     * Whether kpsewhich is available in the system path.
     */
    public val isAvailable: Boolean by lazy {
        runCatching { version.isNotBlank() }.getOrElse { false }
    }

    /**
     * Resolves a curated [variable] through kpsewhich, e.g.,
     * [Variable.TEXMFDIST].
     * @return the variable's expansion, or null when the variable
     * is unset (it answers nothing).
     * @throws [ProcessException] in case the
     * command is not found.
     */
    public fun variable(variable: Variable): String? = variable(variable.name)

    /**
     * Resolves a raw [variable] name through kpsewhich — the escape
     * hatch for the names the [Variable][Variable] enum does not
     * curate.
     * @return the variable's expansion, or null when the variable
     * is unset (it answers nothing).
     * @throws [ProcessException] in case the
     * command is not found.
     */
    public fun variable(variable: String): String? =
        runner
            .getCommandOutput(listOf("kpsewhich", "--var-value=$variable"))
            .firstOrNull()
            ?.takeIf { it.isNotBlank() }

    /**
     * Expands a [path] through the full kpathsea machinery — the
     * braces, the `//` recursion, the comma lists.
     * @return the complete expansion (an input without machinery
     * echoes back).
     * @throws [ProcessException] in case the
     * command is not found.
     */
    public fun expandPath(path: String): String =
        runner
            .getCommandOutput(listOf("kpsewhich", "--expand-path=$path"))
            .firstOrNull()
            .orEmpty()

    /**
     * Shows the search path kpsewhich uses for a file [type] (the
     * tool's own vocabulary, as `kpsewhich --help-formats` speaks
     * it).
     * @return the search path, or null when the tool answers
     * nothing (an unknown type).
     * @throws [ProcessException] in case the
     * command is not found.
     */
    public fun showPath(type: String): String? =
        runner
            .getCommandOutput(listOf("kpsewhich", "--show-path=$type"))
            .firstOrNull()
            ?.takeIf { it.isNotBlank() }

    /**
     * Looks up a [file] in the TeX tree, the way kpsewhich does.
     * @return the first hit, or null when the file is absent (the
     * tool's own blank-line convention, spoken as null).
     * @throws [ProcessException] in case the
     * command is not found.
     */
    public fun lookup(
        file: String,
        options: LookupOptions = LookupOptions(),
    ): String? =
        runner
            .getCommandOutput(lookupCommand(listOf(file), options))
            .firstOrNull()
            ?.takeIf { it.isNotBlank() }

    /**
     * Looks up every [files] entry in one kpsewhich call — the
     * spawn economy the tool itself is designed around.
     * @return the answers keyed by the query: null where the file
     * is absent.
     * @throws [ProcessException] in case the
     * command is not found.
     */
    public fun lookup(
        files: Collection<String>,
        options: LookupOptions = LookupOptions(),
    ): Map<String, String?> {
        if (files.isEmpty()) {
            return emptyMap()
        }
        val lines = runner.getCommandOutput(lookupCommand(files, options))
        return files
            .mapIndexed { index, file ->
                file to lines.getOrNull(index)?.takeIf { it.isNotBlank() }
            }.toMap()
    }

    /**
     * Looks up every hit of a [file] across the trees — the
     * shadowed-file question (a TEXMFHOME copy hiding the
     * TEXMFDIST one answers here).
     * @return every hit, in the tool's own order.
     * @throws [ProcessException] in case the
     * command is not found.
     */
    public fun lookupAll(
        file: String,
        options: LookupOptions = LookupOptions(),
    ): List<String> =
        runner
            .getCommandOutput(lookupCommand(listOf(file), options, all = true))
            .filter { it.isNotBlank() }

    /**
     * The lookup command: the modifiers in a fixed order (the API's
     * own), the files last — kpsewhich's grammar.
     */
    private fun lookupCommand(
        files: Collection<String>,
        options: LookupOptions,
        all: Boolean = false,
    ): List<String> =
        listOf("kpsewhich") +
            buildList {
                options.format?.let { add("--format=$it") }
                options.path?.let { add("--path=$it") }
                options.subdir?.let { add("--subdir=$it") }
                if (options.mustExist) {
                    add("--must-exist")
                }
                if (options.casefold) {
                    add("--casefold-search")
                }
                options.dpi?.let { add("--dpi=$it") }
                options.mode?.let { add("--mode=$it") }
                options.engine?.let { add("--engine=$it") }
                options.progname?.let { add("--progname=$it") }
                // the set's iteration order must not reach the command
                // line: the tags sort, the argv stays deterministic
                options.noMktex.sorted().forEach { add("--no-mktex=$it") }
                if (all) {
                    add("--all")
                }
            } + files
}
