// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche

/** Validates names and options before they reach a backend's grammar. */
internal object DomainValidation {
    /** Validates a control-sequence name. */
    fun requireControlSequenceName(
        value: String,
        description: String,
    ) {
        require(value.none { it.isControlCharacter() }) {
            "A $description cannot contain control characters: '$value'."
        }
    }

    /** Validates a class, package, or environment name. */
    fun requireName(
        value: String,
        description: String,
    ) {
        require(value.isNotBlank()) {
            "A $description cannot be blank."
        }
        require(value.none { it.isWhitespace() }) {
            "A $description cannot contain whitespace: '$value'."
        }
        require(value.none { it.isControlCharacter() }) {
            "A $description cannot contain control characters: '$value'."
        }
        require(value.none { it in UNSAFE_NAME_CHARACTERS }) {
            "A $description contains a character that cannot be represented safely: '$value'."
        }
    }

    /** Validates a plain-TeX input path. */
    fun requireFileName(
        value: String,
        description: String,
    ) {
        require(value.isNotBlank()) {
            "A $description cannot be blank."
        }
        require(value.none { it.isWhitespace() }) {
            "A $description cannot contain whitespace: '$value'."
        }
        require(value.none { it.isControlCharacter() }) {
            "A $description cannot contain control characters: '$value'."
        }
        require(value.none { it in UNSAFE_FILE_CHARACTERS }) {
            "A $description contains a character that cannot be represented safely: '$value'."
        }
    }

    /** Validates one option in an ordered option list. */
    fun requireOption(
        value: String,
        description: String,
    ) {
        require(value.isNotBlank()) {
            "A $description cannot be blank."
        }
        require(value.none { it.isControlCharacter() }) {
            "A $description cannot contain control characters."
        }
        require(value.none { it in UNSAFE_OPTION_CHARACTERS }) {
            "A $description contains a character that cannot be represented safely: '$value'."
        }
    }

    /** Validates caller-supplied TeX source. */
    fun requireCode(
        value: String,
        description: String,
    ) {
        require(value.isNotBlank()) {
            "A $description cannot be blank."
        }
        require(value.none { it.isControlCharacter() && it !in ALLOWED_CODE_CONTROL_CHARACTERS }) {
            "A $description cannot contain unsupported control characters."
        }
    }
}

private const val UNSAFE_NAME_CHARACTERS = "{}[],\\%#^&$="
private const val UNSAFE_FILE_CHARACTERS = "{}[],\\%#^&$"
private const val UNSAFE_OPTION_CHARACTERS = ",]%"
private val ALLOWED_CODE_CONTROL_CHARACTERS = setOf('\t', '\n', '\r')

private fun Char.isControlCharacter(): Boolean = isISOControl()
