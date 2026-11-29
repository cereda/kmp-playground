// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap

import okio.Buffer
import org.islandoftex.treasuremap.internal.compareBytes
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertTrue

/**
 * Index values are now encoded straight into byte arrays instead of through Okio buffers (which allocate an unpooled 8 KiB
 * segment each on Kotlin/Native). The bytes are part of the on-disk format, so they must be exactly what the buffer-based code
 * produced; the reference implementations below are that old code.
 */
class IndexCodecEncodingTest {
    private fun referenceFixed(x: Long) = Buffer().writeLong(x xor Long.MIN_VALUE).readByteArray()

    private fun referenceEscapedBody(b: ByteArray): Buffer {
        val out = Buffer()
        for (x in b) {
            out.writeByte(x.toInt())
            if (x.toInt() == 0) out.writeByte(0xFF)
        }
        return out
    }

    private fun referenceEscaped(b: ByteArray): ByteArray {
        val out = referenceEscapedBody(b)
        out.writeByte(0)
        out.writeByte(0)
        return out.readByteArray()
    }

    private fun referenceOrderedBits(d: Double): Long {
        val d2 =
            when {
                d == 0.0 -> 0.0

                // -0.0 must encode like 0.0: equal in Kotlin, so equal in the index
                d != d -> Double.NaN

                // every NaN payload collapses onto the canonical one
                else -> d
            }
        val bits = d2.toRawBits()
        return if (bits < 0) bits xor Long.MAX_VALUE else bits
    }

    private val interestingLongs =
        longArrayOf(0, 1, -1, 127, 128, -128, 255, 256, Int.MAX_VALUE.toLong(), Int.MIN_VALUE.toLong(), Long.MAX_VALUE, Long.MIN_VALUE)

    @Test fun integersEncodeToTheSameBytes() {
        val rnd = Random(1)
        for (v in interestingLongs) assertContentEquals(referenceFixed(v), encodeIndexValue(v, KeyKind.INTEGER), "value $v")
        repeat(2_000) {
            val v = rnd.nextLong()
            assertContentEquals(referenceFixed(v), encodeIndexValue(v, KeyKind.INTEGER))
            assertContentEquals(referenceFixed(v.toInt().toLong()), encodeIndexValue(v.toInt(), KeyKind.INTEGER)) // an Int, widened exactly
        }
    }

    @Test fun doublesEncodeToTheSameBytes() {
        val rnd = Random(2)
        val specials =
            doubleArrayOf(
                0.0,
                -0.0,
                1.0,
                -1.0,
                0.5,
                -0.5,
                Double.MAX_VALUE,
                -Double.MAX_VALUE,
                Double.MIN_VALUE,
                Double.POSITIVE_INFINITY,
                Double.NEGATIVE_INFINITY,
            )
        for (d in specials) assertContentEquals(referenceFixed(referenceOrderedBits(d)), encodeIndexValue(d, KeyKind.DOUBLE), "value $d")
        repeat(2_000) {
            val d = (rnd.nextDouble() - 0.5) * 1e6
            assertContentEquals(referenceFixed(referenceOrderedBits(d)), encodeIndexValue(d, KeyKind.DOUBLE))
        }
    }

    @Test fun doublesThatCompareEqualEncodeToTheSameBytes() {
        // -0.0 == 0.0 in Kotlin, so the index must not be able to tell them apart either (the raw sign
        // bit used to order -0.0 above +infinity, hiding it from eq(0.0) and gte(0.0)); every NaN bit
        // pattern collapses onto one encoding, so at least they agree with each other.
        assertContentEquals(encodeIndexValue(0.0, KeyKind.DOUBLE), encodeIndexValue(-0.0, KeyKind.DOUBLE))
        for (nan in listOf(Double.NaN, -Double.NaN, Double.fromBits(0x7FF8000000000001L), Double.fromBits(-1L))) {
            assertContentEquals(encodeIndexValue(Double.NaN, KeyKind.DOUBLE), encodeIndexValue(nan, KeyKind.DOUBLE))
        }
        // ... and the canonical NaN sorts after +infinity, not between real numbers
        assertTrue(
            compareBytes(encodeIndexValue(Double.POSITIVE_INFINITY, KeyKind.DOUBLE), encodeIndexValue(Double.NaN, KeyKind.DOUBLE)) < 0,
            "NaN must sort after +infinity",
        )
    }

