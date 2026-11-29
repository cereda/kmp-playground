// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.Serializable
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@Serializable
private data class Small(
    val a: Byte,
    val b: Short,
)

/**
 * Typed CRUD and queries end to end: the put/get/update/delete lifecycle, index consistency across mutations,
 * filter/order/skip/limit/paging combinations, terminal operations, and query-based update and delete.
 */
class CrudQueryTest {
    private val fs = SyncFileSystem(FakeFileSystem())

    private suspend fun db() =
        treasureMap(Storage.directory(fs, "/q")) {
            memTable = 8.kb
            blockBytes = 512
        }

    private fun p(
        name: String,
        age: Int,
        vararg tags: String,
    ) = Person(name, age, "${name.lowercase()}@x.org", tags.toList())

    // -------------------------------------------------------------------------- CRUD

    @Test fun crudLifecycle() =
        runTest {
            val d = db()
            val c = d.collection<Person>("p")
            val ada = p("Ada", 36)

            c.insert("a", ada) // create
            assertFailsWith<DuplicateIdException> { c.insert("a", ada) }
            assertEquals(ada, c["a"]) // read
            assertEquals(ada, c.getOrThrow("a"))
            assertFailsWith<NotFoundException> { c.getOrThrow("missing") }
            assertTrue(c.exists("a"))
            assertTrue("a" in c)
            assertFalse("zz" in c)

            assertFalse(c.replace("missing", ada)) // update
            assertTrue(c.replace("a", ada.copy(age = 37)))
            assertEquals(38, c.update("a") { it.copy(age = it.age + 1) }?.age)
            assertNull(c.update("missing") { it })
            assertEquals(38, c["a"]!!.age)

            c.putAll(mapOf("b" to p("Bob", 20), "c" to p("Cy", 55))) // bulk create/update
            assertEquals(3, c.count())
            assertEquals(setOf("a", "b"), c.getAll(listOf("a", "b", "zz")).keys)

            c.delete("a") // delete
            c.delete("a") // idempotent
            assertTrue(c.remove("b"))
            assertFalse(c.remove("b"))
            c.deleteAll(listOf("c", "never-existed"))
            assertTrue(c.isEmpty())
            d.close()
        }

    @Test fun crudKeepsIndexesConsistent() =
        runTest {
            val d = db()
            val c = d.collection<Person>("p")
            val byAge = c.index("age") { it.age }
            val byEmail = c.index("email", unique = true) { it.email }

            c.insert("a", p("Ada", 36))
            assertFailsWith<TreasureMapException> { c.insert("z", p("Ada", 10)) } // same email
            assertNull(c["z"])
            assertEquals(listOf("a"), byAge.eq(36).ids())

            c.update("a") { it.copy(age = 40) }
            assertEquals(emptyList(), byAge.eq(36).ids())
            assertEquals(listOf("a"), byAge.eq(40).ids())

            assertTrue(c.remove("a"))
            assertEquals(emptyList(), byAge.all().ids())
            assertEquals(emptyList(), byEmail.all().ids())

            c.putAll((1..20).associate { "k$it" to p("N$it", it) })
            assertEquals(20, byAge.all().count())
            c.clear()
            assertEquals(0, c.count())
            assertEquals(0, byAge.all().count())
            assertEquals(0, byEmail.all().count())
            d.close()
        }

    // -------------------------------------------------------------------------- queries

    private suspend fun seed(d: TreasureMapDb): TreasureMapCollection<Person> {
        val c = d.collection<Person>("people")
        c.putAll(
            mapOf(
                "a" to p("Ada", 36, "math", "uk"),
                "b" to p("Bob", 20),
                "c" to p("Cy", 55, "math"),
                "d" to p("Di", 41, "uk"),
                "e" to p("Ed", 20, "math"),
                "f" to p("Flo", 70),
            ),
        )
        return c
    }

    @Test fun filterOrderSkipLimitPage() =
        runTest {
            val d = db()
            val people = seed(d)

            assertEquals(listOf("c", "d", "f"), people.where { it.age >= 40 }.ids())
            assertEquals(
                listOf("c", "d", "f"),
                people
                    .all()
                    .where { it.age >= 40 }
                    .where { it.name.length <= 3 }
                    .ids(),
            )
            assertEquals(listOf("f", "c", "d", "a", "b", "e"), people.all().orderBy(descending = true) { it.age }.ids())
            assertEquals(
                listOf("b", "e", "a", "d", "c", "f"),
                people
                    .all()
                    .orderBy { it.age }
                    .orderBy { it.name }
                    .ids(),
            )
            assertEquals(
                listOf("e", "a"),
                people
                    .all()
                    .orderBy { it.age }
                    .skip(1)
                    .limit(2)
                    .ids(),
            )
            assertEquals(
                listOf("a", "d"),
                people
                    .all()
                    .orderBy { it.age }
                    .page(1, 2)
                    .ids(),
            )
            assertEquals(listOf("f", "e", "d", "c", "b", "a"), people.all().orderById(descending = true).ids())
            d.close()
        }

