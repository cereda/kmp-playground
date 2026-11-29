// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap

import kotlinx.coroutines.test.runTest
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Index intersection: when an `and` condition names two (or more) indexed properties, the planner drives with
 * the more selective index and prunes its candidates by the OTHER conjunct's own index matches — read as keys,
 * before any record is fetched. An index can only ever make a query faster, so every case here compares the
 * planned answer with the plain scan-and-filter answer.
 */
class IntersectionTest {
    private val fs = SyncFileSystem(FakeFileSystem())

    private suspend fun seeded(): Triple<TreasureMapDb, TreasureMapCollection<Person>, suspend (Condition<Person>) -> List<String>> {
        val d =
            treasureMap(Storage.directory(fs, "/ix")) {
                memTable = 4.kb
                blockBytes = 512
            }
        val people =
            d.collection<Person>("people") {
                index(Person::age)
                index(Person::name)
                indexMany(Person::tags)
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

    @Test fun twoIndexedConjunctsDriveOneAndPruneByTheOther() =
        runTest {
            val (d, people, reference) = seeded()
            val cond = (Person::age between 30..60) and (Person::name startsWith "A")
            val q = people.find(cond)

            assertEquals(listOf("a"), q.ids().sorted(), "Ada is the only match")
            assertEquals(reference(cond), q.ids().sorted())
            val explained = q.explain()
            assertTrue(explained.contains("prune: candidates limited by the other index condition"), explained)
            // the drive is the more selective index (the name prefix), not the collection scan
            assertTrue(explained.startsWith("index 'name' starts with 'A'"), explained)
            d.close()
        }

    @Test fun threeConjunctsComposeTheirPrunes() =
        runTest {
            val (d, people, reference) = seeded()
            val cond = (Person::age between 20..70) and (Person::name startsWith "") and (Person::tags contains "math")
            val q = people.find(cond)

            assertEquals(listOf("a", "c", "e"), q.ids().sorted())
            assertEquals(reference(cond), q.ids().sorted())
            assertTrue(q.explain().contains("prune:"), q.explain())
            d.close()
        }

    @Test fun anOrUnionCanBeThePruneSide() =
        runTest {
            val (d, people, reference) = seeded()
            val cond = ((Person::age gte 18) and (Person::age lt 30) or (Person::age between 60..70)) and (Person::name startsWith "B")
            val q = people.find(cond)

            // the or-union of the age ranges holds b, e and f; only Bob starts with B
            assertEquals(listOf("b"), q.ids().sorted())
            assertEquals(reference(cond), q.ids().sorted())
            assertTrue(q.explain().contains("prune:"), q.explain())
            d.close()
        }

    @Test fun anEmptyOtherConjunctPrunesEverythingAway() =
        runTest {
            val (d, people, reference) = seeded()

            // the equality side matches nothing, so the pruned drive answers empty without fetching
            val q1 = people.find((Person::age eq 99) and (Person::name startsWith "A"))
            assertEquals(emptyList(), q1.ids().sorted())
            assertEquals(reference(Person::age eq 99 and (Person::name startsWith "A")), q1.ids().sorted())

            // and the same the other way round: the empty prefix drive is pruned by the age equality
            val q2 = people.find((Person::name startsWith "Zzz") and (Person::age between 30..60))
            assertEquals(emptyList(), q2.ids().sorted())
            d.close()
        }

    @Test fun aMultiValuedConjunctJoinsTheIntersection() =
        runTest {
            val (d, people, reference) = seeded()
            val cond = (Person::tags contains "math") and (Person::age between 30..60)
            val q = people.find(cond)

            assertEquals(listOf("a", "c"), q.ids().sorted())
            assertEquals(reference(cond), q.ids().sorted())
            assertTrue(q.explain().contains("prune:"), q.explain())
            d.close()
        }

    @Test fun aPruneWhoseProviderBoundsNothingFiltersNothing() =
        runTest {
            val (d, people, _) = seeded()

            // a plain scan supplies no ids at all, and a provider returning null bounds nothing:
            // both prunes must be pass-throughs
            assertNull(people.all().indexIds(), "a plain scan bounds nothing")
            val unbounded = people.all().prunedBy { null }
            assertEquals(people.all().ids().toSet(), unbounded.ids().toSet())
            val halfBounded = unbounded.prunedBy { setOf("a", "c") } // composes: the second prune alone
            assertEquals(setOf("a", "c"), halfBounded.ids().toSet())
            d.close()
        }

    @Test fun aPruneOnAPlainScanFiltersById() =
        runTest {
            val (d, people, _) = seeded()
            val q = people.all().prunedBy { setOf("a", "c") }
            assertEquals(setOf("a", "c"), q.ids().toSet(), "the prune filters the scanned ids")
            d.close()
        }

    @Test fun prunedQueriesComposeWithSnapshotsAndWindows() =
        runTest {
            val (d, people, reference) = seeded()
            val cond = (Person::age between 30..60) and (Person::name startsWith "A")

            // a skip window counts final rows: prune and filter first, then the drop
            val windowed = people.find(cond).skip(1)
            assertEquals(emptyList(), windowed.ids().sorted())
            assertEquals(reference(cond).drop(1), windowed.ids().sorted())

            d.withSnapshot { snap ->
                val frozen = people.find(cond).from(snap)
                assertEquals(listOf("a"), frozen.ids().sorted())
                assertTrue(frozen.explain().contains("prune:"), frozen.explain())
                // a write after the snapshot cannot leak into its answer
                people.putAll(mapOf("g" to Person("Ann", 50, "g@x.org", emptyList())))
                assertEquals(listOf("a"), frozen.ids().sorted())
            }

            // and a live re-read sees the write: Ann now matches both conjuncts
            val live = people.find(cond)
            assertEquals(listOf("a", "g"), live.ids().sorted())
            d.close()
        }
}
