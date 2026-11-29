// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap

import kotlinx.coroutines.flow.count
import kotlinx.coroutines.test.runTest
import okio.FileSystem
import okio.Path
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Read-only cross-process followers coexisting with a live writer, on a real disk ([FileSystem.SYSTEM]): the
 * fake file system refuses a second open of a file with any handle on it, which is exactly the behavior the
 * followers exist to beat on Windows (see USAGE.md, section 21), so the coexistence semantics — a
 * follower open while the writer holds its manifest, WAL and table handles, the writer's deletions under it,
 * the writer's close and reopen — can only be asserted here. JVM handles (NIO channels opened with full
 * sharing) and, on Windows, the JVM's channels are the platform's own sharing; the Windows-manifest shim gets
 * its own suite on `mingwX64Test` (the real Windows certification runs on the Windows VM).
 */
class ReadOnlyCrossProcessTest {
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

    @Test
    fun aFollowerOpensUnderALiveWriterAndNeverTouchesTheLock() =
        runTest {
            val d = writer()
            try {
                // five keys that exist only in the write-ahead log while the writer runs
                for (i in 1..5) d.put("k$i".encodeToByteArray(), "v$i".encodeToByteArray())
                assertTrue(FileSystem.SYSTEM.exists(dir / "live" / "LOCK"), "the writing open claims the lock")

                val r = follower()
                assertEquals("v1", r.get("k1".encodeToByteArray())?.decodeToString())
                assertEquals("v5", r.get("k5".encodeToByteArray())?.decodeToString())
                assertEquals(5, r.scan(null, null).count(), "tables and WAL tail are one view")

                // commits after the follower's open stay invisible — the open is a snapshot
                d.put("late".encodeToByteArray(), "1".encodeToByteArray())
                d.delete("k1".encodeToByteArray())
                assertNull(r.get("late".encodeToByteArray()))
                assertEquals("v1", r.get("k1".encodeToByteArray())?.decodeToString())
                assertEquals("1", d.get("late".encodeToByteArray())?.decodeToString())

                assertTrue(FileSystem.SYSTEM.exists(dir / "live" / "LOCK"), "the follower neither creates nor removes the claim")
                assertEquals(1, FileSystem.SYSTEM.list(dir / "live").count { it.name == "LOCK" })
                r.close() // and the writer is untouched by the follower going away
                assertEquals("1", d.get("late".encodeToByteArray())?.decodeToString())
            } finally {
                ignoringErrorsCross { d.close() }
            }
        }

    @Test
    fun theWriterCompactsAndDeletesTablesUnderAFollower() =
        runTest {
            val d = writer()
            try {
                val b = WriteBatch()
                for (i in 0 until 300) b.put("comp$i".encodeToByteArray(), "v$i".encodeToByteArray())
                d.write(b)
                d.flush()
                val oldTables = FileSystem.SYSTEM.list(dir / "live").count { it.name.endsWith(".sst") }
                assertTrue(oldTables > 0)

                val r = follower()
                for (i in 0 until 300) assertEquals("v$i", r.get("comp$i".encodeToByteArray())?.decodeToString())

                // rewriting: the follower holds handles on tables the writer is about to orphan
                val b2 = WriteBatch()
                for (i in 0 until 300) b2.put("comp$i".encodeToByteArray(), "w$i".encodeToByteArray())
                d.write(b2)
                d.compactAll()
                for (i in 0 until 300) assertEquals("w$i", d.get("comp$i".encodeToByteArray())?.decodeToString())
                for (i in 0 until 300) {
                    assertEquals(
                        "v$i",
                        r.get("comp$i".encodeToByteArray())?.decodeToString(),
                        "the follower keeps reading exactly what its snapshot saw",
                    )
                }

                // the writer is torn down and reopened while the follower lives; the new open's leftover
                // scan tolerates the table the follower still holds; the follower reads on
                d.close()
                val d2 = writer()
                for (i in 0 until 300) assertEquals("w$i", d2.get("comp$i".encodeToByteArray())?.decodeToString())
                for (i in 0 until 300) assertEquals("v$i", r.get("comp$i".encodeToByteArray())?.decodeToString())
                d2.close()
                r.close()
            } finally {
                ignoringErrorsCross { d.close() }
            }
        }

    @Test
    fun aFollowerSurvivesItsWriterClosingAndANewWriterOpening() =
        runTest {
            val d = writer()
            d.put("live".encodeToByteArray(), "1".encodeToByteArray())
            val r = follower()
            d.close() // the owner goes down; the follower's handles stay valid
            d.close() // idempotent, as documented
            assertEquals("1", r.get("live".encodeToByteArray())?.decodeToString())

            val d2 = writer() // the claim died with the close (the follower never held it), so a new writer fits
            d2.put("next".encodeToByteArray(), "2".encodeToByteArray())
            assertNull(r.get("next".encodeToByteArray()), "the alive follower still reads its own snapshot")
            val r2 = follower()
            assertEquals("2", r2.get("next".encodeToByteArray())?.decodeToString())

            val e = assertFailsWith<Exception> { writer() } // the LOCK is claimed again — two writers never fit
            assertTrue("lock" in "${e.message}".lowercase(), "the second writer is refused: ${e.message}")

            r.close()
            r2.close()
            d2.close()
        }

    private suspend fun ignoringErrorsCross(block: suspend () -> Unit) {
        try {
            block()
        } catch (ignored: Throwable) {
        }
    }
}
