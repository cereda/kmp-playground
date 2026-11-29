// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap

import org.islandoftex.treasuremap.internal.Lz4
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertTrue

/**
 * The table writer reuses one compressor (and one hash table) for every block of a table. That is only safe if a block
 * compresses to exactly the same bytes no matter which blocks came before it, so these tests push many different blocks
 * through ONE compressor and compare with a brand-new one each time.
 */
class Lz4CompressorTest {
    private fun block(
        kind: Int,
        size: Int,
        rnd: Random,
    ): ByteArray =
        when (kind % 3) {
            0 -> rnd.nextBytes(size)

            // incompressible
            1 -> ByteArray(size) { i -> "id=${i / 7};name=user;city=c;".let { it[i % it.length].code.toByte() } }

            // repetitive text
            else -> ByteArray(size) { i -> if (rnd.nextInt(4) == 0) rnd.nextInt(256).toByte() else ('a'.code + i % 5).toByte() } // mixed
        }

    @Test fun aReusedCompressorGivesTheSameBytesAsAFreshOne() {
        val rnd = Random(11)
        val reused = Lz4.Compressor()
        val sizes = intArrayOf(4096, 1, 13, 64, 300, 4100, 20_000, 4096, 5000)
        repeat(900) { round ->
            val n = sizes[round % sizes.size] + if (round % 7 == 0) rnd.nextInt(200) else 0
            val src = block(round, n, rnd)
            val expected = Lz4.compress(src)
            val dst = ByteArray(Lz4.maxCompressedSize(n) + 8)
            val written = reused.compress(src, n, dst, 3) // an offset, as the table writer uses after its length header
            assertContentEquals(expected, dst.copyOfRange(3, 3 + written), "round $round, $n bytes")
            assertContentEquals(src, Lz4.decompress(dst, 3, written, n), "round $round does not round-trip")
        }
    }

    @Test fun compressesOnlyTheRequestedPrefixOfTheSourceArray() {
        val rnd = Random(3)
        val src = block(1, 8000, rnd)
        val n = 4000
        val dst = ByteArray(Lz4.maxCompressedSize(n))
        val written = Lz4.Compressor().compress(src, n, dst, 0)
        assertContentEquals(src.copyOf(n), Lz4.decompress(dst, 0, written, n))
    }

    @Test fun stillCompressesTextWell() {
        val text = "id=1;name=user1;city=city1;status=idle;score=1;tags=a,b,c;".repeat(200).encodeToByteArray()
        val dst = ByteArray(Lz4.maxCompressedSize(text.size))
        assertTrue(Lz4.Compressor().compress(text, text.size, dst, 0) < text.size / 4)
    }
}
