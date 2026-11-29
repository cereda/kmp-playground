// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import okio.fakefilesystem.FakeFileSystem
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/**
 * Compactions of disjoint table runs may run at the same time. These tests make that happen constantly (a tiny
 * memtable and a low merge threshold) and compare the database against a plain map, with plenty of deletes: a
 * tombstone dropped too early would resurrect a deleted key, and one kept forever would not show up as wrong data,
 * so deletes are checked both before and after everything is merged into one table.
 */
class ParallelCompactionTest {
    private val fs = SyncFileSystem(FakeFileSystem())
    private val keys = 600

    private fun key(i: Int) = "key-${i.toString().padStart(5, '0')}".encodeToByteArray()

    private suspend fun open(
        dir: String,
        parallelism: Int,
    ) = treasureMap(Storage.directory(fs, dir)) {
        memTable = 4.kb
        blockBytes = 512
        compactionMinMerge = 3
        compactionParallelism = parallelism
    }

    private suspend fun verify(
        d: TreasureMapDb,
        model: Map<Int, ByteArray>,
        where: String,
    ) {
        val scanned = d.scan().toList()
        assertEquals(model.keys.sorted().map { key(it).decodeToString() }, scanned.map { it.key.decodeToString() }, "$where: keys")
        for (kv in scanned) {
            val k =
                kv.key
                    .decodeToString()
                    .removePrefix("key-")
                    .toInt()
            assertContentEquals(model[k], kv.value, "$where: scanned value of key $k")
        }
        for (k in 0 until keys) assertContentEquals(model[k], d.get(key(k)), "$where: get of key $k")
    }

    private suspend fun againstAModel(parallelism: Int) {
        val dir = "/pc-$parallelism"
        val d = open(dir, parallelism)
        val rnd = Random(7)
        val model = HashMap<Int, ByteArray>()
        repeat(30_000) { step ->
            val k = rnd.nextInt(keys)
            when (rnd.nextInt(10)) {
                in 0..6 -> {
                    val v = rnd.nextBytes(rnd.nextInt(1, 80))
                    d.put(key(k), v)
                    model[k] = v
                }

                7, 8 -> {
                    d.delete(key(k))
                    model.remove(k)
                }

                else -> {
                    assertContentEquals(model[k], d.get(key(k)), "step $step, key $k")
                }
            }
        }
        val busy = d.stats()
        assertTrue(busy.compactions > 0, "background compaction never ran")
        assertTrue(busy.bytesCompacted > 0)
        verify(d, model, "while compactions were running")

        d.flush()
        d.compactAll()
        assertEquals(1, d.stats().tables, "compactAll must leave exactly one table")
        verify(d, model, "after compactAll")
        d.close()

        val again = open(dir, parallelism)
        verify(again, model, "after reopen")
        again.close()
    }

    @Test fun fourParallelCompactionsAgreeWithAModel() = runTest(timeout = 5.minutes) { againstAModel(4) }

    @Test fun oneCompactionAtATimeStillAgreesWithAModel() = runTest(timeout = 5.minutes) { againstAModel(1) }

    @Test fun compactAllRacingWritersAndBackgroundCompactions() =
        runTest(timeout = 5.minutes) {
            val d = open("/pc-race", 3)
            val rounds = 40
            val writer =
                async(Dispatchers.Default) {
                    for (round in 0 until rounds) for (i in 0 until 300) d.put(key(i), "r$round".encodeToByteArray())
                }
            var compactAlls = 0
            while (!writer.isCompleted && compactAlls < 6) {
                d.compactAll()
                compactAlls++
            }
            writer.await()

            d.flush()
            d.compactAll()
            assertEquals(1, d.stats().tables)
            val all = d.scan().toList()
            assertEquals(300, all.size)
            for (kv in all) assertEquals("r${rounds - 1}", kv.value.decodeToString())
            d.close()
        }
}
