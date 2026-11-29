// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import okio.FileHandle
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.minutes

/**
 * The read path of [TreasureMapFileSystem]: read-only handles read through a cached copy of the file's extent map and
 * through several host handles, without the container's lock. These tests check that this never returns wrong bytes.
 */
class ParallelReadTest {
    // SyncFileSystem: the in-memory fake is not thread-safe, real file systems are.
    private fun container() = TreasureMapFileSystem.open(SyncFileSystem(FakeFileSystem()), "/c.tmap".toPath())

    private fun readAll(
        h: FileHandle,
        off: Long,
        len: Int,
    ): ByteArray {
        val out = ByteArray(len)
        var done = 0
        while (done < len) {
            val n = h.read(off + done, out, done, len - done)
            check(n > 0) { "unexpected end of file at ${off + done}" }
            done += n
        }
        return out
    }

    @Test fun manyThreadsReadingRandomRangesAlwaysGetTheRightBytes() =
        runTest(timeout = 3.minutes) {
            val c = container()
            val files = (0 until 4).associate { "/f$it" to Random(it).nextBytes(200_000 + it * 37_000) }
            for ((name, data) in files) c.write(name.toPath()) { write(data) }
            val handles = files.keys.associateWith { c.openReadOnly(it.toPath()) }
            withContext(Dispatchers.Default) {
                (0 until 8)
                    .map { w ->
                        async {
                            val rnd = Random(100 + w)
                            val names = files.keys.toList()
                            repeat(3000) {
                                val name = names[rnd.nextInt(names.size)]
                                val data = files.getValue(name)
                                val len = rnd.nextInt(1, 6000)
                                val off = rnd.nextInt(0, data.size - len)
                                assertContentEquals(
                                    data.copyOfRange(off, off + len),
                                    readAll(handles.getValue(name), off.toLong(), len),
                                    "$name @ $off",
                                )
                            }
                        }
                    }.awaitAll()
            }
            for (h in handles.values) h.close()
            c.checkInvariants()
            c.shutdown()
        }

    @Test fun aHandleOpenedBeforeTheFileGrewStillReadsTheNewBytes() {
        val c = container()
        val first = Random(1).nextBytes(1000)
        val second = Random(2).nextBytes(5000)
        val w = c.openReadWrite("/log".toPath())
        w.write(0, first, 0, first.size)
        val r = c.openReadOnly("/log".toPath())
        assertContentEquals(first.copyOfRange(0, 500), readAll(r, 0, 500)) // caches the extent map at size 1000
        w.write(first.size.toLong(), second, 0, second.size) // the file grows (and gains extents)
        assertContentEquals(second, readAll(r, first.size.toLong(), second.size))
        assertContentEquals(first, readAll(r, 0, first.size))
        r.close()
        w.close()
        c.shutdown()
    }

    @Test fun aHandleNeverReadsBytesOfADeletedFileEvenAfterItsSpaceIsReused() {
        val c = container()
        c.write("/a".toPath()) { write(ByteArray(10_000) { 1 }) }
        val h = c.openReadOnly("/a".toPath())
        val buf = ByteArray(100)
        assertEquals(100, h.read(0, buf, 0, 100)) // caches the extent map
        c.delete("/a".toPath())
        c.write("/b".toPath()) { write(ByteArray(10_000) { 2 }) } // may land on the space /a gave back
        c.write("/c".toPath()) { write(ByteArray(10_000) { 3 }) }
        assertEquals(-1, h.read(0, buf, 0, 100), "a deleted file must read as empty, never as another file's bytes")
        h.close()
        c.shutdown()
    }

    @Test fun aHandleOfATruncatedFileSeesTheNewContent() {
        val c = container()
        c.write("/t".toPath()) { write(ByteArray(8000) { 1 }) }
        val h = c.openReadOnly("/t".toPath())
        readAll(h, 0, 100)
        c.write("/t".toPath()) { write(ByteArray(50) { 9 }) } // truncates and rewrites the same file
        assertEquals(-1, h.read(100, ByteArray(10), 0, 10), "past the new end of the file")
        assertContentEquals(ByteArray(50) { 9 }, readAll(h, 0, 50))
        h.close()
        c.shutdown()
    }
}
