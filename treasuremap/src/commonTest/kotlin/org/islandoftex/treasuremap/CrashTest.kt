// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import okio.Buffer
import okio.FileHandle
import okio.FileSystem
import okio.ForwardingFileSystem
import okio.IOException
import okio.Path
import okio.Path.Companion.toPath
import okio.Sink
import okio.fakefilesystem.FakeFileSystem
import org.islandoftex.treasuremap.internal.ignoringErrors
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/** A file system that "loses power" after [budget] mutating operations: all later operations throw. */
class CrashFileSystem(
    delegate: FileSystem,
    var budget: Int,
) : ForwardingFileSystem(delegate) {
    fun tick() {
        if (budget-- <= 0) throw IOException("simulated crash")
    }

    override fun sink(
        file: Path,
        mustCreate: Boolean,
    ): Sink {
        tick()
        val s = super.sink(file, mustCreate)
        return object : SinkWrapper(s) {
            override fun write(
                source: Buffer,
                byteCount: Long,
            ) {
                tick()
                super.write(source, byteCount)
            }
        }
    }

    override fun openReadWrite(
        file: Path,
        mustCreate: Boolean,
        mustExist: Boolean,
    ): FileHandle = CrashHandle(super.openReadWrite(file, mustCreate, mustExist), this)

    override fun atomicMove(
        source: Path,
        target: Path,
    ) {
        tick()
        super.atomicMove(source, target)
    }

    override fun delete(
        path: Path,
        mustExist: Boolean,
    ) {
        tick()
        super.delete(path, mustExist)
    }
}

private class CrashHandle(
    private val d: FileHandle,
    private val fs: CrashFileSystem,
) : FileHandle(true) {
    override fun protectedRead(
        fileOffset: Long,
        array: ByteArray,
        arrayOffset: Int,
        byteCount: Int,
    ) = d.read(fileOffset, array, arrayOffset, byteCount)

    override fun protectedWrite(
        fileOffset: Long,
        array: ByteArray,
        arrayOffset: Int,
        byteCount: Int,
    ) {
        fs.tick()
        d.write(fileOffset, array, arrayOffset, byteCount)
    }

    override fun protectedFlush() {
        fs.tick()
        d.flush()
    }

    override fun protectedResize(size: Long) {
        fs.tick()
        d.resize(size)
    }

    override fun protectedSize() = d.size()

    override fun protectedClose() {
        d.close()
    }
}

/**
 * The crash sweep: a small workload is "killed" at every mutating file operation in turn, and the reopen after each
 * crash must recover exactly the acknowledged state — every acknowledged write present, torn tails discarded, the
 * database writable again. Directory, portable and leveled layouts are swept, and the reboot performs the documented
 * supervisor step (deleting the crashed owner's LOCK).
 */
class CrashTest {
    private fun key(i: Int) = "key-${i.toString().padStart(5, '0')}".encodeToByteArray()

    private fun value(
        i: Int,
        gen: Int,
    ) = "v$gen-$i-".repeat(4 + i % 5).encodeToByteArray()

    private val configure: TreasureMapOptions.() -> Unit = {
        memTableBytes = 2048
        blockBytes = 256
        compactionMinMerge = 3
    }

    private fun cfg(leveled: Boolean): TreasureMapOptions.() -> Unit =
        if (leveled) {
            {
                configure()
                compactionStrategy = CompactionStrategy.Leveled
            }
        } else {
            configure
        }

    private fun storage(
        fs: FileSystem,
        portable: Boolean,
    ): Storage = if (portable) Storage.file(fs, "/db.tmap") else Storage.directory(fs, "/db")

    /** What the workload has acknowledged so far, and the operation it was in the middle of. */
    private class Ledger {
        val acked = HashMap<Int, ByteArray?>() // last acknowledged state per key (null = deleted)
        var inflight: Pair<Int, ByteArray?>? = null
    }

