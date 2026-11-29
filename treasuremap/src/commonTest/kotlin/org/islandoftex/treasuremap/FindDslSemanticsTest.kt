// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.Serializable
import okio.fakefilesystem.FakeFileSystem
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

@Serializable
data class Gadget(
    val label: String,
    val weight: Double? = null,
    val tags: List<String> = emptyList(),
)

/** Random conditions over [Person], for checking that an index never changes what a query returns. */
private class RandomConditions(
    private val rnd: Random,
    private val names: List<String>,
    private val tagPool: List<String>,
) {
    fun leaf(): Condition<Person> =
        when (rnd.nextInt(10)) {
            0 -> {
                Person::age eq rnd.nextInt(0, 100)
            }

            1 -> {
                Person::age gt rnd.nextInt(0, 100)
            }

            2 -> {
                Person::age gte rnd.nextInt(0, 100)
            }

            3 -> {
                Person::age lt rnd.nextInt(0, 100)
            }

            4 -> {
                Person::age lte rnd.nextInt(0, 100)
            }

            5 -> {
                val a = rnd.nextInt(0, 100)
                Person::age between (a..(a + rnd.nextInt(0, 30)))
            }

            6 -> {
                Person::age isIn (List(rnd.nextInt(1, 4)) { rnd.nextInt(0, 100) })
            }

            7 -> {
                Person::name startsWith (names[rnd.nextInt(names.size)].take(rnd.nextInt(1, 3)))
            }

            8 -> {
                Person::tags contains tagPool[rnd.nextInt(tagPool.size)]
            }

            else -> {
                Person::name neq names[rnd.nextInt(names.size)]
            }
        }

    fun tree(depth: Int): Condition<Person> =
        if (depth == 0 || rnd.nextInt(3) == 0) {
            leaf()
        } else {
            when (rnd.nextInt(4)) {
                0 -> tree(depth - 1) and tree(depth - 1)
                1 -> tree(depth - 1) or tree(depth - 1)
                2 -> !tree(depth - 1)
                else -> leaf()
            }
        }
}

/**
 * The find DSL's semantics: conditions select exactly the records they describe, the query planner picks the right
 * index automatically, an index never changes what a query returns, and the semantics hold on nullable and negative
 * keys, on queries and property ordering alike, and after a reopen.
 */
class FindDslSemanticsTest {
    private val fs = SyncFileSystem(FakeFileSystem())

    private suspend fun db() =
        treasureMap(Storage.directory(fs, "/dsl")) {
            memTable = 8.kb
            blockBytes = 512
        }

    private suspend fun people(d: TreasureMapDb): TreasureMapCollection<Person> {
        val people =
            d.collection<Person>("people") {
                index(Person::age)
                index(Person::name)
                indexMany(Person::tags)
                index(Person::email, unique = true)
            }
        people.putAll(
            mapOf(
                "a" to Person("Ada", 36, "ada@x.org", listOf("math", "uk")),
                "b" to Person("Bob", 20, "bob@x.org"),
                "c" to Person("Cy", 55, "cy@x.org", listOf("math")),
                "d" to Person("Di", 41, "di@x.org", listOf("uk")),
                "e" to Person("Ed", 20, "ed@x.org", listOf("math")),
                "f" to Person("Flo", 70, "flo@x.org"),
            ),
        )
        return people
    }

    private suspend fun Query<Person>.sortedIds(): List<String> = orderById().ids()

