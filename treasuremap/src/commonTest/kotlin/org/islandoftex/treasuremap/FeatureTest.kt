// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.Serializable
import okio.IOException
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import okio.use
import org.islandoftex.treasuremap.internal.Lz4
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

@Serializable
data class Person(
    val name: String,
    val age: Int,
    val email: String,
    val tags: List<String> = emptyList(),
)

/** A one-property class for the double-index ordering tests (-0.0 against 0.0, NaN at the end). */
@Serializable
data class Scored(
    val score: Double,
)

/** A one-property class for the float-index edge tests: the same norm/valuesEqual paths, one value class smaller. */
@Serializable
data class Graded(
    val level: Float,
)

/**
 * Assorted feature-level checks that predate the focused suites: LZ4 round-trips, compression shrinking files,
 * index/query agreement, and the edge ordering of double index keys (−0.0 against 0.0, NaN last).
 */
class FeatureTest {
    private val fs = SyncFileSystem(FakeFileSystem())

    private suspend fun db() =
        treasureMap(Storage.directory(fs, "/ft")) {
            memTable = 4.kb
            blockBytes = 512
        }

    @Test fun lz4RoundTrip() {
        val rnd = Random(7)
        val samples =
            listOf(
                ByteArray(0),
                byteArrayOf(1),
                ByteArray(100) { 'a'.code.toByte() },
                ByteArray(5000) { (it % 17).toByte() },
                rnd.nextBytes(3000),
                ("hello world ".repeat(300)).encodeToByteArray(),
            )
        for (s in samples) assertContentEquals(s, Lz4.decompress(Lz4.compress(s), 0, Lz4.compress(s).size, s.size))
        val text = ("user/000123/profile ".repeat(200)).encodeToByteArray()
        assertTrue(Lz4.compress(text).size < text.size / 4)
    }

    @Test fun compressionShrinksFiles() =
        runTest {
            suspend fun sizeWith(
                c: Compression,
                dir: String,
            ): Long {
                val d =
                    treasureMap(Storage.directory(fs, dir)) {
                        compression = c
                        memTable = 64.kb
                    }
                repeat(2000) {
                    d.put(
                        "user/${it.toString().padStart(6, '0')}".encodeToByteArray(),
                        "status=active;plan=pro;region=eu-west".encodeToByteArray(),
                    )
                }
                d.flush()
                d.compactAll()
                val bytes = d.stats().tableBytes
                d.close()
                return bytes
            }
            val raw = sizeWith(Compression.None, "/c-none")
            val packed = sizeWith(Compression.Lz4, "/c-lz4")
            assertTrue(packed < raw, "lz4 $packed should be smaller than raw $raw")
        }

    @Test fun indexesAndQueries() =
        runTest {
            val d = db()
            val people = d.collection<Person>("people") {}
            val byAge = people.index("age") { it.age }
            val byEmail = people.index("email", unique = true) { it.email }
            val byTag = people.indexMany("tag") { it.tags }

            people["a"] = Person("Ada", 36, "ada@x.org", listOf("math", "uk"))
            people["l"] = Person("Linus", 55, "linus@x.org", listOf("os"))
            people["g"] = Person("Grace", 85, "grace@x.org", listOf("math", "navy"))
            people["k"] = Person("Kid", 7, "kid@x.org")

            assertEquals(listOf("k", "a"), byAge.between(0, 40).ids())
            assertEquals(listOf("l", "g"), byAge.atLeast(50).ids())
            assertEquals(listOf("a"), byAge.eq(36).ids())
            assertEquals(listOf("a", "g"), byTag.eq("math").ids())
            assertEquals("l", byEmail.eq("linus@x.org").firstOrNull()?.first)
            assertEquals(2, byAge.all().limit(2).count())

            assertFailsWith<TreasureMapException> { people["z"] = Person("Imposter", 1, "ada@x.org") }
            assertNull(people.get("z"))

            people["a"] = Person("Ada", 37, "ada@x.org", listOf("math")) // index entries move atomically
            assertEquals(emptyList(), byAge.eq(36).ids())
            assertEquals(listOf("a"), byAge.eq(37).ids())
            assertEquals(listOf("a", "g"), byTag.eq("math").ids())
            assertEquals(emptyList(), byTag.eq("uk").ids())

            people.remove("g")
            assertEquals(listOf("a"), byTag.eq("math").ids())
            assertEquals(listOf("k", "a", "l"), byAge.all().ids())

            d.flush()
            d.compactAll() // still correct after everything is on disk
            assertEquals(listOf("k", "a", "l"), byAge.all().ids())
            d.close()
        }

