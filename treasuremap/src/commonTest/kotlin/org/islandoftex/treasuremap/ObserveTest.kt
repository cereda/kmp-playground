// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Collectors run on Dispatchers.Default and report through channels. The test body waits on the channel,
 * so every expectation is "the next emission is X" and no timing assumptions are needed.
 */
class ObserveTest {
    private val fs = SyncFileSystem(FakeFileSystem())

    private suspend fun db() =
        treasureMap(Storage.directory(fs, "/o")) {
            memTable = 8.kb
            blockBytes = 512
        }

    private fun p(
        name: String,
        age: Int,
    ) = Person(name, age, "${name.lowercase()}@x.org")

    @Test fun queryObservationEmitsInitialAndRelevantChanges() =
        runTest {
            val d = db()
            val people = d.collection<Person>("p")
            val byAge = people.index("age") { it.age }
            people["a"] = p("Ada", 36)

            val seen = Channel<List<String>>(Channel.UNLIMITED)
            val job =
                launch(Dispatchers.Default) {
                    byAge.between(30, 50).observe().collect { rows -> seen.send(rows.map { it.first }) }
                }
            assertEquals(listOf("a"), seen.receive()) // initial result
            people["b"] = p("Bob", 40)
            assertEquals(listOf("a", "b"), seen.receive()) // a new match appears
            people["z"] = p("Zed", 99) // outside the range: same result, suppressed
            people["c"] = p("Cy", 45)
            assertEquals(listOf("a", "b", "c"), seen.receive())
            people.delete("a")
            assertEquals(listOf("b", "c"), seen.receive())
            people.update("b") { it.copy(age = 10) } // moves out of the range
            assertEquals(listOf("c"), seen.receive())

            assertEquals(1, d.observerCount())
            job.cancelAndJoin()
            assertEquals(0, d.observerCount()) // cancelling unregisters
            d.close()
        }

    @Test fun singleRecordObservation() =
        runTest {
            val d = db()
            val c = d.collection<Person>("p")
            val seen = Channel<Person?>(Channel.UNLIMITED)
            val job = launch(Dispatchers.Default) { c.observe("a").collect { seen.send(it) } }

            assertNull(seen.receive()) // does not exist yet
            c["a"] = p("Ada", 36)
            assertEquals("Ada", seen.receive()!!.name)
            c.update("a") { it.copy(age = 37) }
            assertEquals(37, seen.receive()!!.age)
            c.delete("a")
            assertNull(seen.receive())

            job.cancelAndJoin()
            d.close()
        }

    @Test fun countAndValuesObservation() =
        runTest {
            val d = db()
            val people = d.collection<Person>("p")
            val counts = Channel<Int>(Channel.UNLIMITED)
            val names = Channel<List<String>>(Channel.UNLIMITED)
            val adults = people.where { it.age >= 18 }
            val j1 = launch(Dispatchers.Default) { adults.observeCount().collect { counts.send(it) } }
            val j2 =
                launch(Dispatchers.Default) {
                    adults.orderBy { it.name }.observeValues().collect { v -> names.send(v.map { it.name }) }
                }

            assertEquals(0, counts.receive())
            assertEquals(emptyList(), names.receive())
            people["a"] = p("Ada", 36)
            assertEquals(1, counts.receive())
            assertEquals(listOf("Ada"), names.receive())
            // not an adult: nothing changes for either
            people["k"] = p("Kid", 7)
            people["b"] = p("Bob", 20)
            assertEquals(2, counts.receive())
            assertEquals(listOf("Ada", "Bob"), names.receive())

            j1.cancelAndJoin()
            j2.cancelAndJoin()
            d.close()
        }

    @Test fun rawRangeObservationSeesOneEmissionPerTransaction() =
        runTest {
            val d = db()
            val seen = Channel<List<String>>(Channel.UNLIMITED)
            val job =
                launch(Dispatchers.Default) {
                    d
                        .observe("k1".encodeToByteArray(), "k9".encodeToByteArray())
                        .collect { rows -> seen.send(rows.map { it.key.decodeToString() }) }
                }
            assertEquals(emptyList(), seen.receive())
            d.transaction {
                d.put("k1".encodeToByteArray(), byteArrayOf(1))
                d.put("k2".encodeToByteArray(), byteArrayOf(2))
            }
            assertEquals(listOf("k1", "k2"), seen.receive()) // the whole transaction arrives at once
            d.put("zzz".encodeToByteArray(), byteArrayOf(3)) // outside the watched range
            d.delete("k1".encodeToByteArray())
            assertEquals(listOf("k2"), seen.receive())

            job.cancelAndJoin()
            d.close()
        }

