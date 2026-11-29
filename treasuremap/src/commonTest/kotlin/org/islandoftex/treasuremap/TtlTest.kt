// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.Serializable
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

@Serializable
data class Note(
    val text: String,
)

/**
 * Per-record ttl: `put(id, value, ttl)` stores the expiry in the collection's own metadata space (no record
 * format change), every reader — point reads, queries, snapshots — stops seeing the record at the deadline,
 * and `purgeExpired()` reclaims the space physically. Time is injected, so the tests move the clock instead
 * of waiting.
 */
class TtlTest {
    private val fs = SyncFileSystem(FakeFileSystem())

    private var now = 1_000_000L

    private suspend fun db() =
        treasureMap(Storage.directory(fs, "/ttl")) {
            memTable = 4.kb
            blockBytes = 512
        }

    @Test fun anExpiredRecordVanishesFromReads() =
        runTest {
            val d = db()
            val notes = d.collection<Note>("notes")
            notes.nowSource = { now }
            notes.put("a", Note("hello"), ttl = 100.milliseconds)

            now += 50
            assertEquals("hello", notes.get("a")?.text)
            assertTrue(notes.exists("a"))
            assertEquals(1, notes.count())

            now += 100
            assertNull(notes.get("a"))
            assertFalse(notes.exists("a"))
            assertEquals(0, notes.count())
            assertTrue(notes.all().toList().isEmpty())
            d.close()
        }

    @Test fun queriesFilterExpiredRows() =
        runTest {
            val d = db()
            val notes = d.collection<Note>("notes")
            val byText = notes.index(Note::text)
            notes.reindex()
            notes.nowSource = { now }
            notes.put("a", Note("keep"), ttl = 100.milliseconds)
            notes.put("b", Note("keep"))
            notes.put("c", Note("keep"))

            now += 150
            assertEquals(listOf("b", "c"), notes.all().ids())
            assertEquals(listOf("b", "c"), byText.eq("keep").ids())
            assertEquals(listOf("c", "b"), byText.all().reversed().ids())
            assertEquals(2, notes.count())
            d.close()
        }

    @Test fun aPlainPutClearsTheTtlButUpdateKeepsIt() =
        runTest {
            val d = db()
            val notes = d.collection<Note>("notes")
            notes.nowSource = { now }
            notes.put("a", Note("v1"), ttl = 100.milliseconds)

            // a read-modify-write keeps the expiry (and does not extend it)
            notes.update("a") { Note("v2") }
            assertEquals(100L, notes.ttlOf("a")?.inWholeMilliseconds)

            // a plain overwrite clears it, like any replace
            notes.put("a", Note("v3"))
            assertNull(notes.ttlOf("a"))
            now += 500
            assertEquals("v3", notes.get("a")?.text)
            d.close()
        }

    @Test fun purgeExpiredDeletesExpiredRecordsPhysically() =
        runTest {
            val d = db()
            val notes = d.collection<Note>("notes")
            val byText = notes.index(Note::text)
            notes.reindex()
            notes.nowSource = { now }
            notes.put("gone", Note("short"), ttl = 10.milliseconds)
            notes.put("here", Note("long"))

            now += 100
            assertEquals(1, notes.purgeExpired())
            assertNull(notes.get("gone"))
            assertEquals(emptyList(), byText.eq("short").ids())
            assertEquals(listOf("here"), notes.all().ids())
            // the metadata space is empty now: a second purge is a no-op
            assertEquals(0, notes.purgeExpired())
            d.close()
        }

    @Test fun aTtlSurvivesIncrementFlushAndReopen() =
        runTest {
            val d = db()
            val pages = d.collection<Page>("pages")
            pages.reindex()
            pages.nowSource = { now }
            pages.put("a", Page("/a", hits = 1), ttl = 100.milliseconds)
            pages.increment("a", Page::hits) // a read-modify-write keeps the expiry
            assertEquals(100L, pages.ttlOf("a")?.inWholeMilliseconds)
            d.flush()
            d.close()

            val again = treasureMap(Storage.directory(fs, "/ttl"))
            val reopened = again.collection<Page>("pages")
            reopened.nowSource = { now }
            now += 50
            assertEquals(2L, reopened.get("a")!!.hits, "alive and incremented before the deadline")

            now += 100
            assertNull(reopened.get("a"))
            val ixAgain = reopened.index(Page::hits)
            assertEquals(emptyList(), ixAgain.eq(2).ids(), "the expired record's index rows are invisible too")
            assertEquals(1, reopened.purgeExpired())
            assertNull(reopened.get("a"))
            again.close()
        }

    @Test fun aSnapshotStopsSeeingTheRecordAtTheDeadline() =
        runTest {
            val d = db()
            val notes = d.collection<Note>("notes")
            notes.nowSource = { now }
            notes.put("a", Note("brief"), ttl = 100.milliseconds)
            d.withSnapshot { snap ->
                now += 150
                // the deadline is global wall-clock time, not the snapshot's own moment
                assertNull(notes.get("a", snap))
                assertTrue(
                    notes
                        .all()
                        .from(snap)
                        .toList()
                        .isEmpty(),
                )
            }
            d.close()
        }

    @Test fun aPlainPutAfterAReopenClearsAStaleOnDiskTtl() =
        runTest {
            val d = db()
            val notes = d.collection<Note>("notes")
            notes.nowSource = { now }
            notes.put("a", Note("v1"), ttl = 100.milliseconds)
            d.close()

            // the restart loses the session's hasTtl flag: the discovery must find the on-disk metadata,
            // or the overwrite below would silently keep the old deadline and the record would vanish
            val again = treasureMap(Storage.directory(fs, "/ttl"))
            val reopened = again.collection<Note>("notes")
            reopened.nowSource = { now }
            reopened.put("a", Note("v2"))
            now += 500
            assertEquals("v2", reopened.get("a")?.text, "the overwrite cleared the pre-restart expiry")
            again.close()
        }

    @Test fun aDeletedRecordLeavesNoTtlBehind() =
        runTest {
            val d = db()
            val notes = d.collection<Note>("notes")
            notes.nowSource = { now }
            notes.put("a", Note("v1"), ttl = 100.milliseconds)
            notes.delete("a")
            notes.put("a", Note("v2")) // a re-put without ttl must not inherit the deleted record's expiry
            now += 500
            assertEquals("v2", notes.get("a")?.text)
            d.close()
        }

    @Test fun deletingAnExpiredRecordRemovesItsMetadataToo() =
        runTest {
            val d = db()
            val notes = d.collection<Note>("notes")
            notes.nowSource = { now }
            notes.put("a", Note("v1"), ttl = 100.milliseconds)
            now += 100
            // the record is already invisible (getRaw filters the expired row), but its deadline is still on
            // disk: the delete must clear it, or a re-put would read the stale deadline and vanish again
            assertTrue(notes.deadlineOf("a", d) > 0L, "the deadline outlives the record's visibility")
            notes.delete("a")
            assertEquals(0L, notes.deadlineOf("a", d), "no stale deadline may survive the delete")
            notes.put("a", Note("v2"))
            now += 10_000
            assertEquals("v2", notes.get("a")?.text, "the re-put did not inherit the deleted expiry")
            d.close()
        }

    @Test fun clearRemovesTheMetadataSpaceToo() =
        runTest {
            val d = db()
            val notes = d.collection<Note>("notes")
            notes.nowSource = { now }
            notes.put("a", Note("x"), ttl = 50.milliseconds)
            notes.clear()

            notes.put("b", Note("fresh"))
            now += 200
            assertEquals("fresh", notes.get("b")?.text, "a record written after a clear never expires")
            d.close()
        }
}