    @Test fun stringsAndBytesWithZeroBytesEncodeToTheSameBytes() {
        val rnd = Random(3)
        assertContentEquals(referenceEscaped(ByteArray(0)), encodeIndexValue(ByteArray(0), KeyKind.BYTES))
        assertContentEquals(referenceEscaped(ByteArray(5)), encodeIndexValue(ByteArray(5), KeyKind.BYTES)) // all zeros
        repeat(2_000) {
            // few distinct byte values, so zero bytes are common
            val b = ByteArray(rnd.nextInt(0, 30)) { listOf<Byte>(0, 1, 0x7F, 0xFF.toByte())[rnd.nextInt(4)] }
            assertContentEquals(referenceEscaped(b), encodeIndexValue(b, KeyKind.BYTES))
        }
        for (s in listOf("", "a", "ada", "héllo wörld", "日本語", "with\u0000nul", "\u0000\u0000")) {
            assertContentEquals(referenceEscaped(s.encodeToByteArray()), encodeIndexValue(s, KeyKind.STRING), "string \"$s\"")
        }
    }

    @Test fun theStringPrefixEncodingHasNoTerminator() {
        for (s in listOf("", "a", "ada", "wi\u0000th", "日本")) {
            assertContentEquals(referenceEscapedBody(s.encodeToByteArray()).readByteArray(), encodeStringPrefix(s), "prefix of \"$s\"")
        }
    }

    @Test fun booleansStillEncodeAsOneByte() {
        assertContentEquals(byteArrayOf(1), encodeIndexValue(true, KeyKind.BOOLEAN))
        assertContentEquals(byteArrayOf(0), encodeIndexValue(false, KeyKind.BOOLEAN))
    }

    @Test fun encodedOrderStillEqualsValueOrder() {
        val rnd = Random(4)
        val longs = List(500) { rnd.nextLong() } + interestingLongs.toList()
        val sortedByValue = longs.sorted()
        val sortedByBytes =
            longs.sortedWith {
                a,
                b,
                ->
                compareUnsigned(encodeIndexValue(a, KeyKind.INTEGER), encodeIndexValue(b, KeyKind.INTEGER))
            }
        assertTrue(sortedByValue == sortedByBytes, "integer order")
        val doubles =
            List(500) { (rnd.nextDouble() - 0.5) * 1e9 } + listOf(0.0, -1.5, 1.5, Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY)
        val dByValue = doubles.sorted()
        val dByBytes =
            doubles.sortedWith {
                a,
                b,
                ->
                compareUnsigned(encodeIndexValue(a, KeyKind.DOUBLE), encodeIndexValue(b, KeyKind.DOUBLE))
            }
        assertTrue(dByValue == dByBytes, "double order")
        val strings = listOf("", "a", "a\u0000", "a\u0000b", "ab", "b", "ada", "adam", "héllo")
        val sByValue = strings.sortedWith { a, b -> compareUnsigned(a.encodeToByteArray(), b.encodeToByteArray()) }
        val sByBytes =
            strings.sortedWith {
                a,
                b,
                ->
                compareUnsigned(encodeIndexValue(a, KeyKind.STRING), encodeIndexValue(b, KeyKind.STRING))
            }
        assertTrue(sByValue == sByBytes, "string order: a value may be followed by an id without changing the order")
    }

    private fun compareUnsigned(
        a: ByteArray,
        b: ByteArray,
    ): Int {
        val n = minOf(a.size, b.size)
        for (i in 0 until n) {
            val d = (a[i].toInt() and 0xFF) - (b[i].toInt() and 0xFF)
            if (d != 0) return d
        }
        return a.size - b.size
    }
}
