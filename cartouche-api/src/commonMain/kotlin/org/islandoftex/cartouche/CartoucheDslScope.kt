// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche

/**
 * The outer receiver of Cartouche's unified inspection DSL.
 *
 * Exactly one target block must be selected. Each target block exposes only
 * configuration and queries valid for that target. Queries run after the
 * outer block returns.
 */
public interface CartoucheDslScope {
    /**
     * Selects plain TeX and configures its inspection scope.
     *
     * @param engine the engine interpreting the plain format.
     * @param block the plain-TeX configuration and query block.
     */
    public fun plainTeX(
        engine: TeXEngine = TeXEngine.PDF,
        block: PlainTeXScope.() -> Unit,
    )

    /**
     * Selects LaTeX and configures its inspection scope.
     *
     * @param engine the engine interpreting the LaTeX format.
     * @param development whether to load the development format.
     * @param block the LaTeX configuration and query block.
     */
    public fun latex(
        engine: TeXEngine = TeXEngine.PDF,
        development: Boolean = false,
        block: LaTeXScope.() -> Unit,
    )

    /**
     * Selects ConTeXt and configures its inspection scope.
     *
     * @param engine the engine interpreting ConTeXt. Only
     *   [TeXEngine.LUAMETATEX] is supported.
     * @param block the ConTeXt configuration and query block.
     */
    public fun context(
        engine: TeXEngine = TeXEngine.LUAMETATEX,
        block: ContextScope.() -> Unit,
    )
}

/**
 * Configuration and queries available to plain-TeX inspections.
 */
@Suppress("TooManyFunctions")
public interface PlainTeXScope {
    /**
     * Loads a plain-TeX input file.
     *
     * @param name the input file's name.
     */
    public fun input(name: String)

    /**
     * Adds an inspection inside an environment.
     *
     * @param name the environment's name.
     */
    public fun environment(name: String)

    /**
     * Adds TeX code placed immediately before the inspected sequence.
     *
     * @param code the TeX source.
     */
    public fun before(code: String)

    /**
     * Adds TeX code placed immediately after the inspected sequence.
     *
     * @param code the TeX source.
     */
    public fun after(code: String)

    /**
     * Adds TeX code placed in the preamble.
     *
     * @param code the TeX source.
     */
    public fun otherCode(code: String)

    /**
     * Adds one exact TeX invocation argument.
     *
     * @param option the argument, without shell or whitespace splitting.
     */
    public fun texOption(option: String)

    /**
     * Selects the directory for temporary inspection files.
     *
     * @param directory the existing temporary directory.
     */
    public fun temporaryDirectory(directory: String)

    /** Requests all applicable plain-TeX facts about a control sequence. */
    public fun inspect(controlSequence: ControlSequence)

    /** Requests all applicable plain-TeX facts about a control sequence by name. */
    public fun inspect(name: String)

    /** Requests a control sequence's meaning. */
    public fun meaning(controlSequence: ControlSequence)

    /** Requests a control sequence's meaning by name. */
    public fun meaning(name: String)

    /** Requests a control sequence's value. */
    public fun value(controlSequence: ControlSequence)

    /** Requests a control sequence's value by name. */
    public fun value(name: String)

    /** Requests the file where a control sequence was first defined. */
    public fun origin(controlSequence: ControlSequence)

    /** Requests the file where a control sequence was first defined, by name. */
    public fun origin(name: String)

    /** Requests the source excerpt defining a control sequence. */
    public fun source(controlSequence: ControlSequence)

    /** Requests the source excerpt defining a control sequence, by name. */
    public fun source(name: String)

    /**
     * Requests both endpoints of an environment.
     *
     * @param name the environment's name.
     */
    public fun environmentEndpoints(name: String)

