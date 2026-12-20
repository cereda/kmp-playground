// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine.assets

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

internal object AssetCandidateWriter {
    fun write(
        directory: Path,
        availability: List<AssetAvailability>,
        candidates: List<AssetCandidate>,
    ) {
        val text = render(availability, candidates)
        Files.writeString(directory.resolve("candidates.json"), text, StandardCharsets.UTF_8)
    }

    private fun render(
        availability: List<AssetAvailability>,
        candidates: List<AssetCandidate>,
    ): String =
        buildString {
            appendLine("{")
            appendLine("  \"schema\": \"cartouche-tex-engine-assets/1\",")
            appendLine("  \"availability\": [")
            availability.forEachIndexed { index, item ->
                appendAvailability(item, index == availability.lastIndex)
            }
            appendLine("  ],")
            appendLine("  \"observations\": [")
            candidates.forEachIndexed { index, candidate ->
                appendCandidate(candidate, index == candidates.lastIndex)
            }
            appendLine("  ]")
            appendLine("}")
        }

    private fun StringBuilder.appendAvailability(
        item: AssetAvailability,
        last: Boolean,
    ) {
        appendLine("    {")
        appendLine("      \"name\": ${item.name.asJsonString()},")
        appendLine("      \"available\": ${item.available}")
        appendLine(if (last) "    }" else "    },")
    }

    private fun StringBuilder.appendCandidate(
        candidate: AssetCandidate,
        last: Boolean,
    ) {
        appendLine("    {")
        appendLine("      \"engine\": ${candidate.engine.name.asJsonString()},")
        appendLine("      \"target\": ${candidate.target.name.lowercase().asJsonString()},")
        appendLine("      \"kind\": ${candidate.kind.name.asJsonString()},")
        appendLine("      \"request\": ${candidate.request.asJsonString()},")
        appendOutcome(candidate.outcome)
        appendLine(if (last) "    }" else "    },")
    }

    private fun StringBuilder.appendOutcome(outcome: AssetOutcome) {
        when (outcome) {
            is AssetOutcome.Text -> {
                appendLine("      \"result\": \"text\",")
                appendLine("      \"text\": ${outcome.text.asJsonString()}")
            }

            is AssetOutcome.Origin -> {
                appendLine("      \"result\": \"origin\",")
                appendLine("      \"file\": ${outcome.fileName.asJsonString()}")
            }

            is AssetOutcome.Source -> {
                appendLine("      \"result\": \"source\",")
                appendLine("      \"file\": ${outcome.fileName.asJsonString()},")
                appendLine("      \"line\": ${outcome.line},")
                appendLine("      \"text\": ${outcome.text.asJsonString()}")
            }

            is AssetOutcome.Failure -> {
                appendLine("      \"result\": \"failure\",")
                appendLine("      \"failureKind\": ${outcome.kind.name.asJsonString()},")
                if (outcome.exitCode != null) {
                    appendLine("      \"exitCode\": ${outcome.exitCode}")
                } else {
                    appendLine("      \"exitCode\": null")
                }
            }
        }
    }
}

private fun String.asJsonString(): String =
    buildString {
        append('"')
        this@asJsonString.forEach { character ->
            when (character) {
                '"' -> {
                    append("\\\"")
                }

                '\\' -> {
                    append("\\\\")
                }

                '\b' -> {
                    append("\\b")
                }

                '\u000C' -> {
                    append("\\f")
                }

                '\n' -> {
                    append("\\n")
                }

                '\r' -> {
                    append("\\r")
                }

                '\t' -> {
                    append("\\t")
                }

                else -> {
                    if (character.code < CONTROL_CHARACTER_LIMIT) {
                        append("\\u")
                        append(
                            character.code.toString(HEX_RADIX).padStart(JSON_CODE_WIDTH, JSON_CODE_PAD),
                        )
                    } else {
                        append(character)
                    }
                }
            }
        }
        append('"')
    }

private const val CONTROL_CHARACTER_LIMIT = 0x20
private const val JSON_CODE_WIDTH = 4
private const val JSON_CODE_PAD = '0'
private const val HEX_RADIX = 16
