// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.Serializable
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** One page with counter fields: a plain `var Long`, a nullable one, and a non-Long `var` for rejections. */
@Serializable
data class Page(
    val path: String,
    var hits: Long = 0,
    var visits: Long? = null,
    var label: String = "",
)

/** `increment()`: an atomic counter bump on one record's `var Long` (or nullable) property, in one transaction. */
class IncrementTest {
    private val fs = SyncFileSystem(FakeFileSystem())

    private suspend fun db() =
        treasureMap(Storage.directory(fs, "/inc")) {
            memTable = 4.kb
            blockBytes = 512
        }

    @Test fun incrementsByOneAndByDeltaReturningTheNewValue() =
        runTest {
            val d = db()
            val pages = d.collection<Page>("pages")
            pages.putAll(mapOf("a" to Page("/a"), "b" to Page("/b", hits = 9)))

            assertEquals(1L, pages.increment("a", Page::hits))
            assertEquals(2L, pages.increment("a", Page::hits))
            assertEquals(19L, pages.increment("b", Page::hits, delta = 10))
            assertEquals(19L, pages.get("b")!!.hits)
            // a negative delta is a decrement
            assertEquals(-3L, pages.increment("b", Page::hits, delta = -22))
            d.close()
        }

    @Test fun aNullFieldReadsAsZero() =
        runTest {
            val d = db()
            val pages = d.collection<Page>("pages")
            pages.put("a", Page("/a"))

            assertEquals(5L, pages.increment("a", Page::visits, delta = 5))
            assertEquals(5L, pages.get("a")!!.visits)
            d.close()
        }

    @Test fun aMissingRecordReturnsNullAndWritesNothing() =
        runTest {
            val d = db()
            val pages = d.collection<Page>("pages")

            assertNull(pages.increment("ghost", Page::hits))
            assertNull(pages.get("ghost"))
            d.close()
        }

    @Test fun aNonLongPropertyIsRejected() =
        runTest {
            val d = db()
            val pages = d.collection<Page>("pages")
            pages.put("a", Page("/a"))

            val e = assertFailsWith<TreasureMapException> { pages.increment("a", Page::label) }
            assertTrue(e.message!!.contains("needs a Long property"), e.message)
            d.close()
        }

    @Test fun anIndexedCounterMovesItsIndexEntries() =
        runTest {
            val d = db()
            val pages = d.collection<Page>("pages")
            val byHits = pages.index(Page::hits)
            pages.reindex()
            pages.put("a", Page("/a", hits = 10))

            pages.increment("a", Page::hits, delta = 5)

            assertEquals(listOf("a"), byHits.eq(15).ids())
            assertEquals(emptyList(), byHits.eq(10).ids())
            d.close()
        }

    @Test fun concurrentIncrementsAllLand() =
        runTest {
            val d = db()
            val pages = d.collection<Page>("pages")
            pages.put("a", Page("/a"))

            val results = (1..20).map { async { pages.increment("a", Page::hits) } }.awaitAll()

            assertEquals((1L..20L).toList(), results.map { it!! }.sorted(), "every writer saw a distinct next value")
            assertEquals(20L, pages.get("a")!!.hits)
            d.close()
        }

    @Test fun incrementsSurviveFlushAndReopen() =
        runTest {
            val d = db()
            val pages = d.collection<Page>("pages")
            pages.put("a", Page("/a"))
            pages.increment("a", Page::hits, delta = 7)
            d.flush()
            d.close()

            val again = treasureMap(Storage.directory(fs, "/inc"))
            val reopened = again.collection<Page>("pages")
            assertEquals(7L, reopened.get("a")!!.hits)
            again.close()
        }

    @Test fun snapshotsSeeTheOldCounter() =
        runTest {
            val d = db()
            val pages = d.collection<Page>("pages")
            pages.put("a", Page("/a", hits = 1))
            d.withSnapshot { snap ->
                pages.increment("a", Page::hits, delta = 4)

                val frozen =
                    pages
                        .all()
                        .from(snap)
                        .first()
                        .second
                assertEquals(1L, frozen.hits, "the snapshot keeps the pre-increment value")
            }
            assertEquals(5L, pages.get("a")!!.hits)
            d.close()
        }
}
