// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.Serializable
import okio.fakefilesystem.FakeFileSystem
import org.islandoftex.treasuremap.internal.prefixEnd
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

@Serializable
data class ProfileV1(
    val name: String,
    val age: Int,
)

@Serializable
data class Profile(
    val name: String,
    val age: Int,
    val city: String,
)

/**
 * The typed-collection catalog: batched catalog maintenance for big collections, index rebuilds that follow code
 * changes (migrations), the transaction rules around a collection's first use, and the raw-catalog/collection
 * boundary.
 */
class CatalogTest {
    private val fs = SyncFileSystem(FakeFileSystem())

    private suspend fun db() =
        treasureMap(Storage.directory(fs, "/c")) {
            memTable = 8.kb
            blockBytes = 512
        }

    @Test fun catalogWorkRunsInBatchesForBigCollections() =
        runTest {
            var d = db()
            val v1 = d.collection<ProfileV1>("bulk")
            v1.index("age") { it.age } // an index the newer code will not register anymore
            repeat(1200) { v1["k$it"] = ProfileV1("n$it", it) }
            d.close()

            // reopen: a migration, a dropped index and a new-version index, all over 1200 records —
            // every one of them must flush its write batch mid-way (they hold more than a batch each)
            d = db()
            val c =
                d.collection<Profile>("bulk", schemaVersion = 2) {
                    migrateFrom<ProfileV1>(1) { old -> Profile(old.name, old.age, "city-${old.age}") }
                }
            val byCity = c.index("city", version = 2) { it.city }
            assertEquals(1200, c.count())
            assertEquals("n7", c["k7"]!!.name)
            assertEquals(Profile("n9", 9, "city-9"), c["k9"])
            assertEquals(listOf("k11"), byCity.eq("city-11").ids())
            assertEquals(1200, byCity.all().count())
            d.close()

            // once more with the same definitions: nothing must rebuild, everything still reads
            d = db()
            val stable = d.collection<Profile>("bulk", schemaVersion = 2)
            assertEquals(1200, stable.count())
            assertEquals("n42", stable["k42"]!!.name)
            d.close()
        }

    @Test fun migrationUpgradesRecordsAndRebuildsIndexes() =
        runTest {
            var d = db()
            val v1 = d.collection<ProfileV1>("profiles")
            v1["a"] = ProfileV1("Ada", 36)
            v1["b"] = ProfileV1("Bob", 20)
            d.close()

            d = db()
            val v2 =
                d.collection<Profile>("profiles", schemaVersion = 2) {
                    migrateFrom<ProfileV1>(1) { old -> Profile(old.name, old.age, "city-${old.age}") }
                }
            val byCity = v2.index("city") { it.city }
            assertEquals(Profile("Ada", 36, "city-36"), v2["a"])
            assertEquals(listOf("b"), byCity.eq("city-20").ids())
            d.close()

            // Same version again: the migration must NOT run a second time (it could not decode V2 data as V1).
            d = db()
            val again =
                d.collection<Profile>("profiles", schemaVersion = 2) {
                    migrateFrom<ProfileV1>(1) { error("must not run again") }
                }
            assertEquals("Bob", again["b"]!!.name)
            d.close()

            // Older code refuses to touch newer data; newer code without a migration for the stored version refuses too.
            d = db()
            val olderCode = d.collection<ProfileV1>("profiles", schemaVersion = 1)
            assertFailsWith<TreasureMapException> { olderCode["a"] }
            val newerCode = d.collection<Profile>("profiles", schemaVersion = 3)
            assertFailsWith<TreasureMapException> { newerCode["a"] }
            d.close()
        }

    @Test fun indexesFollowTheCode() =
        runTest {
            var d = db()
            var people = d.collection<Person>("people")
            people.index("age") { it.age }
            people["a"] = Person("Ada", 36, "a@x")
            people["b"] = Person("Bob", 20, "b@x")
            d.close()

            // 1) A new index is backfilled on first use; the existing one is left alone.
            d = db()
            people = d.collection<Person>("people")
            val age = people.index("age") { it.age }
            val name = people.index("name") { it.name }
            assertEquals(listOf("a"), name.eq("Ada").ids())
            assertEquals(listOf("b", "a"), age.all().ids())
            d.close()

            // 2) Bumping the version rebuilds an index whose extraction logic changed.
            d = db()
            people = d.collection<Person>("people")
            val decade = people.index("age", version = 2) { it.age / 10 }
            people.index("name") { it.name }
            assertEquals(listOf("a"), decade.eq(3).ids())
            assertEquals(listOf("b"), decade.eq(2).ids())
            d.close()

            // 3) An index that is no longer registered is dropped from the file.
            d = db()
            people = d.collection<Person>("people")
            people.index("age", version = 2) { it.age / 10 }
            assertEquals(2, people.count()) // first use triggers the synchronization
            val namePrefix = people.indexPrefix("name")
            assertEquals(0, d.scan(namePrefix, prefixEnd(namePrefix)).toList().size)
            d.close()

            // 4) Adding a unique index over existing duplicates fails, and changes nothing.
            d = db()
            people = d.collection<Person>("people")
            people["c"] = Person("Cy", 50, "a@x") // same email as Ada
            d.close()

            d = db()
            people = d.collection<Person>("people")
            people.index("age", version = 2) { it.age / 10 }
            people.index("email", unique = true) { it.email }
            assertFailsWith<TreasureMapException> { people.count() }
            d.close()

            d = db()
            people = d.collection<Person>("people")
            val stillFine = people.index("age", version = 2) { it.age / 10 }
            assertEquals(3, people.count()) // the database is intact and usable
            assertEquals(listOf("c"), stillFine.eq(5).ids())
            d.close()
        }

    @Test fun aRolledBackTransactionDoesNotMarkTheCollectionReady() =
        runTest {
            val d = db()
            val c = d.collection<Person>("p")
            c.index("age") { it.age }
            assertFailsWith<IllegalStateException> {
                d.transaction {
                    c["x"] = Person("X", 1, "x@x")
                    error("boom")
                }
            }
            assertNull(c["x"]) // rolled back
            c["y"] = Person("Y", 2, "y@x") // and the collection still works
            assertEquals(listOf("y"), c.all().ids())
            d.close()
        }

    @Test fun catalogEntriesDoNotLeakIntoCollections() =
        runTest {
            val d = db()
            val c = d.collection<Person>("p")
            c["a"] = Person("Ada", 36, "a@x")
            assertEquals(listOf("a"), c.all().ids())
            assertEquals(1, c.count())
            d.close()
        }
}
