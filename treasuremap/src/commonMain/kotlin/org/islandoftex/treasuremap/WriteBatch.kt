// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap

import okio.Buffer
import org.islandoftex.treasuremap.internal.ByteReader
import org.islandoftex.treasuremap.internal.Crc32c
import org.islandoftex.treasuremap.internal.writeVarint

/**
 * An atomic group of puts and deletes. Either all of it is visible (to readers, and after a crash) or none of it.
 * Apply it with [TreasureMapDb.write]. Do not mutate arrays after passing them in.
 *
 * ```
 * db.write(WriteBatch().put(k1, v1).put(k2, v2).delete(k3))
 * ```
 */
public class WriteBatch {
    internal class Op(
        val key: ByteArray,
        val value: ByteArray?,
    )

    internal val ops = ArrayList<Op>()

    /** Number of operations added so far. */
    public val size: Int get() = ops.size

    /** Adds "store [value] under [key]" and returns this batch for chaining. */
    public fun put(
        key: ByteArray,
        value: ByteArray,
    ): WriteBatch {
        ops.add(Op(key, value))
        return this
    }

    /** Adds "remove [key]" and returns this batch for chaining. */
    public fun delete(key: ByteArray): WriteBatch {
        ops.add(Op(key, null))
        return this
    }

    internal fun encode(): ByteArray {
        val b = Buffer()
        b.writeVarint(ops.size.toLong())
        for (op in ops) {
            val v = op.value
            b.writeByte(if (v == null) 1 else 0)
            b.writeVarint(op.key.size.toLong())
            b.write(op.key)
            if (v != null) {
                b.writeVarint(v.size.toLong())
                b.write(v)
            }
        }
        return b.readByteArray()
    }

    /**
     * The write-ahead-log record for this batch, `[crc32c:4][length:4][payload]`, built in one pass into one array. It is
     * byte for byte what `Records.frame(encode())` returns, without the intermediate buffers and copies.
     */
    internal fun encodeFramed(): ByteArray {
        var payloadLen = varintSize(ops.size)
        for (op in ops) {
            val v = op.value
            payloadLen += 1 + varintSize(op.key.size) + op.key.size
            if (v != null) payloadLen += varintSize(v.size) + v.size
        }
        val out = ByteArray(8 + payloadLen)
        var p = 8
        p = putVarint(out, p, ops.size)
        for (op in ops) {
            val v = op.value
            out[p++] = if (v == null) 1 else 0
            p = putVarint(out, p, op.key.size)
            op.key.copyInto(out, p)
            p += op.key.size
            if (v != null) {
                p = putVarint(out, p, v.size)
                v.copyInto(out, p)
                p += v.size
            }
        }
        val crc = Crc32c.compute(out, 8, payloadLen)
        out[0] = (crc ushr 24).toByte()
        out[1] = (crc ushr 16).toByte()
        out[2] = (crc ushr 8).toByte()
        out[3] = crc.toByte()
        out[4] = (payloadLen ushr 24).toByte()
        out[5] = (payloadLen ushr 16).toByte()
        out[6] = (payloadLen ushr 8).toByte()
        out[7] = payloadLen.toByte()
        return out
    }

    private fun varintSize(v: Int): Int {
        var n = 1
        var x = v ushr 7
        while (x != 0) {
            n++
            x = x ushr 7
        }
        return n
    }

    private fun putVarint(
        out: ByteArray,
        pos: Int,
        v: Int,
    ): Int {
        var p = pos
        var x = v
        while ((x and 0x7F.inv()) != 0) {
            out[p++] = ((x and 0x7F) or 0x80).toByte()
            x = x ushr 7
        }
        out[p++] = x.toByte()
        return p
    }

    internal companion object {
        fun forEachOp(
            payload: ByteArray,
            f: (ByteArray, ByteArray?) -> Unit,
        ) {
            val r = ByteReader(payload)
            // One op is at least a type byte and a key-size varint; the count is checked against the bytes
            // that are actually there, so a crafted record fails loudly instead of driving the loop.
            val n = r.declaredCount(2)
            repeat(n) {
                val type = r.byte()
                val key = r.bytes(r.varint().toInt())
                if (type == 1) f(key, null) else f(key, r.bytes(r.varint().toInt()))
            }
        }
    }
}