    @Test fun negativeAndMixedNumbersOrder() =
        runTest {
            val d = db()
            val c = d.collection<Person>("n")
            val ix = c.index("age") { it.age }
            for ((i, a) in listOf(5, -3, 100, 0, -100, 42).withIndex()) c["p$i"] = Person("x", a, "e$i")
            assertEquals(listOf(-100, -3, 0, 5, 42, 100), ix.all().values().map { it.age })
            assertEquals(listOf(-3, 0, 5), ix.between(-3, 5).values().map { it.age })
            d.close()
        }

    @Test fun findConditionsAgreeWithTheIndexOnDoubles() =
        runTest {
            val d = db()
            val c = d.collection<Scored>("f")
            val ix = c.index(Scored::score)
            c["zero"] = Scored(0.0)
            c["negzero"] = Scored(-0.0)
            c["pos"] = Scored(1.5)
            c["neg"] = Scored(-1.5)
            c["nan"] = Scored(Double.NaN)

            // the condition layer must accept what the index layer served: -0.0 == 0.0 in both
            assertEquals(listOf("negzero", "zero"), c.find { Scored::score eq 0.0 }.ids())
            assertEquals(listOf("negzero", "zero"), c.find { Scored::score eq -0.0 }.ids())
            // the at-least range reaches past +infinity, so it includes the NaN record (index order)
            assertEquals(listOf("negzero", "zero", "pos", "nan"), c.find { Scored::score gte -1.0 }.ids())
            assertEquals(listOf("neg", "negzero", "zero"), c.find { Scored::score lte 1.0 }.ids())
            assertEquals(listOf("neg", "negzero", "zero", "pos"), c.find { Scored::score between -1.5..1.5 }.ids())
            assertEquals(listOf("neg"), c.find { Scored::score lt 0.0 }.ids()) // the zero records are not BELOW zero
            // NaN matches by encoding (the index cannot tell bit patterns apart)
            assertEquals(listOf("nan"), c.find { Scored::score eq Double.NaN }.ids())
            // a condition no index serves falls back to the id-ordered scan
            assertEquals(listOf("neg", "negzero", "pos", "zero"), c.find { Scored::score neq Double.NaN }.ids())
            d.close()
        }

    @Test fun findConditionsAgreeWithTheIndexOnFloats() =
        runTest {
            val d = db()
            val c = d.collection<Graded>("f32")
            val ix = c.index(Graded::level)
            c["zero"] = Graded(0.0f)
            c["negzero"] = Graded(-0.0f)
            c["pos"] = Graded(1.5f)
            c["neg"] = Graded(-1.5f)
            c["nan"] = Graded(Float.NaN)

            // the float branches of the Cmp normalizer and boxed equality: -0.0f == 0.0f in both layers
            assertEquals(listOf("negzero", "zero"), c.find { Graded::level eq 0.0f }.ids())
            assertEquals(listOf("negzero", "zero"), c.find { Graded::level eq -0.0f }.ids())
            // the at-least range reaches past +infinity, so it includes the NaN record (index order)
            assertEquals(listOf("negzero", "zero", "pos", "nan"), c.find { Graded::level gte -1.0f }.ids())
            assertEquals(listOf("neg", "negzero", "zero"), c.find { Graded::level lte 1.0f }.ids())
            assertEquals(listOf("neg", "negzero", "zero", "pos"), c.find { Graded::level between -1.5f..1.5f }.ids())
            assertEquals(listOf("neg"), c.find { Graded::level lt 0.0f }.ids()) // the zero records are not BELOW zero
            // NaN matches by encoding (the index cannot tell bit patterns apart)
            assertEquals(listOf("nan"), c.find { Graded::level eq Float.NaN }.ids())
            // a condition no index serves falls back to the id-ordered scan
            assertEquals(listOf("neg", "negzero", "pos", "zero"), c.find { Graded::level neq Float.NaN }.ids())
            d.close()
        }

