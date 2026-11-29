// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap

import kotlinx.coroutines.test.runTest
import okio.IOException
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.minutes

/** Exercises [TreasureMapFileSystem] directly, without the database on top, on the in-memory fake file system. */
class ContainerTest {
    private val file = "/c.tmap".toPath()

    @Test fun randomOperationsMatchModel() = ContainerScenarios.randomOperations(FakeFileSystem(), file)

    @Test fun concurrentWritersToDifferentFiles() =
        runTest(timeout = 3.minutes) {
            ContainerScenarios.concurrentWriters(FakeFileSystem(), file)
        }

    @Test fun concurrentWritersStress() =
        // the budget is generous: the emulated ARM64 lane runs the suite several times slower than native
        runTest(timeout = 15.minutes) {
            ContainerScenarios.stress(FakeFileSystem(), "/stress".toPath())
        }

    @Test fun rejectedOperationsThrowInsteadOfChangingState() =
        runTest {
            val host = FakeFileSystem()
            val c = TreasureMapFileSystem.open(host, file)
            c.createDirectory("/docs".toPath())
            c.write("/docs/a.txt".toPath()) { writeUtf8("hi") }

            // parents must exist, and mustCreate / mustExist are honoured
            assertFailsWith<IOException> { c.createDirectory("/no/acme".toPath(), mustCreate = true) }
            assertFailsWith<IOException> { c.sink("/docs/a.txt".toPath(), mustCreate = true) } // exists, mustCreate
            assertFailsWith<IOException> { c.appendingSink("/absent.txt".toPath(), mustExist = true) }
            assertFailsWith<IOException> { c.write("/no/x.bin".toPath()) { writeUtf8("y") } } // no parent
            assertFailsWith<IOException> { c.delete("/docs".toPath()) } // not empty
            assertFailsWith<IOException> { c.delete("/absent.txt".toPath(), mustExist = true) }
            assertFailsWith<IOException> { c.source("/absent.txt".toPath()) }

            // symlink support is deliberately absent
            assertFailsWith<IOException> { c.createSymlink("/docs/link".toPath(), "/docs/a.txt".toPath()) }

            // a shut-down container refuses further work instead of half-doing it
            c.shutdown()
            assertFailsWith<IllegalStateException> { c.createDirectory("/more".toPath()) }
            assertFailsWith<IllegalStateException> { c.write("/more.txt".toPath()) { writeUtf8("y") } }
            assertFailsWith<IllegalStateException> { c.delete("/docs/a.txt".toPath()) }
            assertFailsWith<IllegalStateException> { c.atomicMove("/docs/a.txt".toPath(), "/docs/b.txt".toPath()) }
        }

    @Test fun handlesReadAndWriteAndSurviveTheirOwnRules() =
        runTest {
            val host = FakeFileSystem()
            val c = TreasureMapFileSystem.open(host, file)
            c.write("/f".toPath()) { write(byteArrayOf(1, 2, 3)) }

            // a read-only handle reads, and refuses to write
            val ro = c.openReadOnly("/f".toPath())
            val buf = ByteArray(3)
            assertEquals(3, ro.read(0, buf, 0, 3))
            assertContentEquals(byteArrayOf(1, 2, 3), buf)
            assertFailsWith<IllegalStateException> { ro.write(0, byteArrayOf(9), 0, 1) }
            ro.close()

            // a read-write handle's writes become the file's content (size published on the write)
            val rw = c.openReadWrite("/f".toPath())
            rw.write(1, byteArrayOf(9), 0, 1)
            rw.close()
            assertContentEquals(byteArrayOf(1, 9, 3), c.read("/f".toPath()) { readByteArray() })

            // moving onto an existing target replaces it and retires the old content
            c.write("/g".toPath()) { write(byteArrayOf(7, 7)) }
            c.atomicMove("/f".toPath(), "/g".toPath())
            assertContentEquals(byteArrayOf(1, 9, 3), c.read("/g".toPath()) { readByteArray() })
            assertFailsWith<IOException> { c.source("/f".toPath()) }

            // absent paths: null metadata, a listing that fails, a root that is never deletable
            assertNull(c.metadataOrNull("/absent".toPath()))
            assertFailsWith<IOException> { c.list("/absent".toPath()) }
            assertFailsWith<IOException> { c.delete("/".toPath()) }

            // after shutdown even the open path refuses
            c.shutdown()
            assertFailsWith<IllegalStateException> { c.openReadWrite("/g".toPath()) }
            assertFailsWith<IllegalStateException> { c.openReadOnly("/g".toPath()) }
        }

    @Test fun handlesResizeTruncateAndZeroExtend() =
        runTest {
            val host = FakeFileSystem()
            val c = TreasureMapFileSystem.open(host, file)
            c.write("/r".toPath()) { write(byteArrayOf(1, 2, 3, 4, 5)) }
            val h = c.openReadWrite("/r".toPath())

            h.resize(3) // truncate: the tail is gone
            assertEquals(3, h.size())
            h.resize(6) // grow: the new tail is zeros
            assertEquals(6, h.size())
            h.close()

            assertContentEquals(byteArrayOf(1, 2, 3, 0, 0, 0), c.read("/r".toPath()) { readByteArray() })

            // ... and the resized content survives a shutdown and reopen
            c.shutdown()
            val c2 = TreasureMapFileSystem.open(host, file)
            assertContentEquals(byteArrayOf(1, 2, 3, 0, 0, 0), c2.read("/r".toPath()) { readByteArray() })
            c2.shutdown()
        }
}
