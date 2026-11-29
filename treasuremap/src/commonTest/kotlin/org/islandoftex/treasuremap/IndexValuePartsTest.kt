// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * The byte arithmetic behind the run-aware skip: where an encoded index value ends and the record id begins,
 * for every kind — built on the encoder itself, so the test cannot drift from the encoding.
 */
class IndexValuePartsTest {
    private val prefix = "ix\u0001age\u0000".encodeToByteArray()

    /** Builds a key of the real shape (prefix + encoded value + id) and asserts the split the walker will see. */
    private fun assertParts(
        value: Any,
        kind: KeyKind,
        valueEnd: Int,
        idStart: Int,
    ) {
        val key = prefix + encodeIndexValue(value, kind) + "zz".encodeToByteArray()
        assertEquals(valueEnd to idStart, encodedValueParts(key, prefix.size, kind))
    }

    @Test fun fixedWidthKindsEndWhereTheIdStarts() {
        assertParts(5, KeyKind.INTEGER, prefix.size + 8, prefix.size + 8)
        assertParts(-3, KeyKind.INTEGER, prefix.size + 8, prefix.size + 8)
        assertParts(true, KeyKind.BOOLEAN, prefix.size + 1, prefix.size + 1)
    }

    @Test fun escapedValuesEndAtTheirTerminator() {
        // "ab" encodes as its bytes followed by the two zero terminator bytes
        assertParts("ab", KeyKind.STRING, prefix.size + 2, prefix.size + 4)
        // an empty string is only its terminator: the value ends where it began
        assertParts("", KeyKind.STRING, prefix.size, prefix.size + 2)
        // a zero INSIDE the value is escaped (0x00 0xFF); only the unescaped terminator ends it
        assertParts("a\u0000b", KeyKind.STRING, prefix.size + 4, prefix.size + 6)
        // a zero as the LAST value byte: the escape (0x00 0xFF) is followed by the terminator
        assertParts("ab\u0000", KeyKind.STRING, prefix.size + 4, prefix.size + 6)
        // ADJACENT zeros in the middle: each gets its own escape
        assertParts("a\u0000\u0000b", KeyKind.STRING, prefix.size + 6, prefix.size + 8)
        // raw BYTES values behave the same
        assertParts(byteArrayOf(0x00), KeyKind.BYTES, prefix.size + 2, prefix.size + 4)
        assertParts(byteArrayOf(0x01, 0x00, 0x02), KeyKind.BYTES, prefix.size + 4, prefix.size + 6)
    }

    @Test fun anUnsupportedKeyTypeFailsAtRegistrationTime() {
        assertFailsWith<IllegalArgumentException> { keyKindOf<List<Int>>() }
    }
}
