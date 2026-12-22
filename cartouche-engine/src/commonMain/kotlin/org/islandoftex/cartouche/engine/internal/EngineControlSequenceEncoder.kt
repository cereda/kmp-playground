// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine.internal

/** The encoded form of one control-sequence name. */
internal data class EngineEncodedControlSequence(
    /** The unique macro that expands to the sequence's name. */
    val nameMacro: String,
    /** The unique macro that expands to the sequence's meaning. */
    val meaningMacro: String,
    /** The unique macro that expands to the sequence's value. */
    val valueMacro: String,
    /** The unique macro that expands to the sequence's string spelling when requested. */
    val expectedMacro: String?,
    /** The generated source that defines the request macros safely. */
    val source: String,
)

private data class EngineEncodingParts(
    val characters: List<EngineEncodingCharacter>,
    val macroIdentifier: String,
    val macros: EngineEncodingMacros,
    val bodies: EngineEncodingBodies,
)

private data class EngineEncodingMacros(
    val name: String,
    val meaning: String,
    val value: String,
    val expected: String,
    val restore: String,
)

private data class EngineEncodingBodies(
    val name: String,
    val meaning: String,
    val value: String,
)

private data class EngineEncodingCharacter(
    val character: Char,
    val category: Int,
)

/** Encodes a public control-sequence name into safe TeX source. */
internal object EngineControlSequenceEncoder {
    /** Whether one name can denote a single portable TeX control sequence. */
    fun supports(name: String): Boolean =
        name.isNotEmpty() &&
            name.none { it.isWhitespace() || it.isISOControl() } &&
            '{' !in name &&
            '}' !in name &&
            '\\' !in name

    /** Whether one name is a valid direct numeric TeX register operand. */
    fun isRegisterAlias(name: String): Boolean =
        REGISTER_ALIAS.matchEntire(name)?.groupValues?.get(1)?.toLongOrNull()?.let { number ->
            number <= MAX_REGISTER_NUMBER
        } == true

    /**
     * Encodes one control-sequence name for one request.
     *
     * The generated source temporarily gives punctuation category 12 and
     * letters category 11. This prevents `%`, `#`, `^`, and similar
     * characters from changing the generated document's syntax. The
     * original catcodes are restored immediately after the request-specific
     * helper macros have captured the name.
     */
    fun encode(
        name: String,
        identifier: String,
        includeExpectedString: Boolean = false,
    ): EngineEncodedControlSequence {
        require(supports(name)) { "The control-sequence name is not portable TeX source." }
        require(identifier.isNotEmpty()) { "The protocol identifier cannot be empty." }
        val directCharacter = directAsciiCharacter(name)
        val macroIdentifier = alphabeticIdentifier(identifier)
        val macros =
            EngineEncodingMacros(
                name = "\\cartouchename$macroIdentifier",
                meaning = "\\cartouchemeaning$macroIdentifier",
                value = "\\cartouchevalue$macroIdentifier",
                expected = "\\cartoucheexpected$macroIdentifier",
                restore = "\\cartoucherestore$macroIdentifier",
            )
        val parts =
            EngineEncodingParts(
                characters = encodingCharacters(name, directCharacter),
                macroIdentifier = macroIdentifier,
                macros = macros,
                bodies = encodingBodies(name, directCharacter),
            )
        return EngineEncodedControlSequence(
            nameMacro = macros.name,
            meaningMacro = macros.meaning,
            valueMacro = macros.value,
            expectedMacro = macros.expected.takeIf { includeExpectedString },
            source = encodedSource(parts, name, includeExpectedString),
        )
    }

    private fun encodingCharacters(
        name: String,
        directCharacter: Char?,
    ): List<EngineEncodingCharacter> =
        when {
            directCharacter != null -> {
                listOf(
                    EngineEncodingCharacter(
                        character = directCharacter,
                        category =
                            if (directCharacter.isAsciiLetter()) {
                                LETTER_CATEGORY
                            } else {
                                OTHER_CATEGORY
                            },
                    ),
                )
            }

            name.length == 1 -> {
                emptyList()
            }

            else -> {
                adjustableCharacters(name)
            }
        }

    private fun encodingBodies(
        name: String,
        directCharacter: Char?,
    ): EngineEncodingBodies =
        EngineEncodingBodies(
            name = encodingNameBody(name, directCharacter),
            meaning = encodingMeaningBody(name),
            value = encodingValueBody(name),
        )

    private fun encodingNameBody(
        name: String,
        directCharacter: Char?,
    ): String =
        directCharacter?.toString()
            ?: "\\expandafter\\detokenize\\expandafter" +
            "{\\csname $name\\endcsname}"

    private fun encodingMeaningBody(name: String): String =
        if (isRegisterAlias(name) || name.length == 1) {
            "\\meaning\\$name"
        } else {
            "\\ifcsname $name\\endcsname" +
                "\\expandafter\\meaning\\csname $name\\endcsname\\else undefined\\fi"
        }