    @Test fun minusZeroAndZeroAreTheSameDoubleIndexKey() =
        runTest {
            val d = db()
            val c = d.collection<Scored>("z")
            val byScore = c.index(Scored::score)
            c["zero"] = Scored(0.0)
            c["negzero"] = Scored(-0.0)
            c["pos"] = Scored(1.5)
            c["neg"] = Scored(-1.5)

            // equal in Kotlin, so equal in the index: both records answer either spelling, in every range shape
            assertEquals(listOf("negzero", "zero"), byScore.eq(0.0).ids())
            assertEquals(listOf("negzero", "zero"), byScore.eq(-0.0).ids())
            assertEquals(listOf("neg", "negzero", "zero"), byScore.atMost(0.0).ids())
            assertEquals(listOf("negzero", "zero", "pos"), byScore.atLeast(0.0).ids())
            assertEquals(listOf("neg", "negzero", "zero", "pos"), byScore.between(-1.5, 1.5).ids())

            // and the whole thing survives the trip to disk
            d.flush()
            d.compactAll()
            assertEquals(listOf("negzero", "zero"), byScore.eq(0.0).ids())
            d.close()
        }

    @Test fun doubleIndexesSortNanLastAndMatchItByEncoding() =
        runTest {
            val d = db()
            val c = d.collection<Scored>("nan")
            val byScore = c.index(Scored::score)
            c["one"] = Scored(1.0)
            c["inf"] = Scored(Double.POSITIVE_INFINITY)
            c["nan"] = Scored(Double.NaN) // NaN != NaN, but the encoding is canonical, so eq finds it

            assertEquals(listOf("one", "inf", "nan"), byScore.all().ids()) // NaN sorts after +infinity
            assertEquals(listOf("nan"), byScore.eq(Double.NaN).ids())
            assertEquals(emptyList(), byScore.between(2.0, Double.MAX_VALUE).ids()) // ranges stop at real numbers
            d.close()
        }

    @Test fun getManyReadsInOrderSeesStagedWritesAndWorksOnSnapshots() =
        runTest {
            val d = db()
            d.put("a".encodeToByteArray(), byteArrayOf(1))
            d.put("c".encodeToByteArray(), byteArrayOf(3))

            val keys = listOf("a".encodeToByteArray(), "b".encodeToByteArray(), "c".encodeToByteArray())
            val r = d.getMany(keys)
            assertEquals(3, r.size)
            assertContentEquals(byteArrayOf(1), r[0], "first key")
            assertNull(r[1], "absent key")
            assertContentEquals(byteArrayOf(3), r[2], "third key")

            d.transaction {
                d.put("b".encodeToByteArray(), byteArrayOf(2))
                assertContentEquals(byteArrayOf(2), d.getMany(keys)[1], "staged write visible inside the transaction")
            }

            d.withSnapshot { snap ->
                d.put("c".encodeToByteArray(), byteArrayOf(9))
                assertContentEquals(byteArrayOf(3), snap.getMany(keys)[2], "the frozen view")
            }
            d.close()
        }

    @Test fun indexAddedLaterIsBackfilledAutomatically() =
        runTest {
            val d = db()
            val c = d.collection<Person>("people")
            c["a"] = Person("Ada", 36, "a@x")
            c["b"] = Person("Bob", 20, "b@x")
            val ix = c.index("age") { it.age } // registered after data exists
            assertEquals(listOf("b", "a"), ix.all().ids()) // built on first use, no reindex() needed
            c.reindex() // manual rebuild is still available and harmless
            assertEquals(listOf("b", "a"), ix.all().ids())
            d.close()
        }

