// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche

/**
 * The ordered answers to a batch of queries.
 *
 * @property session the session under which the queries ran.
 * @property results one answer per query, in query order.
 */
public data class QueryReport(
    public val session: InspectionSession,
    public val results: List<QueryResult>,
) {
    /** Every top-level failed query in the report. */
    public val failures: List<QueryResult.Failure>
        get() = results.filterIsInstance<QueryResult.Failure>()

    /** Every diagnostic reported by a top-level or composite failure. */
    public val diagnostics: List<InspectionDiagnostic>
        get() =
            buildList {
                results.forEach { result ->
                    when (result) {
                        is QueryResult.Failure -> {
                            add(result.diagnostic)
                        }

                        is QueryResult.Inspect -> {
                            addFactDiagnostics(result)
                        }

                        is QueryResult.EnvironmentEndpoints -> {
                            addFactDiagnostics(result.begin)
                            addFactDiagnostics(result.end)
                        }

                        is QueryResult.PGFKey -> {
                            addFactDiagnostics(result)
                        }

                        else -> {}
                    }
                }
            }

    /** Whether any result contains an actual fact failure. */
    public val hasFailure: Boolean = results.any { it.hasFailure }
}

private fun MutableList<InspectionDiagnostic>.addFactDiagnostics(result: QueryResult.Inspect) {
    listOf(result.meaning, result.value, result.origin, result.source).forEach { fact ->
        if (fact is FactResult.Failure) {
            add(fact.diagnostic)
        }
    }
}

private fun MutableList<InspectionDiagnostic>.addFactDiagnostics(result: QueryResult.EnvironmentEndpoint) {
    listOf(result.meaning, result.origin, result.source).forEach { fact ->
        if (fact is FactResult.Failure) {
            add(fact.diagnostic)
        }
    }
}

private fun MutableList<InspectionDiagnostic>.addFactDiagnostics(result: QueryResult.PGFKey) {
    listOf(result.meaning, result.origin, result.source).forEach { fact ->
        if (fact is FactResult.Failure) {
            add(fact.diagnostic)
        }
    }
}
