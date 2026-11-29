// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.Serializable
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.fail
import kotlin.time.Duration.Companion.minutes

/**
 * Format-stability guard.
 *
 * `src/jvmTest/resources/golden/` holds two databases that were written by an earlier build and are committed to the
 * repository: one as a directory and one as a single portable file. Every test run opens COPIES of them with the
 * current code and checks that everything is still there and still works (raw keys, deletes, a collection with
 * property indexes, data that only exists in the write-ahead log, writing to the old files afterwards).
 *
 * If this test fails after a change, you changed something that would break users' existing databases. Either undo
 * the change, or make the new code read the old format (and add a migration), and ONLY THEN consider regenerating:
 *
 *     scripts/make-golden.sh        # then commit src/jvmTest/resources/golden
 *
 * Regenerating silently "fixes" the test by throwing the old format away, so it should be a deliberate, reviewed act
 * (and normally accompanied by a format version bump with a reader for the previous one).
 */
class GoldenTest {
    @Serializable
    data class GoldenPerson(
        val name: String,
        val age: Int,
        val email: String,
        val tags: List<String> = emptyList(),
    )

    private val fs = FileSystem.SYSTEM
    private val goldenRoot: Path = "src/jvmTest/resources/golden".toPath() // Gradle runs tests in the project directory
    private val dirGolden: Path = goldenRoot / "directory"
    private val fileGolden: Path = goldenRoot / "single-file" / "golden.tmap"
    private val scratch: Path =
        FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "treasuremap-golden-${Random.nextLong().toString(16).removePrefix("-")}"

    @AfterTest fun cleanUp() {
        fs.deleteRecursively(scratch)
    }

    // ------------------------------------------------------------------------------------ the data set

    private fun key(i: Int) = "key-${i.toString().padStart(6, '0')}".encodeToByteArray()

    private fun value(i: Int) = "value-$i-".repeat(1 + i % 5).encodeToByteArray()

    private fun isDeleted(i: Int) = i < 3000 && i % 10 == 0

    private fun peopleData(): Map<String, GoldenPerson> =
        (0 until 200).associate { "p$it" to GoldenPerson("Name${it % 17}", it % 90, "p$it@x.org", listOf("t${it % 5}", "u${it % 3}")) }

    private val late = GoldenPerson("Late", 99, "late@x.org", listOf("t0"))

    private fun openPeople(db: TreasureMapDb): TreasureMapCollection<GoldenPerson> =
        db.collection<GoldenPerson>("people") {
            index(GoldenPerson::age)
            index(GoldenPerson::email, unique = true)
            indexMany(GoldenPerson::tags)
        }

    // ------------------------------------------------------------------------------------ writing the golden files

    private suspend fun populate(storage: Storage) {
        val db =
            treasureMap(storage) {
                memTable = 16.kb
                blockBytes = 512
            }
        for (i in 0 until 3000) db.put(key(i), value(i)) // many flushes and background compactions
        for (i in 0 until 3000 step 10) db.delete(key(i)) // tombstones
        val people = openPeople(db)
        people.putAll(peopleData())
        db.flush()
        db.compactAll() // everything so far lives in table files...
        for (i in 3000 until 3100) db.put(key(i), value(i)) // ...and these exist only in the write-ahead log
        people.put("late", late)
        db.close() // close() does not flush: the WAL is what stays behind
    }

    private suspend fun generateAll() {
        fs.deleteRecursively(goldenRoot)
        fs.createDirectories(dirGolden)
        populate(Storage.directory(fs, dirGolden))
        fs.createDirectories(fileGolden.parent!!)
        populate(Storage.file(fs, fileGolden))
        fs.write(goldenRoot / "README.txt") {
            writeUtf8(
                """
                Golden databases: written by an earlier build of TreasureMap, committed on purpose.
                GoldenTest opens copies of them with the current code. Do not edit or regenerate these files unless you
                are deliberately changing the on-disk format (see the comment at the top of GoldenTest.kt).

                directory/                  a database in directory mode (.sst tables, .wal, MANIFEST)
                single-file/golden.tmap   the same data in a portable single file
                table format at generation: TRSRMP03    container format: TRSRMPFS
                """.trimIndent() + "\n",
            )
        }
    }

