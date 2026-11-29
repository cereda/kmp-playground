// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap

import kotlinx.coroutines.test.runTest
import okio.fakefilesystem.FakeFileSystem
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Deep paging: the skip window of a streamed query is served by the source — the dropped entries are counted as
 * keys only, neither decoded nor record-fetched. Whatever mechanism serves a shape, the OBSERVED rows must be
 * exactly what the old drop-after-sort produced, for every skipped offset. Shapes that cannot stream their
 * order (a multi-valued index, or an ordering the raw byte order cannot prove) keep the old behavior and skip
 * after the sort.
 */
class DeepPagingTest {
    private val fs = SyncFileSystem(FakeFileSystem())

    private suspend fun db() =
        treasureMap(Storage.directory(fs, "/dp")) {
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

    /** The reference order: the materialized pipeline's own sort, which the streamed results must match. */
    private fun List<Pair<String, Person>>.byAge(
        descending: Boolean,
        tie: Comparator<Pair<String, Person>>,
    ): List<String> {
        val byValue: Comparator<Pair<String, Person>> = compareBy { it.second.age }
        return (if (descending) sortedWith(byValue.reversed().then(tie)) else sortedWith(byValue.then(tie)))
            .map { it.first }
    }

    /** Asserts `q(n).ids() == oracle.drop(n)` for every window: the skip may serve, the rows may not differ. */
    private suspend fun assertSkips(
        q: (Int) -> Query<Person>,
        oracle: List<String>,
        label: String,
    ) {
        for (n in listOf(0, 1, 2, 3, 4, 5, 6, 7, 99)) {
            assertEquals(oracle.drop(n), q(n).ids(), "$label, skip $n")
        }
    }

    @Test fun ascendingShapesSkipExactlyLikeTheOldSort() =
        runTest {
            val (d, people) = seeded()
            val byAge = people.index(Person::age)
            people.reindex()
            val rows = people.all().toList() // (id, record), id ascending
            val asc = rows.byAge(false, compareBy { it.first })

            assertSkips({ n -> byAge.all().orderBy(Person::age).skip(n) }, asc, "index ascending")
            assertSkips({ n -> byAge.all().skip(n) }, asc, "index natural order")
            assertSkips({ n -> people.all().skip(n) }, rows.map { it.first }, "plain scan")
            assertSkips({ n -> people.all().orderById().skip(n) }, rows.map { it.first }, "orderById ascending")

            // the plan says the window was served as keys
            assertTrue(
                byAge
                    .all()
                    .skip(1)
                    .explain()
                    .contains("(served by the source: keys only)"),
            )
            assertTrue(
                people
                    .all()
                    .skip(1)
                    .explain()
                    .contains("(served by the source: keys only)"),
            )
            d.close()
        }

    @Test fun descendingShapesSkipExactlyLikeTheOldSort() =
        runTest {
            val (d, people) = seeded()
            val byAge = people.index(Person::age)
            people.reindex()
            val rows = people.all().toList()
            val desc = rows.byAge(true, compareBy { it.first }) // orderBy: ties keep id ascending
            val rev = rows.byAge(false, compareBy { it.first }).reversed() // reversed(): ties end up id descending

            assertSkips(
                { n -> byAge.all().orderBy(Person::age, descending = true).skip(n) },
                desc,
                "index descending (run-aware)",
            )
            assertSkips({ n -> byAge.all().reversed().skip(n) }, rev, "reversed")
            assertSkips(
                { n -> people.all().orderById(descending = true).skip(n) },
                rows.map { it.first }.reversed(),
                "orderById descending",
            )

            // the plan says the window was served as keys, on every streaming shape
            assertTrue(
                byAge
                    .all()
                    .reversed()
                    .skip(2)
                    .explain()
                    .contains("(served by the source: keys only)"),
            )
            assertTrue(
                byAge
                    .all()
                    .orderBy(Person::age, descending = true)
                    .skip(3)
                    .explain()
                    .contains("(served by the source: keys only)"),
            )
            // and skip and limit compose on the served window: skip(1).limit(2) of the descending order
            assertEquals(
                desc.drop(1).take(2),
                byAge
                    .all()
                    .orderBy(Person::age, descending = true)
                    .skip(1)
                    .limit(2)
                    .ids(),
            )
            d.close()
        }

    @Test fun theSkipLineCutsThroughEveryTieRunPosition() =
        runTest {
            val (d, people) = seeded()
            val byAge = people.index(Person::age)
            people.reindex()
            val oracle = byAge.all().toList().byAge(true, compareBy { it.first }) // f, c, d, a, then the b/e run

            // skip(1) closes a whole run exactly at the boundary; skip(2..4) are whole-run drops;
            // skip(5) trims inside the last run — every line shape the run-aware skip has
            for (n in 0..6) {
                assertEquals(
                    oracle.drop(n),
                    byAge
                        .all()
                        .orderBy(Person::age, descending = true)
                        .skip(n)
                        .ids(),
                    "skip $n",
                )
            }
            assertEquals(listOf("b", "e"), oracle.drop(4), "the tie run survives in the tail, ids ascending")
            d.close()
        }

    @Test fun tieHeavyRunsSkipLosslesslyAcrossTiers() =
        runTest {
            val d = db()
            val people = d.collection<Person>("people")
            val rnd = Random(9)
            val records = HashMap<String, Person>()
            repeat(400) {
                records["id$it"] = p("N$it", rnd.nextInt(40), "t$it") // 40 ages for 400 records: huge tie runs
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
                    .sortedWith(compareByDescending<Map.Entry<String, Person>> { it.value.age }.thenBy { it.key })
                    .map { it.key }
            for (n in listOf(1, 7, 16, 17, 25, 99, 200, expected.size - 1, expected.size, expected.size + 5)) {
                assertEquals(
                    expected.drop(n),
                    byAge
                        .all()
                        .orderBy(Person::age, descending = true)
                        .skip(n)
                        .ids(),
                    "descending skip $n",
                )
            }

            // the concat of every page equals the whole sequence, tie groups included
            var tiled = emptyList<String>()
            var number = 0
            while (true) {
                val tiles =
                    byAge
                        .all()
                        .orderBy(Person::age, descending = true)
                        .page(number, 7)
                        .ids()
                if (tiles.isEmpty()) break
                tiled = tiled + tiles
                number++
            }
            assertEquals(expected, tiled, "page tiling of 7")
            d.close()
        }

    @Test fun filteredQueriesKeepDroppingAfterTheFilter() =
        runTest {
            val (d, people) = seeded()
            val byAge = people.index(Person::age)
            people.reindex()

            // with filters the matches are re-checked, so the window drops after them as before — no served skip
            val mathDescending =
                byAge
                    .all()
                    .where { "math" in it.tags }
                    .orderBy(Person::age, descending = true)
                    .ids()
            assertEquals(listOf("c", "a", "e"), mathDescending)
            val filtered =
                byAge
                    .all()
                    .where { "math" in it.tags }
                    .orderBy(Person::age, descending = true)
                    .skip(1)
            assertEquals(listOf("a", "e"), filtered.ids())
            assertFalse(filtered.explain().contains("(served by the source"), filtered.explain())

            // filtered + reversed streams too, and drops on the streamed rows
            assertEquals(
                listOf("e"),
                byAge
                    .all()
                    .where { "math" in it.tags }
                    .reversed()
                    .skip(2)
                    .ids(),
            )

            // and the plain scan keeps its id order under a filter
            assertEquals(
                listOf("c", "d", "f"),
                people
                    .all()
                    .where { it.age > 30 }
                    .skip(1)
                    .ids(),
            )
            d.close()
        }

    @Test fun selectorOrderingsNeverStreamAndSkipSafely() =
        runTest {
            val (d, people) = seeded()
            val byAge = people.index(Person::age)
            people.reindex()
            val nameDesc =
                byAge
                    .all()
                    .toList()
                    .sortedWith(compareByDescending { it.second.name })
                    .map { it.first }

            assertEquals(
                nameDesc.drop(2),
                byAge
                    .all()
                    .orderBy(descending = true) { it.name }
                    .skip(2)
                    .ids(),
            )
            assertTrue(
                byAge
                    .all()
                    .orderBy(descending = true) { it.name }
                    .skip(2)
                    .explain()
                    .contains("in memory"),
            )
            d.close()
        }

    @Test fun multiValuedIndexRowsSkipRowPerEntryOnTheOldPaths() =
        runTest {
            val d = db()
            val people = d.collection<Person>("people")
            people.putAll(
                mapOf(
                    "m" to Person("M", 5, "m@x.org", listOf("t10")),
                    "p" to Person("P", 5, "p@x.org", listOf("t20", "t10")),
                    "q" to Person("Q", 5, "q@x.org", listOf("t20")),
                ),
            )
            val byTags = people.indexMany(Person::tags)
            people.reindex()

            // an indexMany row is one entry per tag: record p appears once per tag. Ordering by the whole
            // collection is not even expressible (a List is not Comparable), so no streaming claim exists:
            // every ordered path here is the old materialize-and-sort path, and the skip drops rows as before
            assertSkips({ n -> byTags.all().orderById().skip(n) }, listOf("m", "p", "p", "q"), "orderById ascending")
            assertSkips(
                { n -> byTags.all().orderById(descending = true).skip(n) },
                listOf("q", "p", "p", "m"),
                "orderById descending",
            )

            // no orderBy: the order is the index entries' own; a skip is still a plain drop of rows
            assertEquals(byTags.all().ids().drop(1), byTags.all().skip(1).ids())
            // a reversal streams the entries backwards (no comparator claim), rows one per entry
            assertEquals(
                byTags
                    .all()
                    .reversed()
                    .ids()
                    .drop(1),
                byTags
                    .all()
                    .reversed()
                    .skip(1)
                    .ids(),
            )
            // an eq slice + filter keeps the old skip-after-filter behavior too
            assertEquals(listOf("q"), byTags.eq("t20").skip(1).ids())
            assertEquals(
                listOf("q"),
                byTags
                    .eq("t20")
                    .where { it.age < 10 }
                    .skip(1)
                    .ids(),
            )
            d.close()
        }

    @Test fun orderingsTheRawWalkCannotProveAlwaysMaterialize() =
        runTest {
            val d = db()
            val people = d.collection<Person>("people")
            // UTF-16 code-unit order ('D800' < 'E000') puts the surrogate pair below U+E000, while the UTF-8
            // byte order of the encoded keys does not: only the materialized sort is provably right
            people.putAll(
                mapOf(
                    "at" to Person("\ud800\udc00", 1, "a@x.org"),
                    "e0" to Person("\ue000", 1, "e@x.org"),
                ),
            )
            val byName = people.index(Person::name)
            people.reindex()

            assertEquals(listOf("at", "e0"), byName.all().orderBy(Person::name).ids())
            assertEquals(listOf("e0", "at"), byName.all().orderBy(Person::name, descending = true).ids())
            assertTrue(
                byName
                    .all()
                    .orderBy(Person::name)
                    .explain()
                    .contains("in memory"),
            )

            // doubles: the encoding merges -0.0 with 0.0, which the comparator's total order keeps apart —
            // so a double order materializes, and its rows are the reference sort's rows
            val scores = d.collection<Scored>("s")
            val byScore = scores.index(Scored::score)
            scores.putAll(
                mapOf(
                    "a" to Scored(-2.0),
                    "b" to Scored(0.5),
                    "c" to Scored(1.5),
                ),
            )
            scores.reindex()
            assertEquals(listOf("a", "b", "c"), byScore.all().orderBy(Scored::score).ids())
            assertEquals(listOf("c", "b", "a"), byScore.all().orderBy(Scored::score, descending = true).ids())
            assertTrue(
                byScore
                    .all()
                    .orderBy(Scored::score)
                    .explain()
                    .contains("in memory"),
            )
            d.close()
        }

    @Test fun snapshotSourcedQueriesSkipTheSameWay() =
        runTest {
            val (d, people) = seeded()
            val byAge = people.index(Person::age)
            people.reindex()
            d.withSnapshot { snap ->
                val q = byAge.all().orderBy(Person::age, descending = true).skip(2)
                assertTrue(q.from(snap).explain().contains("(served by the source: keys only)"), q.from(snap).explain())
                assertEquals(listOf("d", "a", "b", "e"), q.from(snap).ids())
                // a write after the snapshot cannot leak into its pages
                people.putAll(mapOf("g" to p("Gus", 90)))
                assertEquals(listOf("d", "a", "b", "e"), q.from(snap).ids())
            }
            d.close()
        }
}