    @Test fun indexQueriesAndCombinations() =
        runTest {
            val d = db()
            val people = seed(d)
            val byAge = people.index("age") { it.age }
            val byName = people.index("name") { it.name }
            val byTag = people.indexMany("tag") { it.tags }
            people.reindex()

            assertEquals(listOf("a", "e"), byTag.eq("math").where { it.age < 40 }.ids()) // index + filter
            assertEquals(listOf("a", "d"), (byAge.between(30, 60) and byTag.eq("uk")).ids()) // AND keeps left order
            assertEquals(listOf("a", "b", "d", "e"), (byAge.eq(20) or byTag.eq("uk")).ids()) // OR is in id order
            assertEquals(listOf("b", "e", "f"), byAge.oneOf(listOf(20, 70)).ids())
            assertEquals(listOf("d"), byName.startsWith("D").ids())
            assertEquals(listOf("b"), byName.startsWith("B").ids())
            assertEquals(listOf("f", "c", "d", "a", "e", "b"), byAge.all().reversed().ids())
            assertEquals(listOf("b", "e"), byAge.atMost(20).ids())
            d.close()
        }

    @Test fun terminalOperations() =
        runTest {
            val d = db()
            val people = seed(d)
            val byAge = people.index("age") { it.age }
            people.reindex()

            assertEquals(listOf("Ada", "Bob", "Cy", "Di", "Ed", "Flo"), people.all().select { it.name })
            assertEquals(242, people.all().fold(0) { acc, person -> acc + person.age })
            assertEquals(2, people.where { it.age == 20 }.count())
            assertFalse(byAge.eq(99).any())
            assertTrue(byAge.eq(70).any())
            assertEquals("f", byAge.eq(70).first().first)
            assertNull(byAge.eq(99).firstOrNull())
            assertFailsWith<NoSuchElementException> { byAge.eq(99).first() }
            assertTrue(byAge.between(10, 40).explain().contains("index 'age'"))
            assertTrue((byAge.eq(20) and byAge.eq(36)).explain().contains("AND"))
            d.close()
        }

    @Test fun queryBasedUpdateAndDelete() =
        runTest {
            val d = db()
            val people = seed(d)
            val byAge = people.index("age") { it.age }
            people.reindex()

            assertEquals(2, people.where { it.age < 30 }.update { it.copy(age = it.age + 1) })
            assertEquals(listOf("b", "e"), byAge.eq(21).ids()) // index entries moved with the records
            assertEquals(1, people.where { it.age > 60 }.delete())
            assertNull(people["f"])
            assertEquals(emptyList(), byAge.eq(70).ids())
            assertEquals(5, people.count())
            d.close()
        }

    @Test fun queriesInsideTransactionsAndSnapshots() =
        runTest {
            val d = db()
            val people = seed(d)
            val byAge = people.index("age") { it.age }
            people.reindex()

            d.transaction {
                people.put("g", p("Gus", 99))
                assertEquals(listOf("g"), byAge.atLeast(90).ids()) // an index query sees staged writes
                assertEquals(7, people.count())
            }
            d.withSnapshot { snap ->
                people.put("h", p("Hal", 98))
                assertEquals(listOf("g"), byAge.atLeast(90).from(snap).ids())
                assertEquals(listOf("h", "g"), byAge.atLeast(90).ids())
            }
            d.close()
        }

    // -------------------------------------------------------------------------- storage symmetry

    @Test fun directoryAndSingleFileStorageBehaveTheSame() =
        runTest {
            suspend fun exercise(storage: Storage): List<String> {
                val d =
                    treasureMap(storage) {
                        memTable = 8.kb
                        blockBytes = 512
                    }
                val people = seed(d)
                val byAge = people.index("age") { it.age }
                people.reindex()
                val out = byAge.between(20, 41).ids()
                d.close()
                val again = treasureMap(storage)
                val reopened = again.collection<Person>("people").all().ids()
                again.close()
                return out + reopened
            }
            val host = FakeFileSystem()
            assertEquals(exercise(Storage.directory(fs, "/sym-dir")), exercise(Storage.file(host, "/sym.tmap")))
        }

    @Test fun largeIndexQueriesAreFetchedInBatches() =
        runTest {
            val d = db()
            val c = d.collection<Person>("p")
            val same = c.index("same") { it.age }
            c.putAll((0 until 700).associate { "k${it.toString().padStart(4, '0')}" to p("N$it", 1) })

            assertEquals(700, same.eq(1).count()) // crosses several batch boundaries
            assertEquals(listOf("k0000", "k0001", "k0002"), same.eq(1).limit(3).ids())
            assertEquals(
                10,
                same
                    .eq(1)
                    .skip(300)
                    .limit(10)
                    .count(),
            )
            assertEquals(
                "k0300",
                same
                    .eq(1)
                    .skip(300)
                    .first()
                    .first,
            )

            d.transaction {
                // staged writes are visible to batched fetches
                c.put("zzz", p("Z", 1))
                c.delete("k0000")
                assertEquals(700, same.eq(1).count())
                assertEquals("k0001", same.eq(1).first().first)
            }
            d.close()
        }

    @Test fun byteAndShortIndexKeysRoundTrip() =
        runTest {
            val d = db()
            val c = d.collection<Small>("s")
            val byA = c.index(Small::a)
            val byB = c.index(Small::b)
            c.put("x", Small(1, 100))
            c.put("y", Small(-1, -100))

            assertEquals(listOf("x"), byA.eq(1).ids())
            assertEquals(listOf("y"), byA.eq(-1).ids())
            assertEquals(listOf("x"), byB.eq(100).ids())
            assertEquals(listOf("y"), byB.eq(-100).ids())
            assertEquals(emptyList(), byA.eq(0).ids())
            d.close()
        }
}