    /** Runs a workload that crashes after [budget] operations, then verifies recovery. Returns true if it crashed. */
    private suspend fun crashAt(
        budget: Int,
        portable: Boolean,
        leveled: Boolean = false,
    ): Boolean {
        val real = FakeFileSystem().also { it.emulateUnix() } // a real reboot also drops every open handle
        val ledger = Ledger()
        val crashed = runUntilCrash(CrashFileSystem(SyncFileSystem(real), budget), portable, ledger, leveled)

        // "Reboot": same bytes, healthy disk. The supervisor's step of the recovery (USAGE §20): the crashed
        // process could not release its owner lock, and the one actor that KNOWS the owner is dead — here, this
        // test — deletes it before the next open.
        val lockPath = if (portable) "/db.tmap.lock".toPath() else "/db/LOCK".toPath()
        real.delete(lockPath)
        val db =
            try {
                TreasureMapDb.open(storage(real, portable), cfg(leveled))
            } catch (t: Throwable) {
                throw AssertionError("reboot failed (budget=$budget, portable=$portable, workloadCrashed=$crashed): $t", t)
            }
        verifyRecovered(db, budget, ledger)
        db.put(key(999), value(999, 0)) // and the database is writable again
        assertContentEquals(value(999, 0), db.get(key(999)))
        db.close()
        return crashed
    }

    /** Opens a database on [fs] and runs the workload until it finishes or the file system crashes; true if it crashed. */
    private suspend fun runUntilCrash(
        fs: FileSystem,
        portable: Boolean,
        ledger: Ledger,
        leveled: Boolean = false,
    ): Boolean =
        try {
            val db = TreasureMapDb.open(storage(fs, portable), cfg(leveled))
            try {
                runWorkload(db, ledger)
            } finally {
                ignoringErrors { db.close() }
            }
            false
        } catch (ignored: Throwable) {
            true
        }

    private suspend fun runWorkload(
        db: TreasureMapDb,
        ledger: Ledger,
    ) {
        for (step in 0 until 400) {
            val i = (step * 7) % 60
            if (step % 5 == 4) {
                ledger.inflight = i to null
                db.delete(key(i))
                ledger.acked[i] = null
            } else {
                val v = value(i, step)
                ledger.inflight = i to v
                db.put(key(i), v)
                ledger.acked[i] = v
            }
            ledger.inflight = null
        }
    }

    /** Every key holds an acknowledged or in-flight state, and the scan is in order. */
    private suspend fun verifyRecovered(
        db: TreasureMapDb,
        budget: Int,
        ledger: Ledger,
    ) {
        val rows = db.scan().toList()
        for (i in 0 until 60) {
            val got = db.get(key(i))
            val allowed = mutableListOf<ByteArray?>(ledger.acked[i])
            val inf = ledger.inflight
            if (inf != null && inf.first == i) allowed.add(inf.second)
            assertTrue(allowed.any { it.contentEquals2(got) }, "budget=$budget key=$i: recovered state is neither acked nor in-flight")
        }
        for (k in 1 until rows.size) assertTrue(rows[k - 1].key.decodeToString() < rows[k].key.decodeToString(), "scan order")
    }

    private fun ByteArray?.contentEquals2(o: ByteArray?) = if (this == null || o == null) this == null && o == null else contentEquals(o)

    @Test fun crashAtManyPointsDirectoryMode() =
        runTest(timeout = 15.minutes) {
            var crashes = 0
            for (b in 1..900 step 11) if (crashAt(b, portable = false)) crashes++
            assertTrue(crashes > 20, "the sweep should actually hit crashes (hit $crashes)")
        }

    @Test fun crashAtManyPointsPortableMode() =
        runTest(timeout = 15.minutes) {
            var crashes = 0
            for (b in 1..1500 step 23) if (crashAt(b, portable = true)) crashes++
            assertTrue(crashes > 10, "the sweep should actually hit crashes (hit $crashes)")
        }

    /** The same crash sweep with leveled compaction running: the merge policy must survive power cuts too. */
    @Test fun crashAtManyPointsLeveled() =
        runTest(timeout = 15.minutes) {
            var crashes = 0
            for (b in 1..600 step 17) if (crashAt(b, portable = false, leveled = true)) crashes++
            assertTrue(crashes > 10, "the sweep should actually hit crashes (hit $crashes)")
        }
}
