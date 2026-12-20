// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche

/**
 * A TeX control sequence inspected by Cartouche.
 *
 * The leading backslash is optional. Cartouche canonicalizes the name
 * so that `\section` and `section` compare and behave identically.
 * Backends may define additional portable lookup spellings, such as direct
 * numeric register operands; the transitional backend does not support them.
 */
public class ControlSequence private constructor(
    /** The canonical name, without a leading backslash. */
    public val name: String,
) {
    /** Compares control sequences by their canonical names. */
    override fun equals(other: Any?): Boolean =
        this === other ||
            (other is ControlSequence && name == other.name)

    /** Hashes the canonical name. */
    override fun hashCode(): Int = name.hashCode()

    /** Renders the sequence with its conventional leading backslash. */
    override fun toString(): String = "\\$name"

    /** Factory methods for control sequences. */
    public companion object {
        /**
         * Creates a control sequence from its TeX name.
         *
         * @param raw the name, with or without its leading backslash.
         * @return the canonical control sequence.
         * @throws IllegalArgumentException when the name is blank,
         *   contains whitespace or control characters, or contains another
         *   backslash.
         */
        public operator fun invoke(raw: String): ControlSequence = ControlSequence(canonicalize(raw))

        private fun canonicalize(raw: String): String {
            require(raw.isNotBlank()) {
                "A control sequence's name cannot be blank."
            }
            val canonical = raw.removePrefix("\\")
            require(canonical.isNotBlank()) {
                "A control sequence's name cannot be only a backslash."
            }
            require(canonical.none { it.isWhitespace() }) {
                "A control sequence's name cannot contain whitespace: '$raw'."
            }
            DomainValidation.requireControlSequenceName(
                canonical,
                "control sequence's name",
            )
            require('\\' !in canonical) {
                "A control sequence's name cannot contain a backslash: '$raw'."
            }
            require(
                canonical.length <= 1 ||
                    (canonical.first() != '#' && canonical.first() != '^'),
            ) {
                "A control sequence's name cannot begin with a reserved " +
                    "'#' or '^' modifier: '$raw'."
            }
            return canonical
        }
    }
}
