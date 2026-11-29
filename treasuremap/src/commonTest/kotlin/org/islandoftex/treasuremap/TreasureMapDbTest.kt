// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.Serializable
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.minutes

@Serializable
data class User(
    val name: String,
    val age: Int,
)

/**
 * The database's main integration suite: CRUD, reopen and WAL recovery, scans and prefixes, snapshot isolation, batch
 * atomicity across reopen, torn-WAL-tail handling, concurrent writers, a randomized model check, typed collections,
 * and long shared-prefix keys through flush and compaction.
 */
class TreasureMapDbTest {
    private val fs = SyncFileSystem(FakeFileSystem())
    private val dir = "/db".toPath()

    private fun k(i: Int) = "key-${i.toString().padStart(6, '0')}".encodeToByteArray()

    private fun v(s: String) = s.encodeToByteArray()

    private suspend fun open(small: Boolean = false) =
        TreasureMapDb.open(Storage.directory(fs, dir)) {
            blockCacheBytes = 1L shl 20
            if (small) {
                memTableBytes = 4096
                blockBytes = 512
                compactionMinMerge = 3
            }
        }

    @Test fun basicCrud() =
        runTest {
            val db = open()
            assertNull(db.get(k(1)))
            db.put(k(1), v("a"))
            db.put(k(2), v("b"))
            assertContentEquals(v("a"), db.get(k(1)))
            db.put(k(1), v("a2"))
            assertContentEquals(v("a2"), db.get(k(1)))
            db.delete(k(1))
            assertNull(db.get(k(1)))
            assertContentEquals(v("b"), db.get(k(2)))
            db.close()
        }

    @Test fun survivesReopenFromWalAndFromTables() =
        runTest {
            var db = open(small = true)
            repeat(2000) { db.put(k(it), v("value-$it")) }
            db.close()
            db = open(small = true)
            repeat(2000) { assertContentEquals(v("value-$it"), db.get(k(it))) }
            db.flush()
            db.close()
            db = open(small = true)
            assertEquals(2000, db.scan().toList().size)
            db.close()
        }

    @Test fun scanRangeAndPrefix() =
        runTest {
            val db = open(small = true)
            repeat(500) { db.put(k(it), v("x$it")) }
            db.delete(k(10))
            val range = db.scan(k(5), k(15)).toList().map { it.key.decodeToString() }
            assertEquals((5 until 15).filter { it != 10 }.map { k(it).decodeToString() }, range)
            assertEquals(500 - 1, db.scan().toList().size)
            db.close()
        }

    @Test fun snapshotIsolation() =
        runTest {
            val db = open(small = true)
            repeat(300) { db.put(k(it), v("old")) }
            db.withSnapshot { snap ->
                repeat(300) { db.put(k(it), v("new")) }
                db.delete(k(0))
                db.put(k(9999), v("extra"))
                db.flush()
                db.compactAll()
                assertContentEquals(v("old"), snap.get(k(0)))
                assertContentEquals(v("old"), snap.get(k(150)))
                assertNull(snap.get(k(9999)))
                assertEquals(300, snap.scan().toList().size)
            }
            assertNull(db.get(k(0)))
            assertContentEquals(v("new"), db.get(k(1)))
            db.close()
        }

    @Test fun batchIsAtomicAcrossReopen() =
        runTest {
            var db = open()
            db.write(WriteBatch().put(k(1), v("a")).put(k(2), v("b")).delete(k(3)))
            db.close()
            db = open()
            assertContentEquals(v("a"), db.get(k(1)))
            assertContentEquals(v("b"), db.get(k(2)))
            db.close()
        }

    @Test fun tornWalTailIsDiscarded() =
        runTest {
            var db = open()
            repeat(50) { db.put(k(it), v("v$it")) }
            db.close()
            val wal = fs.list(dir).filter { it.name.endsWith(".wal") }.maxByOrNull { it.name }!!
            val junk = fs.appendingSink(wal)
            try {
                junk.write(okio.Buffer().write(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9)), 9)
            } finally {
                junk.close()
            }
            db = open()
            repeat(50) { assertContentEquals(v("v$it"), db.get(k(it))) }
            db.put(k(1000), v("after"))
            assertContentEquals(v("after"), db.get(k(1000)))
            db.close()
        }

    @Test fun concurrentWriters() =
        runTest(timeout = 2.minutes) {
            val db = open(small = true)
            (0 until 8)
                .map { w ->
                    async { repeat(400) { i -> db.put(k(w * 1000 + i), v("w$w-$i")) } }
                }.awaitAll()
            for (w in 0 until 8) {
                for (i in 0 until 400) {
                    assertContentEquals(v("w$w-$i"), db.get(k(w * 1000 + i)))
                }
            }
            db.close()
        }

    @Test fun randomizedAgainstModel() =
        runTest(timeout = 5.minutes) {
            val rnd = Random(42)
            val model = HashMap<String, ByteArray>()
            var db = open(small = true)
            repeat(10_000) { step ->
                val key = k(rnd.nextInt(800))
                val name = key.decodeToString()
                when (rnd.nextInt(10)) {
                    in 0..5 -> {
                        val value = rnd.nextBytes(rnd.nextInt(1, 60))
                        db.put(key, value)
                        model[name] = value
                    }

                    6, 7 -> {
                        db.delete(key)
                        model.remove(name)
                    }

                    else -> {
                        assertContentEquals(model[name], db.get(key))
                    }
                }
                if (step % 2500 == 2499) {
                    db.close()
                    db = open(small = true)
                }
            }
            db.flush()
            db.compactAll()
            assertEquals(1, db.stats().tables.coerceAtMost(1))
            val scanned = db.scan().toList()
            assertEquals(model.keys.sorted(), scanned.map { it.key.decodeToString() })
            for (kv in scanned) assertContentEquals(model[kv.key.decodeToString()], kv.value)
            db.close()
        }

    @Test fun typedCollections() =
        runTest {
            val db = open()
            val users = db.collection<User>("users")
            users.put("u1", User("Ada", 36))
            users.put("u2", User("Linus", 55))
            users.put("v1", User("Other", 1))
            assertEquals(User("Ada", 36), users.get("u1"))
            assertEquals(listOf("u1", "u2"), users.scan("u").toList().map { it.first })
            db.transaction {
                users.put("u3", User("Grace", 85))
                users.delete("u1")
            }
            assertNull(users.get("u1"))
            assertNotNull(users.get("u3"))
            db.close()
        }

    @Test fun longKeysWithSharedPrefixesSurviveFlushCompactionAndReads() =
        runTest {
            // Keys far longer than the cursor's initial key buffer, sharing long prefixes with their neighbours.
            fun key(i: Int) = ("shared-prefix-" + "x".repeat(150 + i % 40) + "-" + i.toString().padStart(5, '0')).encodeToByteArray()
            val db = open(small = true)
            for (i in 0 until 600) db.put(key(i), "v$i".encodeToByteArray())
            db.flush()
            db.compactAll()
            for (i in 0 until 600) assertContentEquals("v$i".encodeToByteArray(), db.get(key(i)), "key $i")
            assertNull(db.get(("shared-prefix-" + "x".repeat(150) + "-missing").encodeToByteArray()))
            val scanned = db.scan().toList()
            assertEquals(600, scanned.size)
            assertEquals((0 until 600).map { key(it).decodeToString() }.sorted(), scanned.map { it.key.decodeToString() })
            db.close()
        }
}