    /**
     * Requests a catalog of definitions.
     *
     * @param scope the catalog's source scope.
     * @param visibility the included visibility levels.
     * @param detail the amount of information per definition.
     * @param ignoredCommands exact control sequences to omit.
     * @param ignoredPatterns regular expressions matching names to omit.
     */
    public fun definitions(
        scope: DefinitionCatalogScope = DefinitionCatalogScope.SELECTED_COMPONENTS,
        visibility: DefinitionVisibility = DefinitionVisibility.USER_LEVEL,
        detail: DefinitionCatalogDetail = DefinitionCatalogDetail.MEANINGS,
        ignoredCommands: Set<ControlSequence> = emptySet(),
        ignoredPatterns: List<String> = emptyList(),
    )
}

/**
 * Configuration and queries available to LaTeX inspections.
 */
@Suppress("TooManyFunctions")
public interface LaTeXScope {
    /**
     * Selects the LaTeX document class.
     *
     * @param name the class's name.
     * @param options the class's options, in order.
     */
    public fun documentClass(
        name: String,
        vararg options: String,
    )

    /**
     * Loads a LaTeX package.
     *
     * @param name the package's name.
     * @param options the package's options, in order.
     */
    public fun usePackage(
        name: String,
        vararg options: String,
    )

    /**
     * Adds an inspection inside an environment.
     *
     * @param name the environment's name.
     */
    public fun environment(name: String)

    /**
     * Adds TeX code placed immediately before the inspected sequence.
     *
     * @param code the TeX source.
     */
    public fun before(code: String)

    /**
     * Adds TeX code placed immediately after the inspected sequence.
     *
     * @param code the TeX source.
     */
    public fun after(code: String)

    /**
     * Adds TeX code placed in the preamble.
     *
     * @param code the TeX source.
     */
    public fun otherCode(code: String)

    /** Places the inspection inside the document's preamble. */
    public fun preamble()

    /** Places the inspection before the document class is loaded. */
    public fun beforeClass()

    /**
     * Adds one exact TeX invocation argument.
     *
     * @param option the argument, without shell or whitespace splitting.
     */
    public fun texOption(option: String)

    /**
     * Selects the directory for temporary inspection files.
     *
     * @param directory the existing temporary directory.
     */
    public fun temporaryDirectory(directory: String)

    /** Requests all applicable facts about a control sequence. */
    public fun inspect(controlSequence: ControlSequence)

    /** Requests all applicable facts about a control sequence by name. */
    public fun inspect(name: String)

    /** Requests a control sequence's meaning. */
    public fun meaning(controlSequence: ControlSequence)

    /** Requests a control sequence's meaning by name. */
    public fun meaning(name: String)

    /** Requests a control sequence's value. */
    public fun value(controlSequence: ControlSequence)

    /** Requests a control sequence's value by name. */
    public fun value(name: String)

    /** Requests the file where a control sequence was first defined. */
    public fun origin(controlSequence: ControlSequence)

    /** Requests the file where a control sequence was first defined, by name. */
    public fun origin(name: String)

    /** Requests the source excerpt defining a control sequence. */
    public fun source(controlSequence: ControlSequence)

    /** Requests the source excerpt defining a control sequence, by name. */
    public fun source(name: String)

    /**
     * Requests both endpoints of an environment.
     *
     * @param name the environment's name.
     */
    public fun environmentEndpoints(name: String)

    /**
     * Requests the handler implementing a PGF key path.
     *
     * @param path the key path.
     * @param mode the handler-resolution mode.
     */
    public fun pgfKey(
        path: String,
        mode: PGFKeyMode = PGFKeyMode.COMMON,
    )

    /**
     * Requests a catalog of definitions.
     *
     * @param scope the catalog's source scope.
     * @param visibility the included visibility levels.
     * @param detail the amount of information per definition.
     * @param ignoredCommands exact control sequences to omit.
     * @param ignoredPatterns regular expressions matching names to omit.
     */
    public fun definitions(
        scope: DefinitionCatalogScope = DefinitionCatalogScope.SELECTED_COMPONENTS,
        visibility: DefinitionVisibility = DefinitionVisibility.USER_LEVEL,
        detail: DefinitionCatalogDetail = DefinitionCatalogDetail.MEANINGS,
        ignoredCommands: Set<ControlSequence> = emptySet(),
        ignoredPatterns: List<String> = emptyList(),
    )

