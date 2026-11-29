// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import okio.FileSystem
import okio.Path
import okio.use
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/**
 * The same container scenarios, plus whole-database round trips, on a REAL disk (JVM only).
 * These are the tests that matter for "does it work on real files"; the fake file system is only a convenience.
 */
class DiskTest {
    private val fs = FileSystem.SYSTEM
    private val dir: Path =
        FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "treasuremap-disk-test-${Random.nextLong().toString(16).removePrefix("-")}"

    @BeforeTest fun setUp() {
        fs.createDirectories(dir)
    }

    @AfterTest fun tearDown() {
        fs.deleteRecursively(dir)
    }

    @Test fun containerRandomOperations() = ContainerScenarios.randomOperations(fs, dir / "c.tmap")

    @Test fun containerConcurrentWriters() =
        runTest(timeout = 3.minutes) {
            ContainerScenarios.concurrentWriters(fs, dir / "c.tmap")
        }

    @Test fun containerConcurrentWritersStress() =
        runTest(timeout = 5.minutes) {
            ContainerScenarios.stress(fs, dir / "stress")
        }

    private suspend fun roundTrip(storage: Storage) {
        val n = 20_000

        fun key(i: Int) = "key-${i.toString().padStart(6, '0')}".encodeToByteArray()

        fun value(i: Int) = "value-$i-${"x".repeat(i % 50)}".encodeToByteArray()

        var db =
            treasureMap(storage) {
                memTable = 64.kb
                blockBytes = 1024
            }
        for (i in 0 until n) db.put(key(i), value(i))
        for (i in 0 until n step 7) db.delete(key(i))
        db.close()

        db =
            treasureMap(storage) {
                memTable = 64.kb
                blockBytes = 1024
            }
        for (i in 0 until n) {
            val expected = if (i % 7 == 0) null else value(i)
            val actual = db.get(key(i))
            if (expected ==
                null
            ) {
                assertEquals(null, actual, "key $i should be deleted")
            } else {
                assertContentEquals(expected, actual, "key $i")
            }
        }
        db.flush()
        db.compactAll()
        assertEquals(n - (n + 6) / 7, db.scan().toList().size)
        db.close()
    }

    @Test fun databaseInADirectoryOnDisk() = runTest(timeout = 3.minutes) { roundTrip(Storage.directory(fs, dir / "db")) }

    @Test fun databaseInOneFileOnDisk() = runTest(timeout = 3.minutes) { roundTrip(Storage.file(fs, dir / "db.tmap")) }

    @Test fun verifyReadsTheDiskEvenWhenTheBlockIsCached() =
        runTest(timeout = 3.minutes) {
            // POSIX lets a writer damage a file the database is reading: exactly the case the block cache
            // (the good bytes still in memory) must not be able to hide from the integrity check
            val db = treasureMap(Storage.directory(fs, dir / "vc"))
            db.put("hot".encodeToByteArray(), "read-me-first".encodeToByteArray())
            db.flush()

            // warm the block cache with a normal read, so the block's (good) bytes live in memory
            assertContentEquals("read-me-first".encodeToByteArray(), db.get("hot".encodeToByteArray()))

            // now damage exactly those bytes on disk, BEHIND the cache
            val table = fs.list(dir / "vc").first { it.name.endsWith(".sst") }
            fs.openReadWrite(table).use { it.write(0, byteArrayOf(0x55), 0, 1) }

            val report = db.verify()
            assertTrue(!report.ok, "a cached block must not vouch for damaged bytes on disk: ${report.problems}")
            db.close()
        }
}
