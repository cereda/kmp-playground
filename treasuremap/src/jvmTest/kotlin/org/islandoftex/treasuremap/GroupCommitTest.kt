// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import okio.FileSystem
import okio.Path
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/**
 * Group commit on a real disk. An fsync on a RAM-backed temp directory costs almost nothing, which would make the batching
 * a matter of luck, so the file system below makes every write-ahead-log fsync take 2 ms and counts them. Its handles
 * synchronize like Okio's real JVM handles (see [JvmLikeHandles]), which is what makes this test meaningful.
 */
class GroupCommitTest {
    private val dir: Path =
        FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "treasuremap-groupcommit-${Random.nextLong().toString(16).removePrefix("-")}"
    private val walFsyncs = AtomicInteger()
    private val fs =
        JvmLikeHandles(FileSystem.SYSTEM) { path ->
            if (path.name.endsWith(".wal")) {
                Thread.sleep(2)
                walFsyncs.incrementAndGet()
            }
        }

    @BeforeTest fun setUp() {
        FileSystem.SYSTEM.createDirectories(dir)
    }

    @AfterTest fun tearDown() {
        FileSystem.SYSTEM.deleteRecursively(dir)
    }

    private suspend fun open(name: String) = treasureMap(Storage.directory(fs, dir / name)) { durability = Durability.PowerLoss }

    @Test fun oneWriterPaysOneFsyncPerCommit() =
        runTest(timeout = 3.minutes) {
            val db = open("single")
            repeat(60) { db.put("k$it".encodeToByteArray(), byteArrayOf(1)) }
            val s = db.stats()
            assertEquals(60L, s.commits)
            assertEquals(60L, s.walSyncs, "with nobody to share with, every commit needs its own fsync")
            assertEquals(60, walFsyncs.get())
            db.close()
        }

    @Test fun concurrentWritersShareFsyncsAndLoseNothing() =
        runTest(timeout = 5.minutes) {
            val db = open("concurrent")
            val writers = 8
            val each = 60
            (0 until writers)
                .map { w ->
                    async(Dispatchers.Default) { repeat(each) { i -> db.put("w$w-$i".encodeToByteArray(), byteArrayOf(w.toByte())) } }
                }.awaitAll()

            val s = db.stats()
            assertEquals((writers * each).toLong(), s.commits)
            assertEquals(s.walSyncs.toInt(), walFsyncs.get(), "the counter matches the fsyncs the file system saw")
            if (Runtime.getRuntime().availableProcessors() > 1) {
                // without sharing this would be 480 fsyncs (about a second of waiting);
                // eight writers should average well over two per fsync
                assertTrue(s.walSyncs * 2 < s.commits, "expected shared fsyncs, got ${s.walSyncs} for ${s.commits} commits")
            }
            db.close()

            val again = open("concurrent")
            for (w in 0 until writers) {
                for (i in 0 until each) {
                    assertContentEquals(byteArrayOf(w.toByte()), again.get("w$w-$i".encodeToByteArray()))
                }
            }
            again.close()
        }
}
