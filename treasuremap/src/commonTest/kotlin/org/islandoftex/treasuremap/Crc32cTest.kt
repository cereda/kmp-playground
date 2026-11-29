// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap

import org.islandoftex.treasuremap.internal.Crc32c
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The CRC-32C that guards every block and log frame: the standard check value, and agreement with an independent
 * reference implementation for all lengths and unaligned offsets.
 */
class Crc32cTest {
    /** The textbook bytewise CRC-32C, written independently of the production slicing-by-8 code. */
    private fun reference(
        b: ByteArray,
        off: Int,
        len: Int,
    ): Int {
        var c = -1
        for (i in off until off + len) {
            c = c xor (b[i].toInt() and 0xFF)
            repeat(8) { c = if ((c and 1) != 0) (c ushr 1) xor 0x82F63B78UL.toInt() else c ushr 1 }
        }
        return c.inv()
    }

    @Test fun standardCheckValue() {
        // The published CRC-32C check value for the ASCII string "123456789".
        assertEquals(0xE3069283UL.toInt(), Crc32c.compute("123456789".encodeToByteArray()))
    }

    @Test fun matchesTheReferenceForAllLengthsAndOffsets() {
        val rnd = Random(11)
        val data = rnd.nextBytes(600)
        for (len in 0..200) {
            for (off in 0..9) {
                assertEquals(reference(data, off, len), Crc32c.compute(data, off, len), "len=$len off=$off")
            }
        }
        repeat(50) {
            val big = rnd.nextBytes(rnd.nextInt(1000, 9000))
            assertEquals(reference(big, 0, big.size), Crc32c.compute(big), "big block of ${big.size} bytes")
        }
    }
}
