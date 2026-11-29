// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap

/**
 * How the values of one index are encoded. Decided ONCE, from the index's declared key type, and never inferred from
 * a value: on Kotlin/JS every number is a JS number, so `3.0 is Int` is true there and a runtime type check would
 * encode some doubles as integers.
 */
@PublishedApi
internal enum class KeyKind {
    /** Byte, Short, Int, Long: all share one encoding, so ranges may mix them. */
    INTEGER,

    /** Float, Double (a Float is widened exactly). */
    DOUBLE,

    BOOLEAN,
    STRING,
    BYTES,
}
