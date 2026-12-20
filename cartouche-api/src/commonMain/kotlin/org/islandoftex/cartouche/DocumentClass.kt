// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche

/**
 * The LaTeX document class used by an inspection.
 *
 * @property name the class name.
 * @property options the class options, in the order the caller gave
 *   them.
 */
public data class DocumentClass(
    public val name: String,
    public val options: List<String>,
) {
    init {
        DomainValidation.requireName(name, "document class's name")
        options.forEach { option ->
            DomainValidation.requireOption(option, "document class's option")
        }
    }

    /**
     * Creates a document class with ordered options.
     *
     * @param name the class name.
     * @param options the class options.
     */
    public constructor(
        name: String,
        vararg options: String,
    ) : this(name, options.toList())

    /** Factory methods for document classes. */
    public companion object {
        /**
         * Creates a document class with ordered options.
         *
         * @param name the class name.
         * @param options the class options.
         * @return the document class.
         */
        public fun of(
            name: String,
            vararg options: String,
        ): DocumentClass = DocumentClass(name, options.toList())
    }
}
