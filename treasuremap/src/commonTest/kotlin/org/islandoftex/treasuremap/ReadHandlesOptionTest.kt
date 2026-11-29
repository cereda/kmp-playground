// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.minutes

/** [TreasureMapOptions.readHandlesPerTable]: any value gives the same answers, and every extra handle is closed again. */
class ReadHandlesOptionTest {
    private fun key(i: Int) = "key-${i.toString().padStart(6, '0')}".encodeToByteArray()

    private fun value(i: Int) = "value-$i-${"x".repeat(i % 40)}".encodeToByteArray()

    private suspend fun run(handles: Int) {
        val fake = FakeFileSystem()
        val fs = SyncFileSystem(fake)
        treasureMap(Storage.directory(fs, "/rh$handles")) {
            memTable = 8.kb
            blockBytes = 512
            compactionMinMerge = 3
            blockCacheBytes = 16.kb
            readHandlesPerTable = handles
        }.use { d ->
            val n = 1500
            for (i in 0 until n) d.put(key(i), value(i))
            withContext(Dispatchers.Default) {
                (0 until 4)
                    .map { w ->
                        async {
                            val rnd = kotlin.random.Random(w)
                            repeat(1500) {
                                val i = rnd.nextInt(n)
                                assertContentEquals(value(i), d.get(key(i)), "handles=$handles key $i")
                                assertNull(d.get(key(n + 1 + i)))
                            }
                        }
                    }.awaitAll()
            }
        }
        fake.checkNoOpenFiles()
    }

    @Test fun oneHandlePerTable() = runTest(timeout = 3.minutes) { run(1) }

    @Test fun fourHandlesPerTable() = runTest(timeout = 3.minutes) { run(4) }

    @Test fun valuesBelowOneCountAsOne() = runTest(timeout = 3.minutes) { run(0) }
}
