// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cli

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.islandoftex.cartouche.FactResult
import org.islandoftex.cartouche.InspectionFailureKind
import org.islandoftex.cartouche.InspectionSession
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.QueryResult

/** Exact query identity for invocation-scoped memoization. */
internal data class InvocationQueryKey(
    val backend: BackendChoice,
    val session: InspectionSession,
    val query: Query<*>,
)

/** Mirrors the persistent cache policy for deterministic answers. */
internal fun memoizableQueryResult(result: QueryResult): Boolean =
    when (result) {
        is QueryResult.Failure -> {
            result.diagnostic.kind == InspectionFailureKind.NOT_FOUND
        }

        is QueryResult.Inspect -> {
            memoizableFacts(result.meaning, result.value, result.origin, result.source)
        }

        is QueryResult.EnvironmentEndpoints -> {
            memoizableFacts(
                result.begin.meaning,
                result.begin.origin,
                result.begin.source,
                result.end.meaning,
                result.end.origin,
                result.end.source,
            )
        }

        is QueryResult.PGFKey -> {
            memoizableFacts(result.meaning, result.origin, result.source)
        }

        else -> {
            true
        }
    }

private fun memoizableFacts(vararg facts: FactResult<*>): Boolean =
    facts.all { fact ->
        fact !is FactResult.Failure ||
            fact.diagnostic.kind == InspectionFailureKind.NOT_FOUND
    }

/**
 * In-memory, exact-key query memoization scoped to one CLI invocation.
 *
 * Identical in-flight requests share one execution; completed deterministic
 * answers are reused for the lifetime of the invocation. Different sessions
 * or queries remain distinct, and process failures are never cached.
 */
internal class InvocationQueryMemo(
    private val scope: CoroutineScope,
) {
    private sealed interface Lookup {
        data class Completed(
            val result: QueryResult,
        ) : Lookup

        data class Pending(
            val deferred: Deferred<QueryResult>,
        ) : Lookup
    }

    private val mutex = Mutex()
    private val completed = mutableMapOf<InvocationQueryKey, QueryResult>()
    private val inFlight = mutableMapOf<InvocationQueryKey, Deferred<QueryResult>>()

    /** Returns a cached answer or runs [loader], sharing an in-flight execution. */
    suspend fun execute(
        key: InvocationQueryKey,
        loader: suspend () -> QueryResult,
    ): QueryResult =
        when (val lookup = lookup(key, loader)) {
            is Lookup.Completed -> {
                lookup.result
            }

            is Lookup.Pending -> {
                awaitPending(key, lookup.deferred)
            }
        }

    private suspend fun lookup(
        key: InvocationQueryKey,
        loader: suspend () -> QueryResult,
    ): Lookup =
        mutex.withLock {
            completed[key]?.let { result -> Lookup.Completed(result) }
                ?: inFlight[key]?.let { deferred -> Lookup.Pending(deferred) }
                ?: run {
                    val deferred =
                        scope.async(
                            context = platformIoDispatcher,
                            start = CoroutineStart.LAZY,
                        ) {
                            loader()
                        }
                    inFlight[key] = deferred
                    deferred.start()
                    Lookup.Pending(deferred)
                }
        }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun awaitPending(
        key: InvocationQueryKey,
        deferred: Deferred<QueryResult>,
    ): QueryResult =
        try {
            val result = deferred.await()
            mutex.withLock {
                if (memoizableQueryResult(result)) {
                    completed[key] = result
                }
                if (inFlight[key] === deferred) {
                    inFlight.remove(key)
                }
            }
            result
        } catch (failure: Throwable) {
            mutex.withLock {
                if (inFlight[key] === deferred) {
                    inFlight.remove(key)
                }
            }
            throw failure
        }
}
