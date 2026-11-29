// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap

/** The kind for key type [K]; fails at registration time, not at the first write, for an unsupported type. */
@PublishedApi
internal inline fun <reified K : Any> keyKindOf(): KeyKind =
    when (K::class) {
        Byte::class, Short::class, Int::class, Long::class -> KeyKind.INTEGER

        Float::class, Double::class -> KeyKind.DOUBLE

        Boolean::class -> KeyKind.BOOLEAN

        String::class -> KeyKind.STRING

        ByteArray::class -> KeyKind.BYTES

        else -> throw IllegalArgumentException(
            "Unsupported index key type ${K::class}: use Byte, Short, Int, Long, Float, Double, Boolean, String or ByteArray",
        )
    }

/**
 * Order-preserving, self-delimiting encoding of an index value, so that byte order == value order and a value can be
 * followed by more bytes (the record id) without ambiguity.
 */
internal fun encodeIndexValue(
    v: Any,
    kind: KeyKind,
): ByteArray =
    when (kind) {
        KeyKind.INTEGER -> fixed((v as Number).toLong())
        KeyKind.DOUBLE -> fixed(orderedBits((v as Number).toDouble()))
        KeyKind.BOOLEAN -> byteArrayOf(if (v as Boolean) 1 else 0)
        KeyKind.STRING -> escaped((v as String).encodeToByteArray())
        KeyKind.BYTES -> escaped(v as ByteArray)
    }

/**
 * Big-endian, sign bit flipped, so that byte order is numeric order. Built directly: no Okio Buffer
 * (on Kotlin/Native each one allocates an unpooled 8 KiB segment).
 */
private fun fixed(x: Long): ByteArray {
    val v = x xor Long.MIN_VALUE
    val out = ByteArray(8)
    for (i in 0 until Long.SIZE_BYTES) out[i] = (v ushr (Long.SIZE_BITS - Byte.SIZE_BITS * (i + 1))).toByte()
    return out
}

private fun orderedBits(d: Double): Long {
    // -0.0 compares equal to 0.0 in Kotlin, so it must encode like 0.0 (the raw sign bit would order it
    // above +infinity and hide it from eq(0.0) / gte(0.0)); a NaN never equals anything, so every NaN
    // payload is canonicalized to one shape, which then sorts after the real numbers, in index order.
    val d2 =
        when {
            d == 0.0 -> 0.0

            // catches -0.0 as well: equal in Kotlin, so equal in the index
            d != d -> Double.NaN

            // any NaN bit pattern collapses onto the canonical one
            else -> d
        }
    val bits = d2.toRawBits()
    return if (bits < 0) bits xor Long.MAX_VALUE else bits // negatives: reverse magnitude order
}

/** 0x00 -> 0x00 0xFF, terminated by 0x00 0x00. */
private fun escaped(b: ByteArray): ByteArray = escape(b, terminator = 2)

/** The same escaping into an exactly sized array; the [terminator] trailing zero bytes are simply left as the array's zeros. */
private fun escape(
    b: ByteArray,
    terminator: Int,
): ByteArray {
    var zeros = 0
    for (x in b) if (x.toInt() == 0) zeros++
    val out = ByteArray(b.size + zeros + terminator)
    var p = 0
    for (x in b) {
        out[p++] = x
        if (x.toInt() == 0) out[p++] = 0xFF.toByte()
    }
    return out
}

/** The encoding of a string WITHOUT its terminator: every encoded string starting with [s] begins with these bytes. */
internal fun encodeStringPrefix(s: String): ByteArray = escape(s.encodeToByteArray(), terminator = 0)

/**
 * Splits an ordered index-entry key into (end of the encoded value, start of the record id), so a walk can group
 * entries into runs of equal value — the basis of the run-aware skip — without decoding the value or fetching the
 * record: numbers and booleans have fixed widths, and an escaped value ends at the first 0x00 that is not an
 * escaped zero (a zero of the value shows as 0x00 0xFF) and is followed by its 0x00 0x00 terminator, then the id.
 * [valueStart] is the index prefix length.
 */
internal fun encodedValueParts(
    key: ByteArray,
    valueStart: Int,
    kind: KeyKind,
): Pair<Int, Int> =
    when (kind) {
        KeyKind.INTEGER, KeyKind.DOUBLE -> {
            (valueStart + 8) to (valueStart + 8)
        }

        KeyKind.BOOLEAN -> {
            (valueStart + 1) to (valueStart + 1)
        }

        KeyKind.STRING, KeyKind.BYTES -> {
            // walk the escaped bytes: a plain byte steps over, an escaped zero (0x00 0xFF) jumps both; the run
            // ends at the first 0x00 that is NOT an escaped zero (its follower is 0x00 = the terminator),
            // and the record id starts right after that two-byte terminator
            var i = valueStart
            while (key[i] != 0.toByte() || key[i + 1] != 0.toByte()) i += if (key[i] == 0.toByte()) 2 else 1
            i to (i + 2)
        }
    }