    @Test fun transactionsAreAtomicAndSeeTheirOwnWrites() =
        runTest {
            val d = db()
            val c = d.collection<Person>("p")
            c["a"] = Person("Ada", 36, "a@x")

            d.transaction {
                c["b"] = Person("Bob", 20, "b@x")
                assertEquals("Bob", c["b"]?.name) // read-your-writes
                c.remove("a")
                assertNull(c["a"])
                assertEquals(listOf("b"), c.all().ids()) // scan sees overlay
            }
            assertEquals(listOf("b"), c.all().ids())

            assertFailsWith<IllegalStateException> {
                d.transaction {
                    c["c"] = Person("Cy", 1, "c@x")
                    error("boom")
                }
            }
            assertNull(c["c"]) // rolled back

            // survives reopen
            d.close()
            val d2 = db()
            assertEquals(listOf("b"), d2.collection<Person>("p").all().ids())
            d2.close()
        }

    @Test fun snapshotWithQueries() =
        runTest {
            val d = db()
            val c = d.collection<Person>("p")
            val ix = c.index("age") { it.age }
            c["a"] = Person("Ada", 36, "a@x")
            d.withSnapshot { snap ->
                c["b"] = Person("Bob", 20, "b@x")
                assertEquals(listOf("a"), ix.all().from(snap).ids())
                assertEquals(listOf("b", "a"), ix.all().ids())
            }
            d.close()
        }

    // ---- portable single-file mode ------------------------------------------------------------
    @Test fun portableFileBasicsAndReopen() =
        runTest {
            val host = FakeFileSystem()
            val file = "/app.tmap".toPath()
            var d =
                TreasureMapDb.open(Storage.file(host, file)) {
                    memTable = 8.kb
                    blockBytes = 512
                }
            repeat(1500) { d.put("k$it".encodeToByteArray(), "value-$it".encodeToByteArray()) }
            d.delete("k7".encodeToByteArray())
            d.close()
            assertEquals(1, host.list("/".toPath()).size, "only one file on the host")

            d =
                TreasureMapDb.open(Storage.file(host, file)) {
                    memTable = 8.kb
                    blockBytes = 512
                }
            assertNull(d.get("k7".encodeToByteArray()))
            repeat(1500) { if (it != 7) assertContentEquals("value-$it".encodeToByteArray(), d.get("k$it".encodeToByteArray())) }
            d.flush()
            d.compactAll()
            assertEquals(1499, d.scan().toList().size)
            d.close()
        }

    @Test fun portableFileReusesFreedSpace() =
        // the budget is generous: the emulated ARM64 lane runs the suite several times slower than native
        runTest(timeout = 15.minutes) {
            val host = FakeFileSystem()
            val file = "/app.tmap".toPath()
            val d =
                TreasureMapDb.open(Storage.file(host, file)) {
                    memTable = 16.kb
                    blockBytes = 512
                    compactionMinMerge = 3
                }
            repeat(6000) { d.put("k${it % 300}".encodeToByteArray(), Random(it).nextBytes(64)) }
            d.flush()
            d.compactAll()
            val size1 = host.metadata(file).size!!
            repeat(6000) { d.put("k${it % 300}".encodeToByteArray(), Random(it + 1).nextBytes(64)) }
            d.flush()
            d.compactAll()
            val size2 = host.metadata(file).size!!
            d.close()
            assertTrue(size2 < size1 * 3, "file should reuse space, not grow without bound ($size1 -> $size2)")
        }

    @Test fun portableFileDetectsDamagedSuperblocks() =
        runTest {
            val host = FakeFileSystem()
            val file = "/app.tmap".toPath()
            val d = TreasureMapDb.open(Storage.file(host, file))
            d.put("a".encodeToByteArray(), "1".encodeToByteArray())
            d.close()
            val h = host.openReadWrite(file)
            h.write(10, ByteArray(20) { 0x55 }, 0, 20) // damage slot A
            h.write(4096 + 10, ByteArray(20) { 0x55 }, 0, 20) // damage slot B
            h.close()
            assertFailsWith<TreasureMapCorruptionException> { TreasureMapDb.open(Storage.file(host, file)) }
        }