    @Test fun conditionsSelectTheRightRecords() =
        runTest {
            val d = db()
            val people = people(d)

            assertEquals(listOf("c", "d", "f"), people.find(Person::age gte 40).sortedIds())
            assertEquals(listOf("a", "d"), people.find(Person::age between (30..50)).sortedIds())
            assertEquals(listOf("b", "e", "f"), people.find(Person::age isIn listOf(20, 70)).sortedIds())
            assertEquals(listOf("a"), people.find(Person::name startsWith "A").sortedIds())
            assertEquals(listOf("a", "c", "e"), people.find(Person::tags contains "math").sortedIds())
            assertEquals(listOf("d"), people.find(Person::email eq "di@x.org").sortedIds())

            assertEquals(listOf("a", "d"), people.find { (Person::age gt 30) and (Person::tags contains "uk") }.sortedIds())
            assertEquals(listOf("b", "e", "f"), people.find { (Person::age lt 25) or (Person::name startsWith "F") }.sortedIds())
            assertEquals(listOf("c", "f"), people.find(!(Person::age lt 50)).sortedIds())
            assertEquals(listOf("b", "c", "d", "e", "f"), people.find(Person::name neq "Ada").sortedIds())

            // strict comparisons are exact even though the index range they use is inclusive
            assertEquals(listOf("c", "d", "f"), people.find(Person::age gt 36).sortedIds())
            assertEquals(listOf("a", "b", "e"), people.find(Person::age lt 41).sortedIds())

            assertEquals(listOf("a", "b", "c", "d", "e", "f"), people.find(allOf<Person>()).sortedIds())
            assertEquals(emptyList(), people.find(anyOf<Person>()).sortedIds())
            assertEquals(listOf("a", "c"), people.find(allOf(Person::tags contains "math", Person::age gt 30)).sortedIds())
            d.close()
        }

    @Test fun theRightIndexIsChosenAutomatically() =
        runTest {
            val d = db()
            val people = people(d)

            assertTrue(people.find(Person::age gte 40).explain().contains("index 'age'"))
            assertTrue(people.find(Person::tags contains "math").explain().contains("index 'tags'"))
            assertTrue(people.find(Person::name startsWith "A").explain().contains("index 'name'"))
            // AND: the indexable side drives, the other side is just a filter
            assertTrue(people.find { (Person::age gt 30) and (Person::name neq "x") }.explain().contains("index 'age'"))
            // AND: the more selective index wins (an equality beats a range)
            assertTrue(people.find { (Person::age gte 10) and (Person::email eq "ed@x.org") }.explain().contains("index 'email'"))
            // OR: every branch is indexed, so the result is a union of two index ranges
            val union = people.find { (Person::age gt 60) or (Person::tags contains "uk") }.explain()
            assertTrue(union.contains("OR") && union.contains("index 'age'") && union.contains("index 'tags'"))

            // nothing to use: scan
            assertTrue(people.find(Person::name neq "x").explain().contains("scan 'people'"))
            assertTrue(people.find(!(Person::age lt 50)).explain().contains("scan 'people'"))
            assertTrue(people.find { (Person::age gt 30) or (Person::name neq "x") }.explain().contains("scan 'people'"))
            d.close()
        }

    @Test fun anIndexNeverChangesTheResult() =
        runTest(timeout = 3.minutes) {
            val d = db()
            val people =
                d.collection<Person>("people") {
                    index(Person::age)
                    index(Person::name)
                    indexMany(Person::tags)
                }
            val rnd = Random(5)
            val names = listOf("Ada", "Alan", "Bob", "Cy", "Di", "Ed", "Flo", "Grace", "Hal", "Ivy")
            val tagPool = listOf("math", "uk", "os", "navy", "art", "bio")
            val data =
                (0 until 250).associate { i ->
                    "p${i.toString().padStart(3, '0')}" to
                        Person(
                            names[rnd.nextInt(names.size)],
                            rnd.nextInt(0, 100),
                            "e$i@x.org",
                            tagPool.shuffled(rnd).take(rnd.nextInt(0, 4)),
                        )
                }
            people.putAll(data)

            val conditions = RandomConditions(rnd, names, tagPool)

            repeat(400) { n ->
                val condition = conditions.tree(3)
                val expected = data.filter { condition.matches(it.value) }.keys.sorted()
                val query = people.find(condition)
                assertEquals(expected, query.orderById().ids(), "condition #$n, plan:\n${query.explain()}")
            }
            d.close()
        }

