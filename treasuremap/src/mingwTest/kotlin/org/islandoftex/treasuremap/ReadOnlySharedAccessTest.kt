// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap

import kotlinx.coroutines.flow.count
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.Serializable
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Read-only cross-process followers on a real Windows file system: the certification of the mingw handle-sharing
 * shim (see USAGE.md, section 21, "Read-only opens"). Okio's Windows backend opens handles with FILE_SHARE_WRITE only — no
 * SHARE_READ, no SHARE_DELETE — so a plain open blocks the writer AND a follower from coexisting; the shim opens
 * table and follower handles through CreateFileW with full READ|WRITE|DELETE sharing, and these are the tests that
 * prove it on real disk: a follower opens while the writer holds its manifest, write-ahead-log and table handles,
 * the writer's deletes and compactions succeed under the follower (FILE_SHARE_DELETE makes an open handle survive
 * its file's deletion, POSIX-like), and both sides keep reading their own snapshots. FakeFileSystem bookkeeping
 * refuses the second open in-process, which is why these run on [FileSystem.SYSTEM]. They compile on Linux and
 * only RUN on Windows (`mingwX64Test` on the Windows certification machine).
 */
class ReadOnlySharedAccessTest {
    private val dir: Path =
        FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "treasuremap-readonly-${Random.nextLong().toString(16).removePrefix("-")}"

    @BeforeTest
    fun setUp() {
        FileSystem.SYSTEM.createDirectories(dir)
    }

    @AfterTest
    fun tearDown() {
        FileSystem.SYSTEM.deleteRecursively(dir)
    }

    private suspend fun writer(name: String = "live") = treasureMap(Storage.directory(FileSystem.SYSTEM, dir / name))

    private suspend fun follower(name: String = "live") =
        treasureMap(Storage.directory(FileSystem.SYSTEM, dir / name)) {
            openMode = OpenMode.ReadOnly
        }

    @Serializable
    private data class Person(
        val name: String,
        val age: Int,
        val email: String = "${name.lowercase()}@x.org",
    )

    private suspend fun ignoringErrorsShim(block: suspend () -> Unit) {
        try {
            block()
        } catch (ignored: Throwable) {
        }
    }

    @Test
    fun theShimLetsAFollowerOpenUnderALiveWriter() =
        runTest {
            val d = writer()
            try {
                for (i in 1..5) d.put("k$i".encodeToByteArray(), "v$i".encodeToByteArray())
                assertTrue(FileSystem.SYSTEM.exists(dir / "live" / "LOCK"), "the writing open claims the lock")

                val r = follower() // the assertion IS the open: okio's own sharing would refuse the MANIFEST handle
                assertEquals("v1", r.get("k1".encodeToByteArray())?.decodeToString())
                assertEquals("v5", r.get("k5".encodeToByteArray())?.decodeToString())
                assertEquals(5, r.scan(null, null).count(), "tables and WAL tail are one view")

                d.put("late".encodeToByteArray(), "1".encodeToByteArray())
                assertEquals("v1", r.get("k1".encodeToByteArray())?.decodeToString(), "the open is a snapshot")
                assertEquals(
                    1,
                    FileSystem.SYSTEM.list(dir / "live").count { it.name == "LOCK" },
                    "the follower neither creates nor removes the claim",
                )
                r.close()
            } finally {
                ignoringErrorsShim { d.close() }
            }
        }

    @Test
    fun theWriterDeletesTablesUnderAFollowerAndBothSidesReadOn() =
        runTest {
            val d = writer()
            try {
                val b = WriteBatch()
                for (i in 0 until 300) b.put("comp$i".encodeToByteArray(), "v$i".encodeToByteArray())
                d.write(b)
                d.flush()

                val r = follower()
                for (i in 0 until 300) assertEquals("v$i", r.get("comp$i".encodeToByteArray())?.decodeToString())

                val b2 = WriteBatch()
                for (i in 0 until 300) b2.put("comp$i".encodeToByteArray(), "w$i".encodeToByteArray())
                d.write(b2)
                d.compactAll() // deletes succeeds through FILE_SHARE_DELETE; open handles keep serving unlinked bytes
                for (i in 0 until 300) assertEquals("w$i", d.get("comp$i".encodeToByteArray())?.decodeToString())
                for (i in 0 until 300) assertEquals("v$i", r.get("comp$i".encodeToByteArray())?.decodeToString())

                d.close()
                val d2 = writer() // reopens while the follower lives; the leftover scan tolerates its stale table
                for (i in 0 until 300) assertEquals("w$i", d2.get("comp$i".encodeToByteArray())?.decodeToString())
                for (i in 0 until 300) assertEquals("v$i", r.get("comp$i".encodeToByteArray())?.decodeToString())
                d2.close()
                r.close()
            } finally {
                ignoringErrorsShim { d.close() }
            }
        }

    @Test
    fun theFollowerSurvivesItsWriterAndBacksUpThroughTheShim() =
        runTest {
            val d = writer()
            d.collection<Person>("people").putAll(
                mapOf(
                    "ann" to Person("ann", 31),
                    "bob" to Person("bob", 42),
                ),
            )
            val r = follower()
            d.close() // the owner goes down; the follower's shim handles stay valid
            assertEquals(listOf("ann", "bob"), r.collection<Person>("people").all().ids())

            val out = dir / "copy.tmap"
            r.backupTo(FileSystem.SYSTEM, out) // the backup reads through the shim's handles on real disk
            val backup = treasureMap(Storage.file(FileSystem.SYSTEM, out))
            assertEquals(2, backup.collection<Person>("people").all().count())
            backup.close()
            r.close()

            val d2 = writer() // the claim was the writer's, never the follower's: a new writer fits
            d2.put("next".encodeToByteArray(), "2".encodeToByteArray())
            val r2 = follower()
            assertEquals("2", r2.get("next".encodeToByteArray())?.decodeToString())

            assertFailsWith<Exception> { writer() } // two writers still never fit, even with open followers
            assertTrue(FileSystem.SYSTEM.exists(dir / "live" / "LOCK"), "the claim is still in force")
            r2.close()
            d2.close()
        }
}