    /**
     * Requests metadata about a package or document class.
     *
     * @param name the component's name.
     * @param componentKind the component's kind.
     */
    public fun componentMetadata(
        name: String,
        componentKind: ComponentKind,
    )
}

/**
 * Configuration and queries available to ConTeXt inspections.
 */
@Suppress("TooManyFunctions")
public interface ContextScope {
    /**
     * Loads a ConTeXt module.
     *
     * @param name the module's name.
     */
    public fun module(name: String)

    /**
     * Loads a ConTeXt environment file.
     *
     * @param name the environment file's name.
     */
    public fun environmentFile(name: String)

    /**
     * Loads a ConTeXt product file.
     *
     * @param name the product file's name.
     */
    public fun product(name: String)

    /**
     * Loads a ConTeXt component file.
     *
     * @param name the component file's name.
     */
    public fun component(name: String)

    /**
     * Adds an inspection inside an environment.
     *
     * @param name the environment's name.
     */
    public fun environment(name: String)

    /**
     * Adds TeX code placed immediately before the inspected sequence.
     *
     * @param code the TeX source.
     */
    public fun before(code: String)

    /**
     * Adds TeX code placed immediately after the inspected sequence.
     *
     * @param code the TeX source.
     */
    public fun after(code: String)

    /**
     * Adds TeX code placed before the document body.
     *
     * @param code the TeX source.
     */
    public fun otherCode(code: String)

    /**
     * Adds one exact TeX invocation argument.
     *
     * @param option the argument, without shell or whitespace splitting.
     */
    public fun texOption(option: String)

    /**
     * Selects the directory for temporary inspection files.
     *
     * @param directory the existing temporary directory.
     */
    public fun temporaryDirectory(directory: String)

    /** Requests all applicable facts about a control sequence. */
    public fun inspect(controlSequence: ControlSequence)

    /** Requests all applicable facts about a control sequence by name. */
    public fun inspect(name: String)

    /** Requests a control sequence's meaning. */
    public fun meaning(controlSequence: ControlSequence)

    /** Requests a control sequence's meaning by name. */
    public fun meaning(name: String)

    /** Requests a control sequence's value. */
    public fun value(controlSequence: ControlSequence)

    /** Requests a control sequence's value by name. */
    public fun value(name: String)

    /** Requests the file where a control sequence was first defined. */
    public fun origin(controlSequence: ControlSequence)

    /** Requests the file where a control sequence was first defined, by name. */
    public fun origin(name: String)

    /** Requests the source excerpt defining a control sequence. */
    public fun source(controlSequence: ControlSequence)

    /** Requests the source excerpt defining a control sequence, by name. */
    public fun source(name: String)

    /**
     * Requests both endpoints of an environment.
     *
     * @param name the environment's name.
     */
    public fun environmentEndpoints(name: String)

    /**
     * Requests a catalog of definitions.
     *
     * @param scope the catalog's source scope.
     * @param visibility the included visibility levels.
     * @param detail the amount of information per definition.
     * @param ignoredCommands exact control sequences to omit.
     * @param ignoredPatterns regular expressions matching names to omit.
     */
    public fun definitions(
        scope: DefinitionCatalogScope = DefinitionCatalogScope.SELECTED_COMPONENTS,
        visibility: DefinitionVisibility = DefinitionVisibility.USER_LEVEL,
        detail: DefinitionCatalogDetail = DefinitionCatalogDetail.MEANINGS,
        ignoredCommands: Set<ControlSequence> = emptySet(),
        ignoredPatterns: List<String> = emptyList(),
    )

    /**
     * Requests metadata about a ConTeXt product or component.
     *
     * @param name the component's name.
     * @param componentKind the component's kind.
     */
    public fun componentMetadata(
        name: String,
        componentKind: ComponentKind,
    )
}