    private fun encodingValueBody(name: String): String =
        if (isRegisterAlias(name) || name.length == 1) {
            "\\the\\$name"
        } else {
            "\\expandafter\\the\\csname $name\\endcsname"
        }

    private fun encodedSource(
        parts: EngineEncodingParts,
        name: String,
        includeExpectedString: Boolean,
    ): String =
        buildString {
            parts.characters.forEachIndexed { index, character ->
                appendLine(
                    "\\edef\\cartoucheoldcatcode${parts.macroIdentifier}${alphabeticIndex(index)}" +
                        "{\\the\\catcode${numericConstant(character.character)}}",
                )
            }
            parts.characters.forEach { character ->
                appendLine(
                    "\\catcode${numericConstant(character.character)}=${character.category}",
                )
            }
            appendLine("\\def${parts.macros.name}{${parts.bodies.name}}")
            appendLine("\\def${parts.macros.meaning}{${parts.bodies.meaning}}")
            appendLine("\\def${parts.macros.value}{${parts.bodies.value}}")
            if (includeExpectedString) {
                appendLine(
                    "\\edef${parts.macros.expected}" +
                        "{\\expandafter\\string\\csname $name\\endcsname}",
                )
            }
            appendLine("\\def${parts.macros.restore}{")
            parts.characters.forEachIndexed { index, character ->
                appendLine(
                    "\\catcode${numericConstant(character.character)}=" +
                        "\\cartoucheoldcatcode${parts.macroIdentifier}${alphabeticIndex(index)}",
                )
            }
            appendLine("}")
            appendLine(parts.macros.restore)
        }.trimEnd()

    private fun adjustableCharacters(name: String): List<EngineEncodingCharacter> =
        name
            .asSequence()
            .filter { character ->
                character.code in ASCII_PRINTABLE..ASCII_MAXIMUM
            }.distinct()
            .sortedBy { it.code }
            .map { character ->
                EngineEncodingCharacter(
                    character = character,
                    category = if (character.isLetter()) LETTER_CATEGORY else OTHER_CATEGORY,
                )
            }.toList()

    private fun directAsciiCharacter(name: String): Char? =
        name.singleOrNull()?.takeIf { character ->
            character.code in ASCII_PRINTABLE..ASCII_MAXIMUM
        }

    private fun Char.isAsciiLetter(): Boolean = this in 'A'..'Z' || this in 'a'..'z'

    /** Converts an arbitrary identifier into letters that TeX accepts in a control word. */
    fun alphabeticIdentifier(identifier: String): String =
        buildString {
            identifier.forEach { character ->
                var remaining = character.code
                repeat(IDENTIFIER_ALPHABET_WIDTH) { position ->
                    val divisor = alphabetDivisor(position)
                    append(('a' + (remaining / divisor) % ALPHABET_BASE))
                }
            }
        }

    private fun alphabetDivisor(position: Int): Int =
        when (position) {
            0 -> ALPHABET_DIVISOR_HIGH
            1 -> ALPHABET_DIVISOR_MIDDLE
            2 -> ALPHABET_BASE
            else -> 1
        }

    private fun alphabeticIndex(index: Int): String {
        var remaining = index
        val result = StringBuilder()
        do {
            result.append(('a' + remaining % ALPHABET_BASE))
            remaining /= ALPHABET_BASE
        } while (remaining > 0)
        return result.reverse().toString()
    }

    private fun numericConstant(character: Char): String =
        if (character == '`') {
            "``"
        } else {
            "`" + escapedNumericCharacter(character)
        }

    private fun escapedNumericCharacter(character: Char): String =
        if (character in ESCAPED_NUMERIC_CHARACTERS) {
            "\\$character"
        } else {
            character.toString()
        }

    private fun Char.isLetter(): Boolean = this in 'A'..'Z' || this in 'a'..'z' || this == '@'

    private fun Char.isISOControl(): Boolean = code < ASCII_PRINTABLE || code == ASCII_DELETE

    private val ESCAPED_NUMERIC_CHARACTERS =
        setOf('%', '#', '^', '$', '&', '{', '}', '~', '_')
    private val REGISTER_ALIAS = Regex("^(?:count|dimen|skip|muskip)([0-9]+)$")

    private const val ASCII_PRINTABLE = 0x20
    private const val ASCII_MAXIMUM = 0x7E
    private const val ASCII_DELETE = 0x7F
    private const val MAX_REGISTER_NUMBER = 32_767L
    private const val LETTER_CATEGORY = 11
    private const val OTHER_CATEGORY = 12
    private const val ALPHABET_BASE = 26
    private const val ALPHABET_DIVISOR_HIGH = 17_576
    private const val ALPHABET_DIVISOR_MIDDLE = 676
    private const val IDENTIFIER_ALPHABET_WIDTH = 4
}
