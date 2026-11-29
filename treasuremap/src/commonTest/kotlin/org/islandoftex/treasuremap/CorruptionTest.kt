// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap

import kotlinx.coroutines.test.runTest
import okio.Buffer
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import org.islandoftex.treasuremap.internal.ByteReader
import org.islandoftex.treasuremap.internal.Crc32c
import org.islandoftex.treasuremap.internal.SsTable
import org.islandoftex.treasuremap.internal.VersionEdit
import org.islandoftex.treasuremap.internal.writeVarint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/**
 * A corrupted or crafted file must come back as [TreasureMapCorruptionException]: never as a crash, a wrong
 * answer or a runaway allocation. The crafted records below pass their checksum (they are written as valid
 * blocks), so a miss here would have been silent. Everything runs in `commonTest`, on every target.
 */
class CorruptionTest {
    private val magic = 0x545253524D503033L // "TRSRMP03"

    // ---- the byte reader --------------------------------------------------------------------

    @Test fun absurdLengthsFailInsteadOfOverrunning() {
        assertFailsWith<TreasureMapCorruptionException> { ByteReader(ByteArray(4)).bytes(5) }
        // The length check used to be `pos + n > limit`, which n near Int.MAX_VALUE can wrap right past.
        assertFailsWith<TreasureMapCorruptionException> { ByteReader(ByteArray(4)).bytes(Int.MAX_VALUE) }
        assertFailsWith<TreasureMapCorruptionException> { ByteReader(ByteArray(4)).skip(Int.MAX_VALUE) }
    }

    // ---- the manifest -----------------------------------------------------------------------

    @Test fun manifestEditWithInflatedCountsFails() {
        // "a record with a million added files" in a two-byte edit; the count must not drive the allocation.
        assertFailsWith<TreasureMapCorruptionException> { VersionEdit.decode(Buffer().also { it.writeVarint(1_000_000) }.readByteArray()) }
        // The varint form of a negative number as a count.
        assertFailsWith<TreasureMapCorruptionException> { VersionEdit.decode(Buffer().also { it.writeVarint(-1L) }.readByteArray()) }
    }

    // ---- the write-ahead log ---------------------------------------------------------------

    @Test fun walRecordWithInflatedOpCountFails() {
        // "a batch of a million ops" in a two-byte payload must fail loudly, not drive the replay loop.
        val payload = Buffer().also { it.writeVarint(1_000_000) }.readByteArray()
        var applied = 0
        assertFailsWith<TreasureMapCorruptionException> { WriteBatch.forEachOp(payload) { _, _ -> applied++ } }
        assertEquals(0, applied)
    }

    // ---- the reserved key range -------------------------------------------------------------

    @Test fun rawWritesIntoTheCatalogRangeAreRejected() =
        runTest {
            val host = FakeFileSystem()
            val reserved = byteArrayOf(0xFF.toByte()) + "sneaky".encodeToByteArray()
            val d = treasureMap(Storage.directory(SyncFileSystem(host), "/rk")) { memTable = 64.kb }
            assertFailsWith<TreasureMapException> { d.put(reserved, "x".encodeToByteArray()) }
            assertFailsWith<TreasureMapException> { d.delete(reserved) }
            assertFailsWith<TreasureMapException> {
                d.write(WriteBatch().put("ok".encodeToByteArray(), byteArrayOf(1)).put(reserved, byteArrayOf(2)))
            }
            assertFailsWith<TreasureMapException> {
                d.transaction { d.put(reserved, byteArrayOf(3)) } // the transaction path goes through write() too
            }
            assertNull(d.get(reserved))
            d.put("ok".encodeToByteArray(), byteArrayOf(1)) // everything else still works
            d.close()
            // ... and a reopen proves the catalog was never touched
            val d2 = treasureMap(Storage.directory(SyncFileSystem(host), "/rk"))
            d2.collection<Person>("p").put("a", Person("Ada", 36, "a@x.org"))
            assertEquals(Person("Ada", 36, "a@x.org"), d2.collection<Person>("p").get("a"))
            d2.close()
        }

    // ---- the tables -------------------------------------------------------------------------

