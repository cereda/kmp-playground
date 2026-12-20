// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cli

import org.islandoftex.cartouche.InspectionDiagnostic
import org.islandoftex.cartouche.InspectionFailureKind

private const val SUCCESS_CODE = 0
private const val SEMANTIC_FAILURE_CODE = 1
private const val USAGE_CODE = 2
private const val MISSING_ASSET_CODE = 3
private const val TOOL_FAILURE_CODE = 4

internal enum class ExitCode(
    val code: Int,
) {
    SUCCESS(SUCCESS_CODE),
    SEMANTIC_FAILURE(SEMANTIC_FAILURE_CODE),
    USAGE(USAGE_CODE),
    MISSING_ASSET(MISSING_ASSET_CODE),
    TOOL_FAILURE(TOOL_FAILURE_CODE),
    ;

    companion object {
        fun fromDiagnostics(diagnostics: Iterable<InspectionDiagnostic>): ExitCode {
            val kinds = diagnostics.map { it.kind }.toSet()
            return when {
                InspectionFailureKind.MISSING_ASSET in kinds -> MISSING_ASSET
                kinds.any { it in TOOL_FAILURE_KINDS } -> TOOL_FAILURE
                kinds.any { it in SEMANTIC_FAILURE_KINDS } -> SEMANTIC_FAILURE
                else -> SUCCESS
            }
        }
    }
}

internal class CliFailureException(
    val exitCode: ExitCode,
    override val message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

private val TOOL_FAILURE_KINDS =
    setOf(
        InspectionFailureKind.COMPILE_ERROR,
        InspectionFailureKind.TOOL_ERROR,
        InspectionFailureKind.MALFORMED_OUTPUT,
    )

private val SEMANTIC_FAILURE_KINDS =
    setOf(
        InspectionFailureKind.NOT_FOUND,
        InspectionFailureKind.UNSUPPORTED,
    )
