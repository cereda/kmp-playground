// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap

import kotlinx.coroutines.test.runTest
import okio.fakefilesystem.FakeFileSystem
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * When a query's ordering IS the source's own order, the results stream from the far end of the scan instead
 * of materializing into a sort. Whatever mechanism serves them, the OBSERVED order must be exactly what the
 * old in-memory stable sort produced.
 */
class StreamingOrderTest {
    private val fs = SyncFileSystem(FakeFileSystem())

    private suspend fun db() =
        treasureMap(Storage.directory(fs, "/o")) {
            memTable = 4.kb
            blockBytes = 512
        }

    private fun p(
        name: String,
        age: Int,
        vararg tags: String,
    ) = Person(name, age, "${name.lowercase()}@x.org", tags.toList())

    private suspend fun seeded(): Pair<TreasureMapDb, TreasureMapCollection<Person>> {
        val d = db()
        val people = d.collection<Person>("people")
        people.putAll(
            mapOf(
                "a" to p("Ada", 36, "math"),
                "b" to p("Bob", 20),
                "c" to p("Cy", 55, "math"),
                "d" to p("Di", 41, "uk"),
                "e" to p("Ed", 20, "math"),
                "f" to p("Flo", 70),
            ),
        )
        return d to people
    }

    @Test fun reversedStreamsTheIndexesFromTheirFarEnd() =
        runTest {
            val (d, people) = seeded()
            val byAge = people.index(Person::age)
            val byName = people.index(Person::name)
            people.reindex()

            assertEquals(listOf("f", "c", "d", "a", "e", "b"), byAge.all().reversed().ids())
            assertEquals(listOf("f", "e", "d", "c", "b", "a"), byName.all().reversed().ids(), "name index, downwards")
            assertEquals(listOf("d", "a", "e", "b"), byAge.between(20, 41).reversed().ids(), "a bounded slice, downwards")
            assertEquals(listOf("f", "c", "d"), byAge.atLeast(40).reversed().ids(), "an unbounded-below range streams down")
            assertEquals(listOf("e", "b"), byAge.atMost(20).reversed().ids(), "a bounded-above range streams down")

            // filters compose on the flowing stream the same way they composed on the sorted list
            assertEquals(
                listOf("c", "a", "e"),
                byAge
                    .all()
                    .where { "math" in it.tags }
                    .reversed()
                    .ids(),
            )

            // the plan must say it streams
            val explained = byAge.all().reversed().explain()
            assertTrue(explained.contains("source order backwards, streamed"), explained)

            // an ordered streaming query against a snapshot runs on the same path and stays consistent
            d.withSnapshot { snap ->
                val frozen = byAge.all().reversed().from(snap)
                assertTrue(frozen.explain().contains("source order backwards, streamed"), frozen.explain())
                assertEquals(listOf("f", "c", "d", "a", "e", "b"), frozen.ids())
            }
            d.close()
        }

    @Test fun orderByOnTheIndexedPropertyStreamsTiesInIdOrder() =
        runTest {
            val (d, people) = seeded()
            val byAge = people.index(Person::age)
            people.reindex()
            val descending =
                people.all().toList().sortedWith(
                    compareByDescending<Pair<String, Person>> { it.second.age }.thenBy { it.first },
                )
            val ascending = people.all().toList().sortedWith(compareBy<Pair<String, Person>> { it.second.age }.thenBy { it.first })

            // equal ages come back with ids ASCENDING, exactly like the stable sort it replaces
            assertEquals(descending.map { it.first }, byAge.all().orderBy(Person::age, descending = true).ids())
            // ascending: already the stream's own order, no reorder needed
            assertEquals(ascending.map { it.first }, byAge.all().orderBy(Person::age).ids())

            val explained = byAge.all().orderBy(Person::age, descending = true).explain()
            assertTrue(explained.contains("index order backwards, streamed (ties in id order)"), explained)
            assertTrue(
                byAge
                    .all()
                    .orderBy(Person::age)
                    .explain()
                    .contains("index order, streamed"),
            )
            d.close()
        }

    @Test fun orderByIdStreamsAndEverythingElseFallsBackToTheSort() =
        runTest {
            val (d, people) = seeded()
            val byAge = people.index(Person::age)
            people.reindex()

            assertEquals(listOf("f", "e", "d", "c", "b", "a"), people.all().orderById(descending = true).ids())
            assertEquals(listOf("a", "b", "c", "d", "e", "f"), people.all().orderById().ids())
            assertTrue(
                people
                    .all()
                    .orderById(descending = true)
                    .explain()
                    .contains("id order backwards, streamed"),
            )
            assertTrue(
                people
                    .all()
                    .orderById()
                    .explain()
                    .contains("id order, streamed"),
            )

            // no streaming where none is possible: the plan says so and the results stay the same as ever
            val selectorSorted = people.all().orderBy(descending = true) { it.age }.ids()
            assertEquals(listOf("f", "c", "d", "a", "b", "e"), selectorSorted, "the same order as the sort")
            assertTrue(
                selectorSorted.isNotEmpty() &&
                    byAge
                        .all()
                        .orderBy(descending = true) {
                            it.age
                        }.explain()
                        .contains("in memory"),
                "a selector, not the served key",
            )

            val twoOrders =
                byAge
                    .all()
                    .orderBy(Person::age)
                    .orderBy { it.name }
                    .ids()
            assertEquals(listOf("b", "e", "a", "d", "c", "f"), twoOrders, "several keys still sort in memory")
            assertTrue(
                twoOrders.isNotEmpty() &&
                    byAge
                        .all()
                        .orderBy(Person::age)
                        .orderBy { it.name }
                        .explain()
                        .contains("in memory"),
            )

            val combined = (byAge.eq(20) or byAge.eq(70)).reversed()
            assertEquals(listOf("f", "e", "b"), combined.ids(), "an or-combination still materializes and reverses (ids: b,e share age 20)")
            assertTrue(combined.explain().contains("in memory"))
            d.close()
        }

    /** Ties are the interesting part at scale: ages repeat a lot, and the walker groups across tier boundaries. */
    @Test fun largeStreamingResultsMatchTheSortAcrossTiers() =
        runTest {
            val d = db()
            val people = d.collection<Person>("people")
            val rnd = Random(4)
            val records = HashMap<String, Person>()
            repeat(400) {
                records["id$it"] = p("N$it", rnd.nextInt(25), "t$it") // 25 distinct ages for 400 records: huge tie groups
            }
            people.putAll(records)
            val byAge = people.index(Person::age)
            people.reindex()
            d.flush()
            repeat(60) {
                // the deletes draw from the surviving map, so db and oracle agree exactly
                val victim = records.keys.elementAt(rnd.nextInt(records.size))
                people.delete(victim)
                records.remove(victim)
            }

            val expected =
                records.entries
                    .sortedWith(
                        compareByDescending<Map.Entry<String, Person>> { it.value.age }.thenBy { it.key },
                    ).map { it.key }
            assertEquals(expected, byAge.all().orderBy(Person::age, descending = true).ids(), "descending, ties in id order")
            // the old reversed(): materialize, stable-sort by (value asc, id asc), reverse the list —
            // that yields value desc AND ties in id desc, which is what the streamed reverse gives.
            val reversedOracle =
                records.entries
                    .sortedWith(
                        compareByDescending<Map.Entry<String, Person>> { it.value.age }.thenByDescending { it.key },
                    ).map { it.key }
            assertEquals(reversedOracle, byAge.all().reversed().ids(), "full reverse")
            d.close()
        }
}
