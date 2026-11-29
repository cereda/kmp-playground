// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/**
 * Durability.PowerLoss with concurrent writers: commits wait for an fsync that other writers may be sharing (group commit).
 * A tiny memtable makes the log rotate, and the explicit sync() calls race the group-commit leaders, over and over.
 */
class PowerLossTest {
    private val fs = SyncFileSystem(FakeFileSystem())

    private fun key(
        w: Int,
        i: Int,
    ) = "w$w-${i.toString().padStart(5, '0')}".encodeToByteArray()

    private fun value(
        w: Int,
        i: Int,
    ) = "v$w-$i".encodeToByteArray()

    private suspend fun open(
        dir: String,
        durable: Boolean = true,
    ) = treasureMap(Storage.directory(fs, dir)) {
        memTable = 2.kb
        blockBytes = 256
        compactionMinMerge = 3
        durability = if (durable) Durability.PowerLoss else Durability.ProcessCrash
    }

    @Test fun concurrentWritersRotationsAndExplicitSyncsAllSurviveAReopen() =
        runTest(timeout = 5.minutes) {
            val db = open("/pl-writers")
            val writers = 6
            val each = 250
            val jobs = (0 until writers).map { w -> async(Dispatchers.Default) { for (i in 0 until each) db.put(key(w, i), value(w, i)) } }
            val syncer = async(Dispatchers.Default) { repeat(40) { db.sync() } }
            (jobs + syncer).awaitAll()
            db.transaction { for (i in 0 until 20) db.put(key(99, i), value(99, i)) } // one commit, made durable like the others

            val s = db.stats()
            assertEquals((writers * each + 1).toLong(), s.commits, "every put is a commit, the transaction is one")
            assertTrue(s.walSyncs in 1..s.commits, "fsyncs for commits: ${s.walSyncs} for ${s.commits} commits")
            db.close()

            val again = open("/pl-writers")
            for (w in 0 until writers) for (i in 0 until each) assertContentEquals(value(w, i), again.get(key(w, i)), "w$w i$i")
            for (i in 0 until 20) assertContentEquals(value(99, i), again.get(key(99, i)))
            again.close()
        }

    @Test fun aTransactionIsDurableWhenItReturns() =
        runTest(timeout = 2.minutes) {
            val db = open("/pl-tx")
            db.transaction {
                db.put(key(1, 1), value(1, 1))
                db.put(key(1, 2), value(1, 2))
            }
            val s = db.stats()
            assertEquals(1L, s.commits)
            assertEquals(1L, s.walSyncs)
            db.close()
        }

    @Test fun theDefaultDurabilityNeverPaysAnFsyncPerCommit() =
        runTest(timeout = 2.minutes) {
            val db = open("/pc-default", durable = false)
            repeat(200) { db.put(key(0, it), value(0, it)) }
            val s = db.stats()
            assertEquals(200L, s.commits)
            assertEquals(0L, s.walSyncs)
            db.close()
        }
}