    @Test fun observerFlowsEndWhenTheDatabaseCloses() =
        runTest {
            val d = db()
            val ticks = Channel<Unit>(Channel.UNLIMITED)
            val job = launch(Dispatchers.Default) { d.watch().collect { ticks.send(Unit) } }
            ticks.receive() // registered and emitted its first value
            d.close()
            job.join() // completes instead of hanging
        }

    @Test fun singleKeyObservationFollowsOneKey() =
        runTest {
            val d = db()
            val key = "watched".encodeToByteArray()
            assertNull(d.get(key))
            val seen = Channel<ByteArray?>(Channel.UNLIMITED)
            val job =
                launch(Dispatchers.Default) {
                    d.observeKey(key).collect { seen.send(it) }
                }
            val emissions = ArrayList<ByteArray?>()

            suspend fun next(): ByteArray? = seen.receive().also { emissions += it }

            assertTrue(next() == null, "the registration handshake must emit the initial (absent) value")

            // Each state change is followed by its OWN observation before the next commit, so the
            // observer can never coalesce across commits and no emission can lose a race against
            // close: this choreography is ordering, not timing. (The CI runner's 2 CPUs once starved
            // the old wait-at-the-end version into "no emissions at all": all four of the commit's
            // emissions lost the race against close, which the contract permits and the drain then
            // rightly found empty.) The same-value re-put awaits nothing: its re-read sees the last
            // emitted state and is suppressed as an adjacent duplicate.
            d.put(key, "v1".encodeToByteArray())
            assertTrue(next().contentEquals("v1".encodeToByteArray()))
            d.put("other".encodeToByteArray(), "x".encodeToByteArray()) // a different key must not emit
            d.put(key, "v1".encodeToByteArray()) // the same value must not duplicate an emission
            d.put(key, "v2".encodeToByteArray())
            assertTrue(next().contentEquals("v2".encodeToByteArray()))
            d.delete(key)
            assertTrue(next() == null)
            d.close()
            job.join() // the flow ends when the database closes; nothing new is emitted after the delete

            // A commit's re-read may observe a later state than its own commit, and whatever the
            // collector still held lands here after the flow has ended; each emission is the value
            // "no earlier than" its commit, no two adjacent emissions repeat, and every value is one
            // of the key's real states. Byte identity is not equality: contents are compared.
            emissions += drain(seen)
            val states = listOf(null, "v1".encodeToByteArray(), "v2".encodeToByteArray())
            for (i in 1 until emissions.size) {
                val a = emissions[i - 1]
                val b = emissions[i]
                assertTrue(
                    !(a == null && b == null) && !(a != null && b != null && a.contentEquals(b)),
                    "adjacent duplicate at $i: $emissions",
                )
            }
            for (e in emissions) assertTrue(isState(e, states), "emitted a value the key never had: $e")
            assertTrue(emissions.any { it != null && it.contentEquals("v1".encodeToByteArray()) }, "the v1 state appears: $emissions")
            assertTrue(emissions.any { it != null && it.contentEquals("v2".encodeToByteArray()) }, "the v2 state appears: $emissions")
        }

    /** Everything the collector received by the time the flow has ended; empty only if nothing arrived at all. */
    private fun drain(c: Channel<ByteArray?>): ArrayList<ByteArray?> {
        val out = ArrayList<ByteArray?>()
        while (true) {
            val r = c.tryReceive()
            if (r.isFailure) break
            out += r.getOrNull()
        }
        return out
    }

    /** True when [e] is one of the key's real states (byte identity is not equality: compare contents). */
    private fun isState(
        e: ByteArray?,
        states: List<ByteArray?>,
    ): Boolean = states.any { v -> (v == null && e == null) || (v != null && e != null && e.contentEquals(v)) }

    @Test fun wholeDatabaseObservationDefaults() =
        runTest {
            val d = db()
            val seen = Channel<List<String>>(Channel.UNLIMITED)
            val job =
                launch(Dispatchers.Default) {
                    d.observe().collect { rows -> seen.send(rows.map { it.key.decodeToString() }) }
                }
            assertEquals(emptyList(), seen.receive()) // the whole (empty) database first
            d.put("a".encodeToByteArray(), byteArrayOf(1))
            assertEquals(listOf("a"), seen.receive())
            job.cancelAndJoin()
            d.close()
        }

    @Test fun observingASnapshotBoundQueryIsRejected() =
        runTest {
            val d = db()
            val people = d.collection<Person>("p")
            val byAge = people.index("age") { it.age }
            people["a"] = p("Ada", 36)
            d.withSnapshot { snap ->
                assertFailsWith<IllegalStateException> { byAge.all().from(snap).observe() }
            }
            d.close()
        }
}
