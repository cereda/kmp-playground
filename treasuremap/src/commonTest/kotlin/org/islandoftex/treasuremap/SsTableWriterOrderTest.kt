// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap

import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import org.islandoftex.treasuremap.internal.SsTableWriter
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The table writer checks the key order and computes the shared prefix in one pass; the check must stay exact. */
class SsTableWriterOrderTest {
    private val fs = FakeFileSystem().also { it.createDirectories("/w".toPath()) }

    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    /** True if the writer accepts these keys in this order. */
    private fun accepts(vararg keys: ByteArray): Boolean {
        val w = SsTableWriter(fs, "/w/t.sst".toPath(), 512, 10, true, 16)
        return try {
            for (k in keys) w.add(k, byteArrayOf(1))
            true
        } catch (e: IllegalArgumentException) {
            false
        } finally {
            w.abort()
        }
    }

    @Test fun acceptsStrictlyAscendingKeysIncludingPrefixes() {
        assertTrue(accepts("a".encodeToByteArray(), "ab".encodeToByteArray(), "abc".encodeToByteArray(), "b".encodeToByteArray()))
        assertTrue(accepts(bytes(), bytes(0), bytes(0, 0), bytes(1))) // the empty key sorts first
        assertTrue(accepts(bytes(0x7F), bytes(0x80), bytes(0xFF))) // unsigned byte order
    }

    @Test fun rejectsEqualDescendingAndPrefixReversedKeys() {
        assertFalse(accepts("a".encodeToByteArray(), "a".encodeToByteArray()), "equal keys")
        assertFalse(accepts("b".encodeToByteArray(), "a".encodeToByteArray()), "descending")
        assertFalse(accepts("ab".encodeToByteArray(), "a".encodeToByteArray()), "a key after one that extends it")
        assertFalse(accepts(bytes(0x80), bytes(0x7F)), "unsigned order: 0x80 is larger than 0x7F")
        assertFalse(accepts(bytes(1, 2, 3), bytes(1, 2, 3)), "equal multi-byte keys")
        assertFalse(accepts(bytes(1, 2, 3), bytes(1, 2)), "a key that is a prefix of the previous one")
    }

    @Test fun aRandomSortedSequenceIsAcceptedAndOneSwappedPairIsNot() {
        val rnd = kotlin.random.Random(8)
        val keys =
            (0 until 400)
                .map {
                    "user:" + rnd.nextInt(100_000).toString().padStart(8, '0')
                }.distinct()
                .sorted()
                .map { it.encodeToByteArray() }
        assertTrue(accepts(*keys.toTypedArray()))
        for (i in listOf(1, 57, keys.size - 1)) {
            val swapped =
                keys.toMutableList().also {
                    val t = it[i]
                    it[i] = it[i - 1]
                    it[i - 1] = t
                }
            assertFalse(accepts(*swapped.toTypedArray()), "swap at $i")
        }
    }
}
