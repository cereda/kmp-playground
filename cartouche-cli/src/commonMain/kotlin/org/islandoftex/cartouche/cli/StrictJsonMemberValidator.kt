// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cli

import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

internal class DuplicateJsonMemberException(
    val memberName: String,
) : Exception("Duplicate JSON member: '$memberName'.")

internal class JsonNestingLimitException(
    val maximumDepth: Int,
) : Exception("JSON nesting exceeds the maximum depth of $maximumDepth.")

internal object StrictJsonMemberValidator {
    fun validate(text: String) {
        Scanner(text).scan()
    }
}

private class Scanner(
    private val text: String,
) {
    private var index = 0

    fun scan() {
        skipWhitespace()
        if (index < text.length) {
            scanValue(depth = 0)
        }
    }

    private fun scanValue(depth: Int) {
        skipWhitespace()
        when (peek()) {
            '{' -> scanObject(depth + 1)
            '[' -> scanArray(depth + 1)
            '"' -> scanString()
            else -> scanScalar()
        }
    }

    private fun scanObject(depth: Int) {
        checkNestingDepth(depth)
        index += 1
        val members = mutableSetOf<String>()
        while (index < text.length && scanObjectMember(members, depth)) {
            // Continue through the next member.
        }
    }

    private fun scanObjectMember(
        members: MutableSet<String>,
        depth: Int,
    ): Boolean {
        skipWhitespace()
        return when (peek()) {
            '}' -> {
                index += 1
                false
            }

            else -> {
                scanObjectEntry(members, depth)
            }
        }
    }

    private fun scanObjectEntry(
        members: MutableSet<String>,
        depth: Int,
    ): Boolean {
        var valid = false
        val encodedName = scanString()
        if (encodedName != null) {
            val memberName = Json.decodeFromString<String>(encodedName)
            if (!members.add(memberName)) {
                throw DuplicateJsonMemberException(memberName)
            }
            skipWhitespace()
            if (peek() == ':') {
                index += 1
                scanValue(depth)
                skipWhitespace()
                valid =
                    when (peek()) {
                        ',' -> {
                            index += 1
                            true
                        }

                        '}' -> {
                            index += 1
                            false
                        }

                        else -> {
                            false
                        }
                    }
            }
        }
        return valid
    }

    private fun scanArray(depth: Int) {
        checkNestingDepth(depth)
        index += 1
        while (index < text.length && scanArrayElement(depth)) {
            // Continue through the next element.
        }
    }

    private fun scanArrayElement(depth: Int): Boolean {
        skipWhitespace()
        if (peek() == ']') {
            index += 1
            return false
        }
        scanValue(depth)
        skipWhitespace()
        return when (peek()) {
            ',' -> {
                index += 1
                true
            }

            ']' -> {
                index += 1
                false
            }

            else -> {
                false
            }
        }
    }

    private fun scanString(): String? {
        if (peek() != '"') {
            return null
        }
        val start = index
        var result: String? = null
        index += 1
        while (index < text.length) {
            val character = text[index]
            index += 1
            if (character == '\\') {
                index += 1
            } else if (character == '"') {
                result = text.substring(start, index)
                break
            }
        }
        return result
    }

    private fun scanScalar() {
        while (index < text.length) {
            val character = text[index]
            if (character.isWhitespace() || isScalarTerminator(character)) {
                return
            }
            index += 1
        }
    }

    private fun checkNestingDepth(depth: Int) {
        if (depth > MAX_NESTING_DEPTH) {
            throw JsonNestingLimitException(MAX_NESTING_DEPTH)
        }
    }

    private fun skipWhitespace() {
        while (index < text.length && text[index].isWhitespace()) {
            index += 1
        }
    }

    private fun peek(): Char? = text.getOrNull(index)

    private fun isScalarTerminator(character: Char): Boolean = character == ',' || character == ']' || character == '}'
}

private const val MAX_NESTING_DEPTH = 64
