// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap

import okio.FileSystem
import okio.Path
import org.islandoftex.treasuremap.internal.Records
import org.islandoftex.treasuremap.internal.Wal
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertTrue

/** The root of the group-commit bug: an fsync in progress must not hold up appends to the same log. */
class WalSyncTest {
    private val dir: Path =
        FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "treasuremap-walsync-${Random.nextLong().toString(16).removePrefix("-")}"

    @BeforeTest fun setUp() {
        FileSystem.SYSTEM.createDirectories(dir)
    }

    @AfterTest fun tearDown() {
        FileSystem.SYSTEM.deleteRecursively(dir)
    }

    @Test fun anAppendDoesNotWaitForAnFsyncInProgress() {
        val inFsync = CountDownLatch(1)
        val release = CountDownLatch(1)
        val fs =
            JvmLikeHandles(FileSystem.SYSTEM) { path ->
                // the fsync "takes" until released
                if (path.name.endsWith(".wal")) {
                    inFsync.countDown()
                    release.await(20, TimeUnit.SECONDS)
                }
            }
        val wal = Wal(fs, dir / "x.wal")
        val syncer = thread { wal.sync() }
        assertTrue(inFsync.await(10, TimeUnit.SECONDS), "the fsync should have started")

        val appender = thread { wal.appendFramed(Records.frame(byteArrayOf(1, 2, 3))) }
        appender.join(5_000)
        val finishedWhileFsyncRuns = !appender.isAlive
        release.countDown()
        syncer.join(10_000)
        appender.join(10_000)
        wal.close()
        assertTrue(finishedWhileFsyncRuns, "the append had to wait for the fsync: commits could never share an fsync")
    }

    @Test fun recordsAppendedWhileSyncingAreAllReplayed() {
        val fs = FileSystem.SYSTEM
        val path = dir / "y.wal"
        val wal = Wal(fs, path)
        val payloads = List(50) { Random(it).nextBytes(10 + it) }
        for ((i, p) in payloads.withIndex()) {
            wal.appendFramed(Records.frame(p))
            if (i % 7 == 0) wal.sync()
        }
        wal.sync()
        wal.close()
        val replayed = ArrayList<ByteArray>()
        Wal.replay(fs, path) { replayed.add(it) }
        assertTrue(replayed.size == payloads.size)
        for (i in payloads.indices) assertContentEquals(payloads[i], replayed[i])
    }
}