    @Test fun nullableAndNegativeNumbers() =
        runTest {
            val d = db()
            val gadgets = d.collection<Gadget>("gadgets") { index(Gadget::weight) }
            gadgets.putAll(
                mapOf(
                    "a" to Gadget("A", -2.5),
                    "b" to Gadget("B", -0.5),
                    "c" to Gadget("C", 0.0),
                    "d" to Gadget("D", 1.5),
                    "e" to Gadget("E", 3.0),
                    "n" to Gadget("N", null),
                ),
            )

            suspend fun ids(c: Condition<Gadget>) = gadgets.find(c).orderById().ids()

            assertEquals(listOf("b", "c", "d"), ids(Gadget::weight between (-1.0..2.0)))
            assertEquals(listOf("a", "b"), ids(Gadget::weight lt 0.0))
            assertEquals(listOf("d", "e"), ids(Gadget::weight gt 0.0))
            assertEquals(listOf("c"), ids(Gadget::weight eq 0.0))
            assertEquals(listOf("n"), ids(Gadget::weight.isNull()))
            assertEquals(listOf("a", "b", "c", "d", "e"), ids(Gadget::weight.isNotNull()))
            assertEquals(listOf("a", "b", "c", "d", "e", "n"), ids(Gadget::weight neq 99.0)) // a null weight is "not equal"

            // ordering by a nullable property: nulls first when ascending, last when descending
            assertEquals(listOf("n", "a", "b", "c", "d", "e"), gadgets.all().orderBy(Gadget::weight).ids())
            assertEquals(listOf("e", "d", "c", "b", "a", "n"), gadgets.all().orderBy(Gadget::weight, descending = true).ids())
            d.close()
        }

    @Test fun conditionsWorkOnQueriesAndOrderingByProperty() =
        runTest {
            val d = db()
            val people = people(d)
            assertEquals(listOf("Ada", "Bob", "Cy", "Di", "Ed", "Flo"), people.all().orderBy(Person::name).select { it.name })
            assertEquals(listOf("f", "c", "d", "a", "b", "e"), people.all().orderBy(Person::age, descending = true).ids())
            assertEquals(
                listOf("c", "d", "f"),
                people
                    .all()
                    .where(Person::age gte 40)
                    .orderById()
                    .ids(),
            )
            assertEquals(
                listOf("c"),
                people
                    .all()
                    .where(Person::age gte 40)
                    .where(Person::tags contains "math")
                    .ids(),
            )
            d.close()
        }

    @Test fun propertyIndexesSurviveReopeningAndStillDrivePlans() =
        runTest {
            var d = db()
            people(d)
            d.close()

            d = db()
            val people =
                d.collection<Person>("people") {
                    index(Person::age)
                    index(Person::name)
                    indexMany(Person::tags)
                    index(Person::email, unique = true)
                }
            assertEquals(listOf("c", "d", "f"), people.find(Person::age gte 40).orderById().ids())
            assertTrue(people.find(Person::age gte 40).explain().contains("index 'age'"))
            d.close()
        }

    @Test fun keyTypesAreFixedAtRegistration() =
        runTest {
            val d = db()
            val c = d.collection<Person>("p")
            // An unsupported key type is rejected immediately, not at the first write.
            assertFailsWith<IllegalArgumentException> { c.index("tags") { it.tags } }

            // On Kotlin/JS every number is a JS number, so 3.0 "is Int": integral doubles must still sort with the others.
            val g = d.collection<Gadget>("gadgets") { index(Gadget::weight) }
            g.putAll(
                mapOf(
                    "a" to Gadget("A", 3.0),
                    "b" to Gadget("B", 2.5),
                    "c" to Gadget("C", -1.0),
                    "d" to Gadget("D", -0.5),
                    "e" to Gadget("E", 0.0),
                ),
            )
            assertEquals(listOf("c", "d", "e", "b", "a"), g.find(Gadget::weight between (-10.0..10.0)).orderBy(Gadget::weight).ids())
            assertEquals(listOf("d", "e", "b"), g.find(Gadget::weight between (-0.5..2.5)).orderBy(Gadget::weight).ids())
            d.close()
        }
}
