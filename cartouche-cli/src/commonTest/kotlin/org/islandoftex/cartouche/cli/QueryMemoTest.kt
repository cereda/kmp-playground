// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cli

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.supervisorScope
import org.islandoftex.cartouche.ControlSequence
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
