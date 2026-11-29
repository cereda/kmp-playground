// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap.internal

import okio.Buffer

/** Framing shared by the WAL and the manifest: `[crc32c:4][len:4][payload]`. */
internal object Records {
    fun frame(payload: ByteArray): ByteArray =
        Buffer()
            .writeInt(Crc32c.compute(payload))
            .writeInt(payload.size)
            .write(payload)
            .readByteArray()

    /** Calls [apply] for each intact record; stops silently at the first torn or corrupt one. */
    fun parse(
        bytes: ByteArray,
        apply: (ByteArray) -> Unit,
    ) {
        var pos = 0
        while (pos + 8 <= bytes.size) {
            val r = ByteReader(bytes, pos)
            val crc = r.int()
            val len = r.int()
            // len == 0 is never written (payloads are never empty), and an all-zero tail (the usual shape of a
            // crash on a pre-extended file) has crc == 0 == crc32c(empty), so it must not be accepted as a record.
            if (len <= 0 || pos + 8L + len > bytes.size) return
            val start = pos + 8
            if (Crc32c.compute(bytes, start, len) != crc) return
            apply(bytes.copyOfRange(start, start + len))
            pos = start + len
        }
    }
}