    // Test runs never generate the golden files: the committed set is the contract that databases written by an
    // OLDER build still open, so generating here (with the current build) would silently destroy that proof.
    // This only guards IDE runs; the Gradle precondition (checkGoldenDatabases) fails before jvmTest starts.
    private suspend fun ensureGolden() {
        if (fs.exists(dirGolden) && fs.exists(fileGolden)) return
        fail(
            "The golden databases expected under $goldenRoot are missing. They are the on-disk format contract: " +
                "restore them from the repository, or regenerate them deliberately with scripts/make-golden.sh " +
                "(which passes -PupdateGolden=true), review and commit the result, then run the tests again.",
        )
    }

    // ------------------------------------------------------------------------------------ reading them back

    private suspend fun verify(storage: Storage) {
        val db =
            treasureMap(storage) {
                memTable = 16.kb
                blockBytes = 512
            }

        // raw keys: survivors, deletes, and the 100 that were only in the WAL
        for (i in 0 until 3100) {
            val actual = db.get(key(i))
            if (isDeleted(i)) assertNull(actual, "key $i should be deleted") else assertContentEquals(value(i), actual, "key $i")
        }
        val raw = db.scan(key(0), "key.".encodeToByteArray()).toList() // '.' sorts right after '-', so this is every "key-..."
        assertEquals(3100 - 300, raw.size, "number of raw keys")

        // the collection: records, indexes, and the record that only the WAL has
        val people = openPeople(db)
        val expected = peopleData() + ("late" to late)
        assertEquals(expected.size, people.count())
        for ((id, person) in expected) assertEquals(person, people[id], "person $id")

        assertEquals(expected.filterValues { it.age == 42 }.keys, people.find { GoldenPerson::age eq 42 }.ids().toSet())
        assertEquals(expected.filterValues { "t3" in it.tags }.keys, people.find { GoldenPerson::tags contains "t3" }.ids().toSet())
        assertEquals(expected.filterValues { it.age in 10..20 }.keys, people.find { GoldenPerson::age between (10..20) }.ids().toSet())
        assertEquals(listOf("late"), people.find { GoldenPerson::email eq "late@x.org" }.ids())

        // the old files must also accept new writes, and those writes must survive a reopen
        db.put(key(9000), value(9000))
        people.put("new", GoldenPerson("New", 42, "new@x.org", listOf("t3")))
        db.flush()
        assertContentEquals(value(9000), db.get(key(9000)))
        assertEquals(setOf("new") + expected.filterValues { it.age == 42 }.keys, people.find { GoldenPerson::age eq 42 }.ids().toSet())
        db.close()
    }

    private fun copyDirectory(
        from: Path,
        to: Path,
    ) {
        fs.createDirectories(to)
        for (f in fs.list(from)) fs.copy(f, to / f.name)
    }

    // ------------------------------------------------------------------------------------ tests

    @Test fun currentCodeReadsTheGoldenDirectoryDatabase() =
        runTest(timeout = 3.minutes) {
            ensureGolden()
            val copy = scratch / "directory"
            copyDirectory(dirGolden, copy) // never open the committed files themselves: opening rewrites the manifest
            verify(Storage.directory(fs, copy))
        }

    @Test fun currentCodeReadsTheGoldenSingleFileDatabase() =
        runTest(timeout = 3.minutes) {
            ensureGolden()
            fs.createDirectories(scratch)
            val copy = scratch / "golden.tmap"
            fs.copy(fileGolden, copy)
            verify(Storage.file(fs, copy))
        }

    /** Only does anything when run through `scripts/make-golden.sh` (which passes -PupdateGolden=true). */
    @Test fun regenerateGolden() =
        runTest(timeout = 3.minutes) {
            if (System.getProperty("golden.update") != "true") return@runTest
            generateAll()
            println("golden databases regenerated in $goldenRoot: review and commit them")
        }
}