    @Test fun portableFileWorksWithTypedLayer() =
        runTest {
            val host = FakeFileSystem()
            val file = "/app.tmap".toPath()
            var d = treasureMap(Storage.file(host, "/app.tmap"))
            val c = d.collection<Person>("p")
            val ix = c.index("age") { it.age }
            c["a"] = Person("Ada", 36, "a@x")
            d.close()
            d = TreasureMapDb.open(Storage.file(host, file))
            val c2 = d.collection<Person>("p")
            val ix2 = c2.index("age") { it.age }
            assertEquals(listOf("a"), ix2.eq(36).ids())
            d.close()
        }

    @Test fun forcedCompactionMergesWhenNoTierFills() =
        runTest {
            val d =
                treasureMap(Storage.directory(fs, "/fc")) {
                    memTable = 64.kb
                    blockBytes = 512
                    compactionMinMerge = 4
                    compactionMaxMerge = 4
                    forceCompactionAt = 6
                    writeStallAt = 10
                }
            // flush tables of alternating sizes (1x, 3x, 9x the first one): no four adjacent tables share a
            // size tier, so the tier rule never fires and the too-many-tables rule must do the work
            var k = 0
            for (size in listOf(1, 3, 9, 1, 3, 9, 1)) {
                repeat(size) {
                    d.put("k${k.toString().padStart(4, '0')}".encodeToByteArray(), "v$k".encodeToByteArray())
                    k++
                }
                d.flush()
            }
            // the background compactor may already have merged before we look: just count and wait
            assertTrue(d.stats().tables <= 7, "flushed tables: ${d.stats().tables}")
            // the forced rule merges the cheapest run down to 4 tables
            withTimeout(30_000) {
                while (d.stats().tables >= 7) delay(10)
            }
            assertTrue(d.stats().compactions >= 1, "a compaction must have run")
            for (i in 0 until k) {
                assertContentEquals("v$i".encodeToByteArray(), d.get("k${i.toString().padStart(4, '0')}".encodeToByteArray()), "key $i")
            }
            d.close()
        }

    @Test fun compactingOnlyTombstonesLeavesNoTable() =
        runTest {
            val d = db()
            repeat(100) { d.put("k$it".encodeToByteArray(), "v$it".encodeToByteArray()) }
            d.flush()
            val flushedBefore = d.stats().bytesFlushed
            repeat(100) { d.delete("k$it".encodeToByteArray()) }
            d.flush()
            // the flushes are explicit and synchronous, so the tombstones' bytes are on disk now; whether
            // the background compactor already merged the all-tombstone tables away before we look is a
            // race the fast CI runner once lost (tables was already 0) and does not concern the contract:
            // what must hold is that compaction of an all-tombstone state leaves NO table behind
            assertTrue(d.stats().bytesFlushed > flushedBefore, "the tombstones must have been flushed")
            d.compactAll() // everything merged is a tombstone: the merged table would be empty
            assertEquals(0, d.stats().tables)
            assertNull(d.get("k1".encodeToByteArray()))
            d.put("after".encodeToByteArray(), byteArrayOf(1)) // and the database still works
            assertContentEquals(byteArrayOf(1), d.get("after".encodeToByteArray()))
            d.close()
        }

