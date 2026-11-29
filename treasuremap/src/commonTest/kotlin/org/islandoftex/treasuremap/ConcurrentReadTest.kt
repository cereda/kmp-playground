// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.time.Duration.Companion.minutes

/**
 * Stresses the lock-free parts of the read path: readers pin tables without a lock, and compaction destroys tables
 * the moment their last reader leaves. A tiny memtable and block cache force constant flushes, compactions,
 * and cache misses while readers and scanners run.
 */
class ConcurrentReadTest {
    private val fs = SyncFileSystem(FakeFileSystem())

    private fun key(i: Int) = "key-${i.toString().padStart(5, '0')}".encodeToByteArray()

    private fun valueOf(
        i: Int,
        generation: Int,
    ) = "g$generation-$i".encodeToByteArray()

    @Test fun readersAndScannersNeverSeeMissingMisplacedOrStaleDataWhileTheDatabaseFlushesAndCompacts() =
        runTest(timeout = 5.minutes) {
            val n = 400
            val d =
                treasureMap(Storage.directory(fs, "/cr")) {
                    memTable = 8.kb
                    blockBytes = 512
                    compactionMinMerge = 3
                    blockCacheBytes = 64.kb
                }
            for (i in 0 until n) d.put(key(i), valueOf(i, 0))

            // Overwrites every key again and again: each key always exists, and its generation only ever grows.
            val writer =
                launch(Dispatchers.Default) {
                    var generation = 1
                    while (isActive) {
                        for (i in 0 until n) d.put(key(i), valueOf(i, generation))
                        generation++
                    }
                }

            val readers =
                (0 until 6).map { r ->
                    async(Dispatchers.Default) {
                        val lastSeen = IntArray(n)
                        repeat(10_000) { step ->
                            val k = (step * 31 + r * 7) % n
                            val text = d.get(key(k))?.decodeToString()
                            check(text != null) { "key $k vanished" }
                            val (generation, id) = text.removePrefix("g").split("-")
                            check(id.toInt() == k) { "key $k returned the value of key $id" }
                            check(generation.toInt() >= lastSeen[k]) { "key $k went back in time: ${lastSeen[k]} -> $generation" }
                            lastSeen[k] = generation.toInt()
                        }
                    }
                }

            val scanner =
                async(Dispatchers.Default) {
                    repeat(25) {
                        val names = d.scan().toList().map { it.key.decodeToString() }
                        check(names.size == n) { "a scan saw ${names.size} keys instead of $n" }
                        check(names == names.sorted()) { "a scan returned keys out of order" }
                    }
                }

            readers.awaitAll()
            scanner.await()
            writer.cancelAndJoin()
            d.close()
        }
}
