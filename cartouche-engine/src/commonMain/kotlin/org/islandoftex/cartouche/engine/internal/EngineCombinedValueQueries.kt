// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine.internal

import org.islandoftex.cartouche.InspectionFailureKind
import org.islandoftex.cartouche.InspectionSession
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.QueryResult
import org.islandoftex.cartouche.engine.controlSequence

/** Executes direct value queries through the combined guarded document. */
internal class EngineCombinedValueQueries(
    private val runner: EngineInspectionRunner,
) {
    /** Runs one combined value inspection after asset preparation succeeded. */
    fun value(
        session: InspectionSession,
        query: Query.Value,
        resolution: EngineAssetResolution,
    ): QueryResult =
        when (
            val outcome =
                runner.inspect(
                    target = EngineInspectionTarget(session, query, resolution),
                    features =
                        EngineInspectionFeatures(
                            options = EngineDocumentOptions(valueMode = EngineValueMode.COMBINED),
                        ),
                ) { parsed, execution ->
                    interpret(parsed, execution, query, resolution)
                }
        ) {
            is EngineInspectionOutcome.Failure -> {
                outcome.failure
            }

            is EngineInspectionOutcome.Success -> {
                when (val combined = outcome.value) {
                    is CombinedValueOutcome.Value -> {
                        combined.result
                    }

                    is CombinedValueOutcome.Fallback -> {
                        valueFromMeaning(session, query, resolution, combined.meaning)
                    }
                }
            }
        }

    /** Runs the focused value document for one classified meaning. */
    fun valueFromMeaning(
        session: InspectionSession,
        query: Query.Value,
        resolution: EngineAssetResolution,
        meaning: String,
    ): QueryResult =
        when {
            meaning == UNDEFINED_MEANING -> {
                undefinedFailure(query)
            }

            !EngineValueClassifier.supports(meaning) -> {
                runner.failure(
                    query,
                    InspectionFailureKind.NOT_FOUND,
                    NO_VALUE_MESSAGE,
                    null,
                )
            }

            else -> {
                val outcome =
                    runner.inspect(
                        target =
                            EngineInspectionTarget(
                                session = session,
                                query = query,
                                resolution = resolution,
                            ),
                    ) { parsed, execution ->
                        interpretValueDocument(parsed, execution, query, resolution)
                    }
                when (outcome) {
                    is EngineInspectionOutcome.Failure -> outcome.failure
                    is EngineInspectionOutcome.Success -> QueryResult.Value(query, outcome.value)
                }
            }
        }

    private fun interpret(
        parsed: EngineParsedOutput,
        execution: EngineExecution,
        query: Query.Value,
        resolution: EngineAssetResolution,
    ): EngineInspectionOutcome<CombinedValueOutcome> {
        val missingNumber = isFocusedMissingNumber(parsed, query, parsed.meaning)
        val failure =
            if (missingNumber) {
                runner.failure(
                    query,
                    InspectionFailureKind.NOT_FOUND,
                    NO_VALUE_MESSAGE,
                    parsed.exitCode,
                )
            } else {
                runner.failureFromParsed(query, parsed, resolution, execution.document)
            }
        return if (failure != null) {
            EngineInspectionOutcome.Failure(failure)
        } else {
            interpretMeaning(query, parsed.meaning, parsed.value)
        }
    }

    private fun isFocusedMissingNumber(
        parsed: EngineParsedOutput,
        query: Query.Value,
        meaning: String?,
    ): Boolean {
        val compileFailure =
            parsed.missingAssets.isEmpty() &&
                parsed.compileError?.contains("Missing number") == true
        val supported =
            meaning != null &&
                EngineValueClassifier.supportsCombinedValue(
                    query.controlSequence.name,
                    meaning,
                )
        return compileFailure && supported
    }

    private fun interpretMeaning(
        query: Query.Value,
        meaning: String?,
        value: String?,
    ): EngineInspectionOutcome<CombinedValueOutcome> =
        when {
            meaning == null -> {
                EngineInspectionOutcome.Failure(runner.malformedFailure(query))
            }

            meaning == UNDEFINED_MEANING -> {
                EngineInspectionOutcome.Failure(undefinedFailure(query))
            }

            !EngineValueClassifier.supports(meaning) -> {
                EngineInspectionOutcome.Failure(
                    runner.failure(
                        query,
                        InspectionFailureKind.NOT_FOUND,
                        NO_VALUE_MESSAGE,
                        null,
                    ),
                )
            }

            value != null -> {
                EngineInspectionOutcome.Success(
                    CombinedValueOutcome.Value(QueryResult.Value(query, value)),
                )
            }

            else -> {
                EngineInspectionOutcome.Success(CombinedValueOutcome.Fallback(meaning))
            }
        }

    private fun interpretValueDocument(
        parsed: EngineParsedOutput,
        execution: EngineExecution,
        query: Query.Value,
        resolution: EngineAssetResolution,
    ): EngineInspectionOutcome<String> {
        val missingNumber =
            parsed.missingAssets.isEmpty() &&
                parsed.compileError?.contains("Missing number") == true
        val failure =
            if (missingNumber) {
                runner.failure(
                    query,
                    InspectionFailureKind.NOT_FOUND,
                    NO_VALUE_MESSAGE,
                    parsed.exitCode,
                )
            } else {
                runner.failureFromParsed(query, parsed, resolution, execution.document)
            }
        val value = parsed.value
        return when {
            failure != null -> EngineInspectionOutcome.Failure(failure)
            value == null -> EngineInspectionOutcome.Failure(runner.malformedFailure(query))
            else -> EngineInspectionOutcome.Success(value)
        }
    }

    private fun undefinedFailure(query: Query<*>): QueryResult.Failure =
        runner.failure(
            query,
            InspectionFailureKind.NOT_FOUND,
            "The control sequence '${query.controlSequence}' is undefined.",
            null,
        )

    private sealed interface CombinedValueOutcome {
        data class Value(
            val result: QueryResult.Value,
        ) : CombinedValueOutcome

        data class Fallback(
            val meaning: String,
        ) : CombinedValueOutcome
    }

    private companion object {
        const val UNDEFINED_MEANING = "undefined"
        const val NO_VALUE_MESSAGE = "Given command sequence does not contain a value."
    }
}
