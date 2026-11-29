// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The change feed: every committed change to a key range, in commit order, failing loudly when a consumer lags. */
class ChangeFeedTest {
    private val fs = SyncFileSystem(FakeFileSystem())

    private suspend fun db() =
        treasureMap(Storage.directory(fs, "/feed")) {
            memTable = 4.kb
            blockBytes = 512
        }

    private fun k(s: String) = s.encodeToByteArray()

    private fun Change.describe(): String = "${key.decodeToString()}=${value?.decodeToString()}"

    @Test fun putsAndDeletesArriveInCommitOrder() =
        runTest {
            val d = db()
            val seen = Channel<Change>(64)
            val collector = launch { d.changes().collect { seen.send(it) } }
            yield() // let the collector register before the first write

            d.put(k("a"), k("1"))
            d.put(k("b"), k("2"))
            d.delete(k("a"))

            val three = List(3) { seen.receive() }
            assertEquals(listOf("a=1", "b=2", "a=null"), three.map { it.describe() })
            assertEquals(3, three.map { it.commit }.toSet().size, "distinct commit numbers, one per write")
            assertNull(seen.tryReceive().getOrNull(), "exactly three changes arrived")
            collector.cancel()
            d.close()
        }

    @Test fun theFeedEndsCleanlyWhenTheDatabaseCloses() =
        runTest {
            val d = db()
            val seen = Channel<Change>(64)
            val done = CompletableDeferred<Unit>()
            val collector =
                launch {
                    try {
                        d.changes().collect { seen.send(it) }
                        done.complete(Unit)
                    } catch (t: Throwable) {
                        done.completeExceptionally(t)
                    }
                }
            yield() // let the collector register before the first write
            d.put(k("a"), k("1"))
            assertEquals("a=1", seen.receive().describe())

            // closing mid-subscription must END the flow, not throw through the collector
            d.close()
            done.await()
        }

    @Test fun theFeedOnlyCarriesItsRange() =
        runTest {
            val d = db()
            val seen = Channel<Change>(64)
            val collector = launch { d.changes(start = k("m")).collect { seen.send(it) } }
            yield()

            d.put(k("a"), k("1"))
            d.put(k("z"), k("2"))
            d.put(k("m"), k("3"))

            assertEquals("z=2", seen.receive().describe(), "commit order, range-filtered")
            assertEquals("m=3", seen.receive().describe())
            assertNull(seen.tryReceive().getOrNull(), "nothing outside [m, ...) arrived")
            collector.cancel()
            d.close()
        }

    @Test fun oneTransactionIsOneCommitWithManyChanges() =
        runTest {
            val d = db()
            val seen = Channel<Change>(64)
            val collector = launch { d.changes().collect { seen.send(it) } }
            yield()

            d.transaction {
                d.put(k("a"), k("1"))
                d.put(k("b"), k("2"))
                d.delete(k("c"))
            }

            val changes = List(3) { seen.receive() }
            assertEquals(listOf("a=1", "b=2", "c=null"), changes.map { it.describe() })
            assertEquals(1, changes.map { it.commit }.toSet().size, "one commit number for the whole transaction")
            collector.cancel()
            d.close()
        }

    @Test fun aLaggingConsumerFailsLoudlyInsteadOfLosingChanges() =
        runTest {
            val d = db()
            val held = Channel<Change>(1) // the consumer parks each change here; one unread = it lags
            val outcome = CompletableDeferred<Throwable?>()
            val collector =
                launch {
                    try {
                        d.changes(capacity = 2).collect { held.send(it) }
                        outcome.complete(null)
                    } catch (t: Throwable) {
                        outcome.complete(t)
                    }
                }
            yield()

            d.put(k("k1"), k("1"))
            d.put(k("k2"), k("2")) // the consumer parks k1 and hangs on k2: it has fallen behind
            d.put(k("k3"), k("3"))
            d.put(k("k4"), k("4")) // the feed buffer fills
            d.put(k("k5"), k("5")) // overflow: the feed must fail, not drop

            // un-park the consumer step by step until it reaches the failed feed and surfaces the error
            while (!outcome.isCompleted) {
                held.tryReceive()
                yield()
            }

            val error = outcome.await()
            assertTrue(error is FeedFellBehindException, "the feed failed with $error")
            collector.cancel()
            d.close()
        }

    @Test fun theFeedEndsWhenTheDatabaseCloses() =
        runTest {
            val d = db()
            val done = CompletableDeferred<Unit>()
            val collector =
                launch {
                    d.changes().collect { }
                    done.complete(Unit)
                }
            yield()

            d.put(k("a"), k("1"))
            d.close()
            done.await()
            collector.cancel()
        }

    @Test fun theChangesBufferMustHoldAtLeastOneChange() =
        runTest {
            val d = db()
            assertFailsWith<IllegalArgumentException> { d.changes(capacity = 0).toList() }
            d.close()
        }
}
