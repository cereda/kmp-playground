// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche

/**
 * A file or package loaded before an inspection.
 *
 * The target requirement `T` determines which inspection scopes accept the
 * dependency. Common target requirements are expressed with [TeXTarget];
 * target-specific dependencies use the corresponding sealed target subtype.
 */
public sealed interface TeXDependency<in T : TeXTarget> {
    /** The dependency's name as the selected format spells it. */
    public val name: String
}

/**
 * A plain-TeX input file.
 *
 * @property name the file name passed to TeX's input operation.
 */
public data class InputDependency(
    override val name: String,
) : TeXDependency<TeXTarget.Plain> {
    init {
        DomainValidation.requireFileName(name, "input dependency's name")
    }
}

/**
 * A LaTeX package loaded before an inspection.
 *
 * @property name the package name.
 * @property options the package options, in the order the caller gave
 *   them.
 */
public data class PackageDependency(
    override val name: String,
    public val options: List<String>,
) : TeXDependency<TeXTarget.LaTeX> {
    init {
        DomainValidation.requireName(name, "package dependency's name")
        options.forEach { option ->
            DomainValidation.requireOption(option, "package dependency's option")
        }
    }

    /**
     * Creates a package dependency with ordered options.
     *
     * @param name the package name.
     * @param options the package options, in order.
     */
    public constructor(
        name: String,
        vararg options: String,
    ) : this(name, options.toList())

    /** Factory methods for package dependencies. */
    public companion object {
        /**
         * Creates a package dependency with ordered options.
         *
         * @param name the package name.
         * @param options the package options, in order.
         * @return the package dependency.
         */
        public fun of(
            name: String,
            vararg options: String,
        ): PackageDependency = PackageDependency(name, options.toList())
    }
}

/**
 * A ConTeXt module loaded before an inspection.
 *
 * @property name the module name passed to `\usemodule`.
 */
public data class ModuleDependency(
    override val name: String,
) : TeXDependency<TeXTarget.Context> {
    init {
        DomainValidation.requireName(name, "module dependency's name")
    }
}

/**
 * A ConTeXt environment file loaded before an inspection.
 *
 * @property name the environment file name passed to `\environment`.
 */
public data class EnvironmentFileDependency(
    override val name: String,
) : TeXDependency<TeXTarget.Context> {
    init {
        DomainValidation.requireFileName(name, "environment file dependency's name")
    }
}

/**
 * A ConTeXt product file loaded before an inspection.
 *
 * @property name the product file name passed to `\product`.
 */
public data class ProductDependency(
    override val name: String,
) : TeXDependency<TeXTarget.Context> {
    init {
        DomainValidation.requireFileName(name, "product dependency's name")
    }
}

/**
 * A ConTeXt component file loaded before an inspection.
 *
 * @property name the component file name passed to `\component`.
 */
public data class ComponentDependency(
    override val name: String,
) : TeXDependency<TeXTarget.Context> {
    init {
        DomainValidation.requireFileName(name, "component dependency's name")
    }
}
