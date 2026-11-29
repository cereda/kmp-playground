// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap.daflkt

import kotlinx.coroutines.flow.count
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.Serializable
import okio.fakefilesystem.FakeFileSystem
import org.islandoftex.daflkt.DaflQuery
import org.islandoftex.treasuremap.OpenMode
import org.islandoftex.treasuremap.Storage
import org.islandoftex.treasuremap.SyncFileSystem
import org.islandoftex.treasuremap.TreasureMapCollection
import org.islandoftex.treasuremap.TreasureMapDb
import org.islandoftex.treasuremap.collection
import org.islandoftex.treasuremap.treasureMap
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The DaFLKt adapter end to end: daflkt queries evaluated as predicates over TreasureMap
 * collection queries. Pins the operator coverage a user can rely on (equality, numeric
 * comparisons, in-lists, string operators, existence operators, boolean logic with
 * parentheses and negation), the mapping contract (a null projection is a missing field:
 * `missing`/`has`/`not_in` see it, everything else is false), composition with the query
 * engine (further `where` stages), and the never-throws contract (an invalid daflkt query
 * filters everything out instead of failing). Runs on the synchronized fake file system so
 * the suite runs on every target the module ships (the fake FS refuses a second open while
 * handles live, so every test closes its writer before opening a follower — the same shape
 * the library's own ReadOnlyTest uses; the Windows coexistence semantics are certified by
 * the library's own suites, not here).
 */
class DaflktFilterTest {
    private val fake = FakeFileSystem()
    private val fs = SyncFileSystem(fake)

    @AfterTest
    fun checkNoOpenFiles() {
        fake.checkNoOpenFiles()
    }

    @Serializable
    data class Book(
        val title: String,
        val year: Int,
        val pages: Int? = null,
        val tags: List<String> = emptyList(),
    )

    private suspend fun library(): TreasureMapDb = treasureMap(Storage.directory(fs, "/lib"))

    private suspend fun TreasureMapDb.books(): TreasureMapCollection<Book> =
        collection<Book>("books").also { c ->
            c.putAll(
                mapOf(
                    "b1" to Book("A Song of Ice and Dragons", 1996, pages = 694, tags = listOf("fantasy", "classic")),
                    "b2" to Book("The Hobbit", 1937, pages = 310, tags = listOf("fantasy", "classic")),
                    "b3" to Book("Dragons of Autumn Twilight", 1984, tags = listOf("dragons")),
                    "b4" to Book("Do Androids Dream of Electric Sheep?", 1968, pages = 210),
                ),
            )
        }

    private fun DaflktColumns<Book>.defaultColumns() {
        field("title") { it.title }
        field("year") { it.year.toString() }
        field("pages") { it.pages?.toString() }
        field("tag") { it.tags.firstOrNull() }
    }

    @Test
    fun equalityAndBooleanLogicFilterTheCollection() =
        runTest {
            val db = library()
            val books = db.books()
            val hits =
                books.filterByDafl("title:contains:Dragons and year:<1990") { defaultColumns() }.toList()
            assertEquals(listOf("b3"), hits.map { it.first }, "and over two fields (field:value is EQUALITY)")
            assertEquals(
                listOf("b1", "b2"),
                books.filterByDafl("tag:fantasy and year:>1900") { defaultColumns() }.ids(),
                "and over the projection; the null tag of b4 is a missing property",
            )
            assertEquals(
                listOf("b3", "b4"),
                books.filterByDafl("not tag:fantasy") { defaultColumns() }.ids().sorted(),
                "negation: a missing field never equals, so NOT equals holds",
            )
            assertEquals(
                listOf("b1", "b2", "b4"),
                books.filterByDafl("(tag:fantasy and year:<2000) or title:ends_with:Sheep?") { defaultColumns() }.ids(),
                "parentheses group",
            )
            db.close()
        }

    @Test
    fun numericStringAndSetOperatorsWorkThroughProjections() =
        runTest {
            val db = library()
            val books = db.books()
            assertEquals(
                listOf("b1", "b3", "b4"),
                books.filterByDafl("year:>=1960 and year:<=2000 and title:!=Dragons") { defaultColumns() }.ids().sorted(),
                "numeric comparisons are Double-based on the projected strings; != is not-equals",
            )
            assertEquals(
                listOf("b1", "b2", "b3"),
                books.filterByDafl("tag:in:[fantasy,dragons]") { defaultColumns() }.ids(),
                "in-lists match the projected value (here through the default matcher)",
            )
            assertEquals(
                listOf("b1", "b3", "b4"),
                books.filterByDafl("title:not_in:[The Hobbit]") { defaultColumns() }.ids().sorted(),
                "not_in keeps the not-matching records",
            )
            assertEquals(
                listOf("b3"),
                books.filterByDafl("title:starts_with:Dragons") { defaultColumns() }.ids(),
            )
            assertEquals(
                listOf("b1", "b3"),
                books.filterByDafl("title:contains:Dragons") { defaultColumns() }.ids().sorted(),
            )
            db.close()
        }

    @Test
    fun aNullProjectionIsAMissingField() =
        runTest {
            val db = library()
            val books = db.books()
            // only b3 has pages == null
            assertEquals(listOf("b3"), books.filterByDafl("pages:missing") { defaultColumns() }.ids())
            // `has` is the negation: present AND non-blank
            assertEquals(
                listOf("b1", "b2", "b4"),
                books.filterByDafl("pages:has") { defaultColumns() }.ids().sorted(),
            )
            // not_in over a null projection is true (a missing property is not in any list) —
            // and so is not_in for every record whose value differs
            assertEquals(
                listOf("b2", "b3", "b4"),
                books.filterByDafl("pages:not_in:[694]") { defaultColumns() }.ids().sorted(),
            )
            // but an equality-shaped operator over a missing field is false
            assertTrue(books.filterByDafl("pages:1") { defaultColumns() }.toList().isEmpty())
            db.close()
        }

    @Test
    fun queriesComposeWithTheEngineAndUnknownFieldsStayMissing() =
        runTest {
            val db = library()
            val books = db.books()
            val hits =
                books
                    .filterByDafl("tag:fantasy and year:>1900") { defaultColumns() }
                    .where { it.pages == null || it.pages > 300 } // an ordinary further stage
                    .toList()
            assertEquals(listOf("b1", "b2"), hits.map { it.first }, "daflkt first, then a typed stage")

            // a query naming a field with NO column registered: the lookup resolves to null
            // (missing) — no crash, and the missing-shaped operators see it
            assertEquals(
                listOf("b1", "b2", "b3", "b4"),
                books.filterByDafl("nonexistent:missing") { defaultColumns() }.ids().sorted(),
            )
            assertTrue(books.filterByDafl("nonexistent:has") { defaultColumns() }.toList().isEmpty())
            db.close()
        }

    @Test
    fun anInvalidQueryFiltersEverythingOutInsteadOfThrowing() =
        runTest {
            val db = library()
            val books = db.books()
            // DaFLKt's contract: an unparsable query evaluates to false — the adapter must
            // surface that as an empty result, never an exception (a broken user filter
            // degrades to "no hits", which is observable and debuggable via parsedTree)
            assertTrue(books.filterByDafl("and and ::::") { defaultColumns() }.toList().isEmpty())
            assertTrue(books.filterByDafl("title:in:[unbalanced") { defaultColumns() }.toList().isEmpty())
            // the predicate form agrees with the query object's own evaluation
            val filter = DaflktFilter<Book>(DaflQuery("and and"), emptyMap())
            assertTrue(!filter.predicate().invoke(Book("x", 1)))
            db.close()
        }

    @Test
    fun theAdapterWorksOnAReadOnlyFollowerOpen() =
        runTest {
            val db = library()
            db.books()
            db.close()

            // a read-only follower sees the committed records and filters them the same way
            val follower = treasureMap(Storage.directory(fs, "/lib")) { openMode = OpenMode.ReadOnly }
            val books = follower.collection<Book>("books")
            assertEquals(
                listOf("b2"),
                books
                    .filterByDafl("year:<1950 and tag:fantasy") {
                        field("year") { it.year.toString() }
                        field("tag") { it.tags.firstOrNull() }
                    }.ids(),
                "daflkt filtering works on a read-only open",
            )
            follower.close()
        }

    @Test
    fun countsMatchDaflktsOwnEvaluation() =
        runTest {
            val db = library()
            val books = db.books()
            val query = "title:contains:and and year:>1900"
            assertEquals(
                books.all().toList().count { (_, record) ->
                    DaflQuery(query).evaluate { f ->
                        when (f) {
                            "title" -> record.title
                            "year" -> record.year.toString()
                            else -> null
                        }
                    }
                },
                books.filterByDafl(query) { defaultColumns() }.count(),
                "the adapter is exactly DaFLKt's own evaluation over the projection",
            )
            db.close()
        }
}
