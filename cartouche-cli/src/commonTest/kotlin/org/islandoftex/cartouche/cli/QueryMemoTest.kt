// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cli

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.supervisorScope
import org.islandoftex.cartouche.ControlSequence
import org.islandoftex.cartouche.FactResult
import org.islandoftex.cartouche.InspectionDiagnostic
import org.islandoftex.cartouche.InspectionFailureKind
import org.islandoftex.cartouche.InspectionSession
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.QueryResult
import org.islandoftex.cartouche.TeXTarget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class QueryMemoTest {
    private val session = InspectionSession(TeXTarget.Plain())
    private val key =
        InvocationQueryKey(
            BackendChoice.TEXDEF,
            session,
            Query.Meaning(ControlSequence("section")),
        )

    @Test
    fun `memo caches deterministic results and shares in-flight work`() =
        runBlocking {
            val memo = InvocationQueryMemo(this)
            var calls = 0

            val results =
                coroutineScope {
                    listOf(
                        async {
                            memo.execute(key) {
                                calls++
                                runBlocking { delay(20) }
                                QueryResult.Meaning(Query.Meaning(ControlSequence("section")), "one")
                            }
                        },
                        async {
                            memo.execute(key) {
                                calls++
                                runBlocking { delay(20) }
                                QueryResult.Meaning(Query.Meaning(ControlSequence("section")), "two")
                            }
                        },
                    ).awaitAll()
                }

            assertEquals(1, calls)
            assertEquals("one", assertIs<QueryResult.Meaning>(results[0]).text)
            assertEquals("one", assertIs<QueryResult.Meaning>(results[1]).text)

            val repeated =
                memo.execute(key) {
                    calls++
                    error("should not rerun")
                }
            assertEquals("one", assertIs<QueryResult.Meaning>(repeated).text)
            assertEquals(1, calls)
        }

    @Test
    fun `memo separates different sessions backends and queries`() =
        runBlocking {
            val memo = InvocationQueryMemo(this)
            var calls = 0
            val otherQuery = Query.Meaning(ControlSequence("other"))
            val otherSession = InspectionSession(TeXTarget.LaTeX())

            val first =
                memo.execute(key) {
                    calls++
                    QueryResult.Meaning(Query.Meaning(ControlSequence("section")), "a")
                }
            val second =
                memo.execute(InvocationQueryKey(BackendChoice.ENGINE, session, key.query)) {
                    calls++
                    QueryResult.Meaning(Query.Meaning(ControlSequence("section")), "b")
                }
            val third =
                memo.execute(InvocationQueryKey(BackendChoice.TEXDEF, otherSession, key.query)) {
                    calls++
                    QueryResult.Meaning(Query.Meaning(ControlSequence("section")), "c")
                }
            val fourth =
                memo.execute(InvocationQueryKey(BackendChoice.TEXDEF, session, otherQuery)) {
                    calls++
                    QueryResult.Meaning(otherQuery, "d")
                }
            val fifth =
                memo.execute(InvocationQueryKey(BackendChoice.TEXDEF, otherSession, otherQuery)) {
                    calls++
                    QueryResult.Meaning(otherQuery, "e")
                }

            assertEquals(5, calls)
            assertEquals("a", assertIs<QueryResult.Meaning>(first).text)
            assertEquals("b", assertIs<QueryResult.Meaning>(second).text)
            assertEquals("c", assertIs<QueryResult.Meaning>(third).text)
            assertEquals("d", assertIs<QueryResult.Meaning>(fourth).text)
            assertEquals("e", assertIs<QueryResult.Meaning>(fifth).text)
        }

    @Test
    fun `memo caches deterministic not found failures but re-runs other failures`() =
        runBlocking {
            val memo = InvocationQueryMemo(this)
            val notFoundKey =
                InvocationQueryKey(
                    BackendChoice.TEXDEF,
                    session,
                    Query.Meaning(ControlSequence("missing")),
                )
            val toolErrorKey =
                InvocationQueryKey(
                    BackendChoice.TEXDEF,
                    session,
                    Query.Meaning(ControlSequence("broken")),
                )
            var notFoundCalls = 0
            var toolErrorCalls = 0

            val notFound =
                QueryResult.Failure(
                    Query.Meaning(ControlSequence("missing")),
                    InspectionDiagnostic(InspectionFailureKind.NOT_FOUND, "absent", null),
                )
            val toolError =
                QueryResult.Failure(
                    Query.Meaning(ControlSequence("broken")),
                    InspectionDiagnostic(InspectionFailureKind.TOOL_ERROR, "broken", null),
                )

            memo.execute(notFoundKey) {
                notFoundCalls++
                notFound
            }
            memo.execute(notFoundKey) {
                notFoundCalls++
                error("should not rerun")
            }
            assertEquals(1, notFoundCalls)
            assertTrue(memoizableQueryResult(notFound))

            memo.execute(toolErrorKey) {
                toolErrorCalls++
                toolError
            }
            memo.execute(toolErrorKey) {
                toolErrorCalls++
                QueryResult.Meaning(Query.Meaning(ControlSequence("broken")), "ok")
            }
            assertEquals(2, toolErrorCalls)
            assertFalse(memoizableQueryResult(toolError))
            val missingAsset =
                QueryResult.Failure(
                    Query.Meaning(ControlSequence("x")),
                    InspectionDiagnostic(InspectionFailureKind.MISSING_ASSET, "missing", null),
                )
            assertFalse(memoizableQueryResult(missingAsset))
            assertTrue(memoizableQueryResult(QueryResult.Value(Query.Value(ControlSequence("x")), "1")))
        }

    @Test
    fun `memoizable composite results require deterministic or not found facts`() {
        val sequence = ControlSequence("section")
        val success = FactResult.Success("value")
        val unsupported = FactResult.Unsupported("unsupported")
        val notFound =
            FactResult.Failure(
                InspectionDiagnostic(InspectionFailureKind.NOT_FOUND, "absent", null),
            )
        val toolError =
            FactResult.Failure(
                InspectionDiagnostic(InspectionFailureKind.TOOL_ERROR, "broken", null),
            )

        val inspect = QueryResult.Inspect(Query.Inspect(sequence), success, success, unsupported, notFound)
        assertTrue(memoizableQueryResult(inspect))
        assertTrue(
            memoizableQueryResult(
                inspect.copy(
                    value = FactResult.NotApplicable("value not applicable"),
                    origin = FactResult.NotApplicable("origin not applicable"),
                    source = FactResult.NotApplicable("source not applicable"),
                ),
            ),
        )
        assertFalse(
            memoizableQueryResult(
                inspect.copy(origin = toolError),
            ),
        )

        val endpoint =
            QueryResult.EnvironmentEndpoint(
                controlSequence = sequence,
                meaning = success,
                origin = unsupported,
                source = notFound,
            )
        val environment = QueryResult.EnvironmentEndpoints(Query.EnvironmentEndpoints("quote"), endpoint, endpoint)
        assertTrue(memoizableQueryResult(environment))
        assertFalse(
            memoizableQueryResult(
                environment.copy(
                    end = endpoint.copy(meaning = toolError),
                ),
            ),
        )

        val pgf = QueryResult.PGFKey(Query.PGFKey("/key"), sequence, success, unsupported, notFound)
        assertTrue(memoizableQueryResult(pgf))
        assertFalse(
            memoizableQueryResult(
                pgf.copy(source = toolError),
            ),
        )
    }

    @Test
    fun `memo re-runs composite results with non-not-found fact failures`() =
        runBlocking {
            val memo = InvocationQueryMemo(this)
            val query = Query.Inspect(ControlSequence("section"))
            val compositeKey = InvocationQueryKey(BackendChoice.TEXDEF, session, query)
            val toolError =
                FactResult.Failure(
                    InspectionDiagnostic(InspectionFailureKind.TOOL_ERROR, "broken", null),
                )
            val failed =
                QueryResult
                    .Inspect(
                        query,
                        FactResult.Success("meaning"),
                        FactResult.Success("value"),
                        FactResult.Unsupported("no origin"),
                        FactResult.Unsupported("no source"),
                    ).copy(value = toolError)
            val recovered =
                QueryResult.Inspect(
                    query,
                    FactResult.Success("meaning"),
                    FactResult.Success("value"),
                    FactResult.Unsupported("no origin"),
                    FactResult.Unsupported("no source"),
                )
            var calls = 0

            val first =
                memo.execute(compositeKey) {
                    calls++
                    failed
                }
            assertEquals(failed, first)
            val second =
                memo.execute(compositeKey) {
                    calls++
                    recovered
                }
            assertEquals(recovered, second)
            assertEquals(2, calls)
        }

    @Test
    fun `cancelling the memo scope cancels in-flight work`() =
        runBlocking {
            val job = Job()
            val scope = CoroutineScope(coroutineContext + job)
            val memo = InvocationQueryMemo(scope)
            val started = CompletableDeferred<Unit>()
            val cancelled = CompletableDeferred<Unit>()
            scope.async {
                runCatching {
                    memo.execute(key) {
                        started.complete(Unit)
                        try {
                            delay(Long.MAX_VALUE)
                            error("unreachable")
                        } catch (failure: CancellationException) {
                            cancelled.complete(Unit)
                            throw failure
                        }
                    }
                }
            }

            started.await()
            job.cancel()
            job.join()

            assertTrue(cancelled.isCompleted)
        }

    @Test
    fun `memo does not cache exceptions and allows a later retry`() =
        runBlocking {
            supervisorScope {
                val memo = InvocationQueryMemo(this)
                var calls = 0
                val failure = IllegalStateException("broken")

                val actual =
                    assertFailsWith<IllegalStateException> {
                        memo.execute(key) {
                            calls++
                            throw failure
                        }
                    }
                assertEquals("broken", actual.message)
                assertEquals(1, calls)

                val retried =
                    memo.execute(key) {
                        calls++
                        QueryResult.Meaning(Query.Meaning(ControlSequence("section")), "recovered")
                    }
                assertEquals("recovered", assertIs<QueryResult.Meaning>(retried).text)
                assertEquals(2, calls)
            }
        }
}
