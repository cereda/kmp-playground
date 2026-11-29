// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap

import kotlinx.coroutines.flow.count
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.Serializable
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Cross-process read-only followers (`openMode = OpenMode.ReadOnly`) on the fake file system: every capability a
 * writer owns — writes, sync, flush/compaction, incremental backups, the change feed — is refused with a clear
 * error, while reads, typed collections, `verify()` and backups *from* a follower work, and a read-only open
 * neither creates storage nor claims the LOCK. The coexistence tests (a follower open while a writer holds the
 * manifest and WAL handles) need a file system that actually shares: they live on real disk —
 * `ReadOnlyCrossProcessTest` on the JVM and the mingw suite that certifies the Windows shim on a real Windows
 * machine (see USAGE.md, section 21, "Read-only opens").
 */
class ReadOnlyTest {
    private val fs = SyncFileSystem(FakeFileSystem())

    private suspend fun writer(dir: String = "/fo") = treasureMap(Storage.directory(fs, dir))

    private suspend fun follower(dir: String = "/fo") =
        treasureMap(Storage.directory(fs, dir)) {
            openMode = OpenMode.ReadOnly
        }

    private suspend fun ignoringErrorsTest(block: suspend () -> Unit) {
        try {
            block()
        } catch (ignored: Throwable) {
        }
    }

    @Serializable
    private data class Person(
        val name: String,
        val age: Int,
        val email: String = "${name.lowercase()}@x.org",
    )

    @Test
    fun aFollowerSeesTheWalTailAsItsOpenSnapshot() =
        runTest {
            // unflushed: the writer's graceful close leaves the batch in the write-ahead log (that is recovery's job)
            val d = writer()
            try {
                for (i in 1..5) d.put("k$i".encodeToByteArray(), "v$i".encodeToByteArray())
            } finally {
                ignoringErrorsTest { d.close() }
            }
            val r = follower()
            try {
                assertEquals("v1", r.get("k1".encodeToByteArray())?.decodeToString())
                assertEquals("v5", r.get("k5".encodeToByteArray())?.decodeToString())
                assertEquals(5, r.scan(null, null).count(), "tables and the WAL tail are one view")
                r.withSnapshot { s -> assertEquals(5, s.scan(null, null).count()) }

                // deletes inside the tail replay as tombstones: the snapshot is the committed state, not the bytes
                r.withSnapshot { s -> assertNull(s.get("gone".encodeToByteArray())) }
            } finally {
                ignoringErrorsTest { r.close() }
            }
        }

    @Test
    fun writeShapedCapabilitiesAreRefusedEvenWhenTheOwnerIsGone() =
        runTest {
            val d = writer()
            d.put("k".encodeToByteArray(), "v".encodeToByteArray())
            d.collection<Person>("people").putAll(mapOf("ann" to Person("ann", 31)))
            ignoringErrorsTest { d.close() }
            val r = follower()
            val e = assertFailsWith<IllegalStateException> { r.put("x".encodeToByteArray(), "y".encodeToByteArray()) }
            assertTrue(
                "ReadOnly" in "${e.message}",
                "the refusal is explained, not mysterious: ${e.message}",
            )
            assertFailsWith<IllegalStateException> { r.delete("k".encodeToByteArray()) }
            assertFailsWith<IllegalStateException> { r.write(WriteBatch()) }
            assertFailsWith<IllegalStateException> { r.transaction { } }
            assertFailsWith<IllegalStateException> { r.sync() }
            assertFailsWith<IllegalStateException> { r.flush() }
            assertFailsWith<IllegalStateException> { r.compactAll() }
            assertFailsWith<IllegalStateException> { r.backupIncrementalTo(fs, "/out".toPath()) }
            assertFailsWith<IllegalStateException> { r.changes().first() }
            assertFailsWith<IllegalStateException> { r.observe().first() }

            // the read shape the feature exists for, through the very same open:
            assertEquals("v", r.get("k".encodeToByteArray())?.decodeToString())
            assertEquals(listOf("ann"), r.collection<Person>("people").all().ids())
            val report = r.verify()
            assertTrue(report.ok, "the follower's snapshot verifies: ${report.problems}")
            val out = "/copy.tmap".toPath()
            r.backupTo(fs, out) // reading through the follower's snapshot into a fresh, independent database
            val backup = treasureMap(Storage.file(fs, out))
            assertEquals(1, backup.collection<Person>("people").all().count())
            backup.close()
            r.close()
        }

    @Test
    fun aFollowerIsOpenedTwiceIndependently() =
        runTest {
            val d = writer()
            try {
                d.put("a".encodeToByteArray(), "1".encodeToByteArray())
            } finally {
                ignoringErrorsTest { d.close() }
            }
            val r1 = follower()
            val r2 = follower()
            try {
                assertEquals(
                    "1",
                    r1.get("a".encodeToByteArray())?.decodeToString(),
                    "two followers on one database see the same snapshot",
                )
                assertEquals("1", r2.get("a".encodeToByteArray())?.decodeToString())
                r1.close() // one closing does not disturb the other
                assertEquals("1", r2.get("a".encodeToByteArray())?.decodeToString())
            } finally {
                ignoringErrorsTest { r1.close() }
                ignoringErrorsTest { r2.close() }
            }
        }

    @Test
    fun aMissingDirectoryIsRefusedAndNeverCreated() =
        runTest {
            assertFalse(fs.exists("/nowhere".toPath()))
            val e = assertFailsWith<okio.IOException> { follower("/nowhere") }
            assertTrue("read-only" in "${e.message}", "the refusal explains itself: ${e.message}")
            assertFalse(fs.exists("/nowhere".toPath()), "a read-only open never creates storage")
        }

    @Test
    fun aSinglePortableFileCannotBeFollowed() =
        runTest {
            assertFailsWith<IllegalStateException> {
                treasureMap(Storage.file(fs, "/port/db.tmap")) { openMode = OpenMode.ReadOnly }
            }
            assertFalse(fs.exists("/port".toPath()), "the refusal happens before any container opens")
        }
}