    /** `[payload][type:1][crc32c:4]`, the stored form of one block with the type 0 (raw) payload. */
    private fun storedBlock(payload: ByteArray): ByteArray {
        val body = payload + byteArrayOf(0)
        val crc = Buffer()
        crc.writeInt(Crc32c.compute(body))
        val out = Buffer()
        out.write(body)
        out.write(crc.readByteArray())
        return out.readByteArray()
    }

    /** A valid payload for a table with no data blocks: block count 0, empty largest key. */
    private fun noBlocks(): ByteArray {
        val b = Buffer()
        b.writeVarint(0)
        b.writeVarint(0)
        return b.readByteArray()
    }

    /** The loader assumes an empty-shaped but valid bloom filter if it sees `[format][k][64 zero bytes]`. */
    private val zeroBloom: ByteArray = byteArrayOf(1, 6) + ByteArray(64)

    private fun footer(
        indexOffset: Long,
        indexLen: Long,
        bloomOffset: Long,
        bloomLen: Long,
        magic: Long,
    ): ByteArray {
        val b = Buffer()
        b.writeLong(indexOffset)
        b.writeLong(indexLen)
        b.writeLong(bloomOffset)
        b.writeLong(bloomLen)
        b.writeLong(0) // entryCount
        b.writeLong(magic)
        return b.readByteArray()
    }

    /** A minimal but valid table file: an empty index, one empty bloom block, the footer. */
    private fun validTable(): ByteArray {
        val idx = storedBlock(noBlocks())
        val bloom = storedBlock(zeroBloom)
        return idx + bloom + footer(0, idx.size.toLong(), idx.size.toLong(), bloom.size.toLong(), magic)
    }

    private fun writeAndAssertCorruption(
        file: String,
        table: ByteArray,
    ) {
        val fs = FakeFileSystem()
        val path = file.toPath()
        fs.write(path) { write(table) }
        assertFailsWith<TreasureMapCorruptionException> { SsTable.load(fs, path, 1, 1, cache = null) }
    }

    // A table the current code must in fact accept, put next to the corrupted ones so the failures
    // below are known to be about the damage, not about the shape of the harness file itself.
    @Test fun validMinimalTableLoads() {
        val fs = FakeFileSystem()
        fs.write("/t0.sst".toPath()) { write(validTable()) }
        SsTable.load(fs, "/t0.sst".toPath(), 1, 1, cache = null).close()
    }

    @Test fun tableIndexWithInflatedBlockCountFails() {
        val inflated =
            Buffer()
                .also {
                    it.writeVarint(1_000_000)
                    it.writeVarint(0)
                }.readByteArray()
        val idx = storedBlock(inflated)
        writeAndAssertCorruption("/t1.sst", idx + storedBlock(zeroBloom) + footer(0, idx.size.toLong(), idx.size.toLong(), 71, magic))
    }

    @Test fun tableIndexWithNegativeCountFails() {
        val negative =
            Buffer()
                .also {
                    it.writeVarint(-1L)
                    it.writeVarint(0)
                }.readByteArray()
        val idx = storedBlock(negative)
        writeAndAssertCorruption("/t2.sst", idx + storedBlock(zeroBloom) + footer(0, idx.size.toLong(), idx.size.toLong(), 71, magic))
    }

    @Test fun tableIndexWithInflatedMaxKeyLengthFails() {
        val inflated =
            Buffer()
                .also {
                    it.writeVarint(0)
                    it.writeVarint(1_000_000)
                }.readByteArray()
        val idx = storedBlock(inflated)
        writeAndAssertCorruption("/t3.sst", idx + storedBlock(zeroBloom) + footer(0, idx.size.toLong(), idx.size.toLong(), 71, magic))
    }

    @Test fun tableFooterOutsideTheFileFails() {
        val table = validTable()
        writeAndAssertCorruption("/t4.sst", table + footer(0, 1_000_000, 1_000, 71, magic))
    }

    @Test fun tableFooterWithBadMagicFails() {
        writeAndAssertCorruption("/t5.sst", storedBlock(noBlocks()) + storedBlock(zeroBloom) + footer(0, 76, 76, 71, magic - 1))
    }

    @Test fun tableWithBadChecksumFails() {
        val table = validTable()
        table[0] = (table[0].toInt() xor 0x55).toByte() // flip one payload byte of the index block
        writeAndAssertCorruption("/t6.sst", table)
    }
}
