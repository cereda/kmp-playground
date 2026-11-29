// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap

import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import org.islandoftex.treasuremap.internal.Records
import org.islandoftex.treasuremap.internal.Wal
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

/**
 * The log fsyncs through a second handle so that appends can continue meanwhile, but some file systems (Okio's FakeFileSystem)
 * allow only one writer per file. There the log must quietly fsync through its main handle instead of failing.
 */
class WalSingleWriterFileSystemTest {
    private val fs = FakeFileSystem().also { it.createDirectories("/w".toPath()) }

    @Test fun syncWorksOnAFileSystemThatAllowsOnlyOneWriterPerFile() {
        val path = "/w/a.wal".toPath()
        val wal = Wal(fs, path)
        val payloads = List(20) { ByteArray(5 + it) { b -> (it + b).toByte() } }
        for ((i, p) in payloads.withIndex()) {
            wal.appendFramed(Records.frame(p))
            if (i % 3 == 0) wal.sync() // the first call finds out that a second handle is not allowed; later ones remember
        }
        wal.sync()
        wal.close()
        fs.checkNoOpenFiles()

        val replayed = ArrayList<ByteArray>()
        Wal.replay(fs, path) { replayed.add(it) }
        assertEquals(payloads.size, replayed.size)
        for (i in payloads.indices) assertContentEquals(payloads[i], replayed[i])
    }
}
