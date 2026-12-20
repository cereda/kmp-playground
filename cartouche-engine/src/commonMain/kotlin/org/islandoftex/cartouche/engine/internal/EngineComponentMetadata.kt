// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine.internal

import org.islandoftex.cartouche.ComponentKind

/** The public metadata recovered from one component declaration. */
internal data class EngineComponentMetadata(
    val version: String?,
    val date: String?,
    val description: String?,
)

/** Reads metadata from LaTeX and ConTeXt component declarations. */
internal object EngineComponentMetadataParser {
    /** Parses one component declaration, or returns `null` when malformed. */
    @Suppress("ReturnCount")
    fun parse(
        text: String,
        name: String,
        componentKind: ComponentKind,
    ): EngineComponentMetadata? =
        when (componentKind) {
            ComponentKind.PRODUCT -> {
                if (hasContextDeclaration(text, name, "product")) {
                    EMPTY_METADATA
                } else {
                    null
                }
            }

            ComponentKind.COMPONENT -> {
                if (hasContextDeclaration(text, name, "component")) {
                    EMPTY_METADATA
                } else {
                    null
                }
            }

            ComponentKind.PACKAGE -> {
                declarationSuffix(text, name, "Package")?.let(::parseSuffix)
            }

            ComponentKind.CLASS -> {
                declarationSuffix(text, name, "Class")?.let(::parseSuffix)
            }
        }

    private fun hasContextDeclaration(
        text: String,
        name: String,
        command: String,
    ): Boolean {
        val masked = EngineSourceMasking.mask(text.lines()).joinToString("\n")
        val escaped = Regex.escape(name)
        val declaration =
            Regex(
                "\\\\start$command(?![A-Za-z@])" +
                    "(?:\\s*\\[\\s*$escaped\\s*\\]|\\s+$escaped(?=\\s|$))",
            )
        return declaration.containsMatchIn(masked)
    }

    private fun declarationSuffix(
        text: String,
        name: String,
        command: String,
    ): String? {
        val masked = EngineSourceMasking.mask(text.lines()).joinToString("\n")
        val declaration =
            Regex(
                "\\\\Provides$command(?![A-Za-z@])\\s*\\{\\s*" +
                    Regex.escape(name) +
                    "\\s*\\}",
            ).find(masked)
        return declaration?.let { match -> masked.substring(match.range.last + 1) }
    }

    private fun parseSuffix(suffix: String): EngineComponentMetadata? {
        val identificationStart = suffix.indexOfFirst { character -> !character.isWhitespace() }
        return if (identificationStart < 0 || suffix[identificationStart] != '[') {
            EMPTY_METADATA
        } else {
            balancedIdentification(suffix, identificationStart)?.let(::parseIdentification)
        }
    }

    private fun balancedIdentification(
        text: String,
        startIndex: Int,
    ): String? {
        val depth = EngineIdentificationDepth()
        var index = startIndex + 1
        while (index < text.length) {
            val character = text[index]
            if (character == '\\') {
                index += 1
            } else if (depth.consume(character)) {
                return text.substring(startIndex + 1, index)
            }
            index += 1
        }
        return null
    }

    private fun parseIdentification(rawFields: String): EngineComponentMetadata {
        val fields = rawFields.trim().split(WHITESPACE).filter { field -> field.isNotEmpty() }
        var cursor = 0
        val date =
            fields.getOrNull(cursor)?.takeIf { field -> DATE.matches(field) }?.also {
                cursor += 1
            }
        val version =
            fields
                .getOrNull(cursor)
                ?.takeIf { field -> VERSION.matches(field) }
                ?.also {
                    cursor += 1
                }?.removePrefix("v")
        val description =
            fields
                .drop(cursor)
                .joinToString(" ")
                .trim()
                .ifEmpty { null }
        return EngineComponentMetadata(
            version = version,
            date = date,
            description = description,
        )
    }
}

private data class EngineIdentificationDepth(
    var squareDepth: Int = 1,
    var braceDepth: Int = 0,
) {
    fun consume(character: Char): Boolean =
        when (character) {
            '{' -> {
                braceDepth += 1
                false
            }

            '}' -> {
                braceDepth = (braceDepth - 1).coerceAtLeast(0)
                false
            }

            '[' -> {
                if (braceDepth == 0) squareDepth += 1
                false
            }

            ']' -> {
                closeSquare()
            }

            else -> {
                false
            }
        }

    private fun closeSquare(): Boolean {
        if (braceDepth > 0) {
            return false
        }
        squareDepth -= 1
        return squareDepth == 0
    }
}

private val EMPTY_METADATA =
    EngineComponentMetadata(
        version = null,
        date = null,
        description = null,
    )
private val WHITESPACE = Regex("\\s+")
private val DATE = Regex("\\d{4}[-/]\\d{2}[-/]\\d{2}")
private val VERSION = Regex("v?[0-9][A-Za-z0-9.+:-]*")