    @Test fun backupIsAPortableDatabaseThatReopensCompleteAndSmaller() =
        // ten thousand container-committing transactions; native is slow at those
        // a portable (single-file) source, because portable files never shrink: the backup must.
        // The dead weight has to dwarf the container's allocation slack, so 4900 of 5000 die.
        // The budget is generous: the emulated ARM64 lane runs the suite several times slower than native.
        runTest(timeout = 15.minutes) {
            var d = treasureMap(Storage.file(fs, "/src.tmap".toPath()))
            val c = d.collection<Person>("p")
            c.index("age") { it.age }
            repeat(5000) { c["k$it"] = Person("n$it", it % 90, "e$it@x.org") }
            repeat(4900) { c.delete("k$it") } // only k4900..k4999 survive; their tombstones stay in the file

            val sourceSize = fs.metadata("/src.tmap".toPath()).size!!
            d.backupTo(fs, "/backup.tmap".toPath())
            assertFailsWith<IOException> { d.backupTo(fs, "/backup.tmap".toPath()) } // never clobber a backup
            d.close()

            // the backup is itself a database: records, indexes and the catalog all come back
            val restored = TreasureMapDb.open(Storage.file(fs, "/backup.tmap".toPath()))
            val restoredPeople = restored.collection<Person>("p")
            val restoredByAge = restoredPeople.index(Person::age) // the same index as before: no rebuild
            assertEquals(100, restoredPeople.count())
            assertNull(restoredPeople.get("k1"))
            assertEquals("n4950", restoredPeople.get("k4950")!!.name)
            assertEquals(listOf("k4950"), restoredByAge.eq(0).ids())
            // ... and the tombstones and dead space are gone: the portable file is the smaller form
            val backupSize = fs.metadata("/backup.tmap".toPath()).size!!
            assertTrue(backupSize < sourceSize, "backup ($backupSize) should be smaller than the source ($sourceSize)")
            restored.close()
        }

    @Test fun verifyReportsHealthAndFindsCorruption() =
        runTest {
            val host = FakeFileSystem()
            val dir = SyncFileSystem(host)
            var d = treasureMap(Storage.directory(dir, "/vf"))
            repeat(50) { d.put("k$it".encodeToByteArray(), "value-$it".encodeToByteArray()) }
            d.flush()
            repeat(20) { d.delete("k$it".encodeToByteArray()) }
            d.flush()
            d.compactAll()

            val healthy = d.verify()
            assertTrue(healthy.ok, "healthy database: ${healthy.problems}")
            assertEquals(30, healthy.entries) // the tombstoned keys are not live records

            d.close()
            // damage one byte inside the table file on disk
            val table = host.list("/vf".toPath()).first { it.name.endsWith(".sst") }
            host.openReadWrite(table).use { it.write(0, byteArrayOf(0x55), 0, 1) }
            d = treasureMap(Storage.directory(dir, "/vf"))
            val broken = d.verify()
            assertTrue(!broken.ok, "the damage must be found")
            assertTrue(broken.problems.first().contains(table.name), "the problem names the file: ${broken.problems}")
            d.close()
        }

    @Test fun aFailedBackupLeavesNoGhostBehind() =
        runTest {
            val host = FakeFileSystem()
            val dir = SyncFileSystem(host)

            // an EARLY failure (the target's parent does not exist): nothing may be created
            val source = treasureMap(Storage.directory(dir, "/bk"))
            source.put("k".encodeToByteArray(), byteArrayOf(1))
            assertFailsWith<IOException> { source.backupTo(dir, "/no-such-dir/backup.tmap".toPath()) }
            assertNull(host.metadataOrNull("/no-such-dir/backup.tmap".toPath()))

            // a MID-COPY failure (the source's table is damaged on disk): the partial target must be removed
            repeat(30) { source.put("k$it".encodeToByteArray(), "v$it".encodeToByteArray()) }
            source.flush()
            source.close()
            val table = host.list("/bk".toPath()).first { it.name.endsWith(".sst") }
            host.openReadWrite(table).use { it.write(0, byteArrayOf(0x55), 0, 1) }
            val brokenSource = treasureMap(Storage.directory(dir, "/bk")) // a cold cache: the scan hits the disk
            assertFailsWith<TreasureMapCorruptionException> { brokenSource.backupTo(dir, "/attempt.tmap".toPath()) }
            assertNull(host.metadataOrNull("/attempt.tmap".toPath()), "the partial backup must not survive")
            brokenSource.close()

            // ... and a healthy backup still works afterwards
            val good = treasureMap(Storage.directory(dir, "/bk2"))
            good.put("fine".encodeToByteArray(), byteArrayOf(7))
            good.backupTo(dir, "/fine.tmap".toPath())
            good.close()
            TreasureMapDb.open(Storage.file(dir, "/fine.tmap".toPath())).use {
                assertContentEquals(byteArrayOf(7), it.get("fine".encodeToByteArray()))
            }
        }
}
