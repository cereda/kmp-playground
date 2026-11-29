// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap.daflkt

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.Serializable
import okio.fakefilesystem.FakeFileSystem
import org.islandoftex.treasuremap.OpenMode
import org.islandoftex.treasuremap.Storage
import org.islandoftex.treasuremap.SyncFileSystem
import org.islandoftex.treasuremap.TreasureMapCollection
import org.islandoftex.treasuremap.collection
import org.islandoftex.treasuremap.treasureMap
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * The index-aware translation (`findByDafl`) against the predicate path (`filterByDafl`):
 * the translated condition is a SUPERSET that the indexes serve, the full DaFLKt predicate
 * re-checks every candidate, so the EQUIVALENCE the suite pins is "both entries answer the
 * same records for the same query" — over equality, numeric comparisons, in/not_in,
 * starts_with, existence operators, boolean logic with parentheses and negation. Also
 * pinned: the translation's refusals (the string-family operators with no index-served
 * counterpart, an unregistered field, a query value that fails the column's parse) fail
 * loudly with [DaflktTranslationException] instead of silently degrading, and the re-check
 * catches the semantic drift a typed comparison could introduce (DaFLKt's `has` is
 * non-blank, its typed counterpart is non-null). Runs on the synchronized fake file
 * system; every test closes its writer before opening a follower.
 */
class DaflktTranslationTest {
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
        val tag: String = "",
    )

    private suspend fun writer() =
        treasureMap(Storage.directory(fs, "/lib")).also { db ->
            db.collection<Book>("books").putAll(
                mapOf(
                    "b1" to Book("Dragons of Autumn Twilight", 1984, pages = 320, tag = "fantasy"),
                    "b2" to Book("The Hobbit", 1937, pages = 310, tag = "fantasy"),
                    "b3" to Book("Neuromancer", 1984, pages = 271, tag = "cyberpunk"),
                    "b4" to Book("Snow Crash", 1992, tag = "cyberpunk"),
                    "b5" to Book("Approaching Empty", 2021, pages = 0, tag = ""),
                ),
            )
        }

    // the columns the queries use: typed, comparable — the translation's requirement
    private fun DaflktTypedColumns<Book>.bookColumns() {
        column("title", Book::title) { it }
        column("year", Book::year) { it.toInt() }
        column("pages", Book::pages) { it.toInt() }
        column("tag", Book::tag) { it }
    }

    @Test
    fun translatedAndPredicatePathsAnswerTheSameRecords() =
        runTest {
            val db = writer()
            val books = db.collection<Book>("books")
            val queries =
                listOf(
                    "year:1984", // equality
                    "year:>1984",
                    "year:>=1984",
                    "year:<1984",
                    "year:<=1984", // the numeric family
                    "year:>=1984 and year:<1993", // a range
                    "tag:in:[fantasy,cyberpunk]", // membership
                    "tag:not_in:[fantasy]", // negated membership (blank/missing tags stay NOT-IN, DaFLKt's rule)
                    "title:starts_with:Dragons", // the string prefix
                    "pages:missing", // null projections
                    "pages:has", // the negation of missing
                    "year:>=1984 and (tag:cyberpunk or pages:missing)", // logic with grouping
                    "not tag:fantasy", // negation
                    "not (year:<1984 or tag:fantasy)", // a negated group
                    "year:1984 and not title:starts_with:Dragons", // equality under negation
                )
            for (query in queries) {
                val byPredicate =
                    books
                        .filterByDafl(query) {
                            field("title") { it.title }
                            field("year") { it.year.toString() }
                            field("pages") { it.pages?.toString() }
                            field("tag") { it.tag.ifBlank { null } }
                        }.ids()
                val byTranslation = books.findByDafl(query) { bookColumns() }.ids()
                assertEquals(byPredicate, byTranslation, "the paths disagree on '$query'")
            }
            db.close()
        }

    @Test
    fun theTranslationRefusesWhatNoIndexCanServe() =
        runTest {
            val db = writer()
            val books = db.collection<Book>("books")
            for (
            query in
            listOf(
                "title:contains:Dragons",
                "title:ends_with:Twilight",
                "title:matches:.*Dragons.*",
                "title:not_starts_with:Dragons",
            )
            ) {
                val e =
                    assertFailsWith<DaflktTranslationException>("'$query' must refuse the translation") {
                        books.findByDafl(query) { bookColumns() }
                    }
                assertTrue("filterByDafl" in "${e.message}", "the refusal points at the predicate path: ${e.message}")
            }
            db.close()
        }

    @Test
    fun theTranslationRefusesUnknownFieldsAndUnparsableValues() =
        runTest {
            val db = writer()
            val books = db.collection<Book>("books")
            // no column registered for the field
            assertFailsWith<DaflktTranslationException> { books.findByDafl("subject:x") { bookColumns() } }
            // the query's value does not parse into the column's type
            assertFailsWith<DaflktTranslationException> { books.findByDafl("year:the-eighties") { bookColumns() } }
            db.close()
        }

    @Test
    fun theReCheckCatchesTypedVersusDaflktSemanticDrift() =
        runTest {
            val db = writer()
            val books = db.collection<Book>("books")
            // DaFLKt's `has` means NON-BLANK; the typed condition only knows non-null. b5's tag
            // is the EMPTY string: the index-served candidate set includes it, the re-check
            // rejects it — the final answer is daflkt's, which is the point of the re-check.
            assertEquals(
                listOf("b1", "b2", "b3", "b4"),
                books.findByDafl("tag:has") { bookColumns() }.ids().sorted(),
            )
            // an unparsable query is NOT the translation's business: the parse error is an
            // evaluation-time false (DaFLKt's contract) — an INVALID query still filters all
            assertTrue(books.filterByDafl("and and ::::") { }.toList().isEmpty())
            db.close()
        }

    @Test
    fun theTranslatedPathComposesWithTheEngine() =
        runTest {
            val db = writer()
            val books = db.collection<Book>("books")
            val hits =
                books
                    .findByDafl("tag:cyberpunk and year:>=1984") { bookColumns() }
                    .where { it.pages == null || it.pages < 300 } // an ordinary further stage
                    .ids()
                    .sorted()
            assertEquals(listOf("b3", "b4"), hits, "index-served, re-checked, then a typed stage")
            db.close()
        }

    @Test
    fun theIndexServedPathSurvivesReopenAndFollowers() =
        runTest {
            val db = writer()
            db.collection<Book>("books").index(Book::year)
            db.close()

            // a fresh open: the translated path answers from the reopened database's indexes
            val again = treasureMap(Storage.directory(fs, "/lib"))
            assertEquals(
                listOf("b1", "b3"),
                again
                    .collection<Book>("books")
                    .findByDafl("year:1984") { bookColumns() }
                    .ids()
                    .sorted(),
            )
            again.close()

            // a read-only follower: the translated path works there too (the snapshot's indexes)
            val follower = treasureMap(Storage.directory(fs, "/lib")) { openMode = OpenMode.ReadOnly }
            assertEquals(
                listOf("b4"),
                follower.collection<Book>("books").findByDafl("year:>1984 and tag:cyberpunk") { bookColumns() }.ids(),
            )
            follower.close()
        }
}
