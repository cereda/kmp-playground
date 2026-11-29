// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap

import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The incremental backup: a file-level copy of the immutable table files into a DIRECTORY-mode database
 * directory — the first call copies everything, later calls copy only the manifest's new tables, remove
 * compaction garbage, and atomically replace the manifest. The target opens as a database holding the state
 * as of the backup's flush cut; a full portable backup must agree with it.
 */
class IncrementalBackupTest {
    private val fs = SyncFileSystem(FakeFileSystem())

    private suspend fun db(dir: String) =
        treasureMap(Storage.directory(fs, dir)) {
            memTable = 4.kb
            blockBytes = 512
        }

    private suspend fun seed(
        d: TreasureMapDb,
        prefix: String,
        from: Int,
        until: Int,
    ) {
        for (i in from until until) {
            d.put("${prefix}key$i".encodeToByteArray(), "value $prefix$i".encodeToByteArray())
        }
    }

    private suspend fun scanOf(opened: TreasureMapDb): List<String> =
        opened.scan().toList().map { "${it.key.decodeToString()}=${it.value.decodeToString()}" }

    private fun tablesOf(
        targetFs: FileSystem,
        targetDir: Path,
    ): Int = targetFs.list(targetDir).count { it.name.endsWith(".sst") }

    @Test fun aFirstBackupCarriesEverythingAndReopensAsADatabase() =
        runTest {
            val d = db("/live")
            seed(d, "a", 0, 100)
            d.backupIncrementalTo(fs, "/backup".toPath())
            d.close()

            val restored = treasureMap(Storage.directory(fs, "/backup"))
            assertEquals(100, restored.scan().toList().size)
            d.close()
        }

    @Test fun aSecondBackupAppliesOnlyTheDelta() =
        runTest {
            val d = db("/live")
            seed(d, "a", 0, 50)
            d.backupIncrementalTo(fs, "/backup".toPath())
            val afterFirst = tablesOf(fs, "/backup".toPath())

            seed(d, "b", 0, 50)
            d.put("akey7".encodeToByteArray(), "overwritten".encodeToByteArray())
            d.backupIncrementalTo(fs, "/backup".toPath())
            assertTrue(tablesOf(fs, "/backup".toPath()) >= afterFirst, "new tables arrived")
            d.close()

            val restored = treasureMap(Storage.directory(fs, "/backup"))
            val rows = scanOf(restored)
            assertEquals(100, rows.size, "both batches are in the target")
            assertEquals("akey7=overwritten", rows.first { it.startsWith("akey7") }, "the overwrite carried too")
            restored.close()
        }

    @Test fun compactionGarbageIsCollectedInTheTarget() =
        runTest {
            val d = db("/live")
            seed(d, "a", 0, 200)
            d.backupIncrementalTo(fs, "/backup".toPath())
            for (i in 0 until 100) d.delete("akey$i".encodeToByteArray())
            d.compactAll()
            d.backupIncrementalTo(fs, "/backup".toPath())

            assertEquals(
                fs.list("/live".toPath()).count { it.name.endsWith(".sst") },
                tablesOf(fs, "/backup".toPath()),
                "the target keeps exactly the manifest's live tables",
            )
            d.close()

            val restored = treasureMap(Storage.directory(fs, "/backup"))
            assertEquals(100, restored.scan().toList().size, "the deleted records stay deleted")
            restored.close()
        }

    @Test fun anIncrementalAgreesWithTheFullPortableBackup() =
        runTest {
            val d = db("/live")
            seed(d, "a", 0, 300)
            d.backupTo(fs, "/portable.tmap".toPath())
            d.backupIncrementalTo(fs, "/incremental".toPath())
            d.close()

            val full = treasureMap(Storage.file(fs, "/portable.tmap"))
            val inc = treasureMap(Storage.directory(fs, "/incremental"))
            assertEquals(scanOf(full), scanOf(inc), "the same state, however it was backed up")
            full.close()
            inc.close()
        }
}
