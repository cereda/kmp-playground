// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap

import kotlinx.coroutines.test.runTest
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The interval plan: an `and` of TWO range comparisons over the SAME property is one interval —
 * `age gte 20 and age lt 41` is [20, 41) — and the planner drives the interval itself instead of one open
 * range plus a key-read prune. The measured reason: a wide drive walks the FULL open range even when the
 * answer is 1% of it (the count-differential benchmark scenario measures it). The interval bounds drive INCLUSIVELY,
 * a superset for the strict operators, so every case here compares the planned answer with the plain
 * scan-and-filter answer — an index can only make a query faster, never different.
 */
class IntervalPlanTest {
    private val fs = SyncFileSystem(FakeFileSystem())

    private suspend fun seeded(): Triple<TreasureMapDb, TreasureMapCollection<Person>, suspend (Condition<Person>) -> List<String>> {
        val d =
            treasureMap(Storage.directory(fs, "/iv")) {
                memTable = 4.kb
                blockBytes = 512
            }
        val people =
            d.collection<Person>("people") {
                index(Person::age)
                index(Person::name)
            }
        people.putAll(
            mapOf(
                "a" to Person("Ada", 36, "a@x.org", listOf("math")),
                "b" to Person("Bob", 20, "b@x.org", emptyList()),
                "c" to Person("Cy", 55, "c@x.org", listOf("math")),
                "d" to Person("Di", 41, "d@x.org", listOf("uk")),
                "e" to Person("Ed", 20, "e@x.org", listOf("math")),
                "f" to Person("Flo", 70, "f@x.org", emptyList()),
            ),
        )
        people.reindex()
        val reference: suspend (Condition<Person>) -> List<String> = { cond ->
            people
                .all()
                .where(cond)
                .ids()
                .sorted()
        }
        return Triple(d, people, reference)
    }

    @Test
    fun anOpenRangePairDrivesTheIntervalAlone() =
        runTest {
            val (d, people, reference) = seeded()
            val cond = (Person::age gte 20) and (Person::age lt 41)
            val q = people.find(cond)

            assertEquals(reference(cond), q.ids().sorted())
            val explained = q.explain()
            assertTrue(explained.startsWith("index 'age' in [20 .. 41]"), explained)
            assertTrue(!explained.contains("prune:"), "the interval needs no intersection: $explained")
            d.close()
        }

    @Test
    fun strictBoundsStayExact() =
        runTest {
            val (d, people, reference) = seeded()
            // the drive is inclusive, the bounds are strict: Bob/Ed (20) must NOT come back,
            // Di (41) must NOT come back either (`lt 41` is strict)
            val cond = (Person::age gt 20) and (Person::age lt 41)
            val q = people.find(cond)
            assertEquals(listOf("a"), q.ids().sorted(), "only Ada (36) is in (20, 41)")
            assertEquals(reference(cond), q.ids().sorted())
            d.close()
        }

    @Test
    fun reversedConjunctOrderMergesToo() =
        runTest {
            val (d, people, reference) = seeded()
            val cond = (Person::age lt 41) and (Person::age gte 20)
            val q = people.find(cond)
            assertEquals(reference(cond), q.ids().sorted())
            assertTrue(q.explain().startsWith("index 'age' in [20 .. 41]"), q.explain())
            d.close()
        }

    @Test
    fun inclusiveBoundsofMixesAnswerExactly() =
        runTest {
            val (d, people, reference) = seeded()
            for (
            cond in
            listOf(
                (Person::age gt 20) and (Person::age lte 41), // (20, 41]: Di only
                (Person::age gte 20) and (Person::age lte 41), // [20, 41]: Bob, Ed, Ada, Di
            )
            ) {
                val q = people.find(cond)
                assertEquals(reference(cond), q.ids().sorted(), "$cond must answer exactly")
            }
            d.close()
        }

    @Test
    fun anInvertedIntervalFallsBackAndAnswers() =
        runTest {
            val (d, people, reference) = seeded()
            val cond = (Person::age gte 55) and (Person::age lt 20)
            val q = people.find(cond)
            assertEquals(listOf<String>(), q.ids().sorted(), "no record matches an inverted interval")
            assertEquals(reference(cond), q.ids().sorted())
            assertTrue(!q.explain().contains("in [55"), "an inverted pair is not synthesized as an interval: ${q.explain()}")
            d.close()
        }

    @Test
    fun intervalUnderFurtherLogicComposes() =
        runTest {
            val (d, people, reference) = seeded()
            val cond = ((Person::age gte 20) and (Person::age lt 41)) and (Person::tags contains "math")
            val q = people.find(cond)
            assertEquals(listOf("a", "e"), q.ids().sorted(), "the interval drives, the tags conjunct prunes")
            assertEquals(reference(cond), q.ids().sorted())
            d.close()
        }
}
