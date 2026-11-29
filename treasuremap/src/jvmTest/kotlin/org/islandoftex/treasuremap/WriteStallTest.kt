// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap

import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import okio.FileSystem
import okio.ForwardingFileSystem
import okio.Path
import okio.Sink
import okio.fakefilesystem.FakeFileSystem
import java.util.concurrent.CountDownLatch
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertTrue

/**
 * The write-stall report used to be pinned by a RACE: a 1 KiB memtable on a fake file system made the
 * flusher's ability to keep up a matter of machine speed, and the CI runner's fast flusher never
 * stalled (writeStalls = 0 while 23 compactions ran, so the report's assertion failed there while
 * passing locally). The instrument here is deterministic instead, a matter of ORDERING rather than
 * speed: the file system holds the close of the FIRST table sink (`.sst.tmp`, the in-flight name the
 * atomic rename renames) on a latch, so flush 1 cannot finish until the test says so. The writer's
 * next rotation then MUST find the frozen-memtable queue full (`maxImmutableMemTables = 1`) and wait,
 * and that wait is exactly what the stats report. The test observes the stall, releases the latch, and
 * the writer drains; a sleep-based throttle was tried first and still lost on a 2-CPU runner.
 */
class WriteStallTest {
    private class HeldTableFlushes(
        delegate: FileSystem,
        private val latch: CountDownLatch,
    ) : ForwardingFileSystem(delegate) {
        override fun sink(
            file: Path,
            mustCreate: Boolean,
        ): Sink {
            val sink = super.sink(file, mustCreate)
            if (file.name.endsWith(".sst.tmp")) {
                return object : Sink by sink {
                    override fun close() {
                        latch.await()
                        sink.close()
                    }
                }
            }
            return sink
        }
    }

    @Test fun aFlusherThatCannotKeepUpStallsTheWritersAndReportsIt() =
        runTest {
            val latch = CountDownLatch(1)
            val d =
                treasureMap(Storage.directory(HeldTableFlushes(SyncFileSystem(FakeFileSystem()), latch), "/st")) {
                    memTable = 1.kb // a rotation every few writes
                    maxImmutableMemTables = 1 // so the next rotation waits while flush 1 is held
                    flushParallelism = 1
                    blockBytes = 512
                    compactionMinMerge = 2
                    compactionMaxMerge = 2
                    forceCompactionAt = 3
                    writeStallAt = 4
                }
            val writer =
                launch {
                    repeat(300) { i ->
                        d.put("k${i.toString().padStart(4, '0')}".encodeToByteArray(), "v$i-".repeat(5).encodeToByteArray())
                    }
                }
            // rotation 2 must find flush 1 held on the latch and wait: that wait IS the report. The poll
            // loop MUST suspend (delay) rather than block the test thread: the writer coroutine runs on
            // the same single-threaded test scheduler, and a blocking sleep would starve it forever. The
            // deadline is REAL time (a minute), a full minute before declaring it broken
            val deadline = System.nanoTime() + 60_000_000_000L
            while (d.stats().writeStalls < 1) {
                check(System.nanoTime() < deadline) { "the writer never stalled: ${d.stats()}" }
                delay(10)
            }
            latch.countDown() // let flush 1 finish; the writer drains
            writer.join()
            for (i in 0 until 300) {
                assertContentEquals(
                    "v$i-".repeat(5).encodeToByteArray(),
                    d.get("k${i.toString().padStart(4, '0')}".encodeToByteArray()),
                    "key $i",
                )
            }
            d.close()
        }
}
