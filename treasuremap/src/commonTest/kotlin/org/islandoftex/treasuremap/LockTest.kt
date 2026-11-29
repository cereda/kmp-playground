// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The single-owner claim: an open atomically creates the lock file (create-exclusive is the one mutual-exclusion
 * primitive every file system gives common code), a second open is refused with `DatabaseLockedException` naming
 * the file, and close releases the claim. A crashed owner cannot release it — deleting the file belongs to whoever
 * KNOWS the owner died; the library refuses to guess.
 */
class LockTest {
    private val fs = SyncFileSystem(FakeFileSystem())

    @Test fun aSecondOpenIsRefusedAndTheFirstStillWorks() =
        runTest {
            val d = treasureMap(Storage.directory(fs, "/locked"))
            val again =
                assertFailsWith<DatabaseLockedException> { treasureMap(Storage.directory(fs, "/locked")) }
            assertTrue("${again.message}".contains("/locked/LOCK"), "the message names the lock file: ${again.message}")

            // the owner is unaffected by the refused guest
            d.put("k".encodeToByteArray(), "v".encodeToByteArray())
            assertEquals("v", d.get("k".encodeToByteArray())?.decodeToString())
            d.close()

            // close released the claim: the next open succeeds
            val third = treasureMap(Storage.directory(fs, "/locked"))
            third.close()
        }

    @Test fun closeReleasesTheClaim() =
        runTest {
            val d = treasureMap(Storage.directory(fs, "/released"))
            assertTrue(fs.exists("/released/LOCK".toPath()))
            d.close()
            assertFalse(fs.exists("/released/LOCK".toPath()))
        }

    @Test fun lockPolicyOffCreatesNoClaim() =
        runTest {
            val a = treasureMap(Storage.directory(fs, "/unlocked")) { lockPolicy = LockPolicy.Off }
            // the documented hazard, chosen deliberately by whoever sets Off: no claim file, no refusal
            assertFalse(fs.exists("/unlocked/LOCK".toPath()))
            a.close()
        }

    @Test fun singleFileClaimsASiblingOfTheContainer() =
        runTest {
            fs.createDirectories("/portable".toPath()) // Storage.file creates the FILE; the parent is the caller's
            val d = treasureMap(Storage.file(fs, "/portable/db.tmap"))
            assertTrue(fs.exists("/portable/db.tmap.lock".toPath()), "the claim is a sibling, outside the container")
            // and the container itself stays clean: the lock never entered its namespace
            assertTrue(fs.list("/portable".toPath()).map { it.name }.none { it == "LOCK" })
            d.close()
            assertFalse(fs.exists("/portable/db.tmap.lock".toPath()))
        }

    @Test fun aStaleClaimIsRefusedAndThenRecoverable() =
        runTest {
            // the crashed-owner case: the lock file is there, its writer is not
            fs.createDirectories("/stale".toPath())
            fs.write("/stale/LOCK".toPath()) { write("owner=deadbeef".encodeToByteArray()) }
            assertFailsWith<DatabaseLockedException> { treasureMap(Storage.directory(fs, "/stale")) }

            // the supervisor's step: whoever KNOWS the owner died deletes the file
            fs.delete("/stale/LOCK".toPath())
            val d = treasureMap(Storage.directory(fs, "/stale"))
            d.close()
        }

    @Test fun twoRacingOpensClaimExactlyOnce() =
        runTest {
            val outcomes =
                (0 until 8)
                    .map {
                        // each racer keeps ITS instance when it wins, so exactly one stays open and owns the claim
                        async { runCatching { treasureMap(Storage.directory(fs, "/race")) }.getOrNull() }
                    }.awaitAll()
            val winners = outcomes.filterNotNull()
            assertEquals(1, winners.size, "exactly one open wins the claim")
            winners.single().close()
            val again = treasureMap(Storage.directory(fs, "/race")) // the claim died with the winner's close
            again.close()
        }
}
