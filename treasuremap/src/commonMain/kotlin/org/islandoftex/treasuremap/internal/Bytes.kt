// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap.internal

import okio.BufferedSink
import okio.FileHandle
import okio.FileSystem
import okio.Path
import org.islandoftex.treasuremap.TreasureMapCorruptionException

internal val EMPTY_BYTES = ByteArray(0)

/** Unsigned lexicographic comparison (same order as UTF-8 code point order for strings). */
internal fun compareBytes(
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

/** Like [compareBytes] but only the first [aLen] bytes of [a] count (lets callers reuse one buffer). */
internal fun compareBytes(
    a: ByteArray,
    aLen: Int,
    b: ByteArray,
): Int {
    val n = minOf(aLen, b.size)
    for (i in 0 until n) {
        val d = (a[i].toInt() and 0xFF) - (b[i].toInt() and 0xFF)
        if (d != 0) return d
    }
    return aLen - b.size
}

/** Smallest key greater than every key starting with [prefix]; null if no such key exists. */
internal fun prefixEnd(prefix: ByteArray): ByteArray? {
    var i = prefix.size - 1
    while (i >= 0 && prefix[i] == 0xFF.toByte()) i--
    if (i < 0) return null
    val out = prefix.copyOf(i + 1)
    out[i] = (out[i] + 1).toByte()
    return out
}

/** A wall-clock millisecond count as 8 big-endian bytes (the per-record ttl metadata's payload). */
internal fun longToBytes(v: Long): ByteArray = ByteArray(8) { i -> (v ushr ((7 - i) * 8)).toByte() }

/** The inverse of [longToBytes]. */
internal fun bytesToLong(b: ByteArray): Long {
    var v = 0L
    for (i in 0 until 8) v = (v shl 8) or (b[i].toLong() and 0xFF)
    return v
}

internal fun BufferedSink.writeVarint(value: Long): BufferedSink {
    var v = value
    while ((v and 0x7FL.inv()) != 0L) {
        writeByte(((v and 0x7FL) or 0x80L).toInt())
        v = v ushr 7
    }
    writeByte(v.toInt())
    return this
}

internal class ByteReader(
    val buf: ByteArray,
    var pos: Int = 0,
    val limit: Int = buf.size,
) {
    val hasMore: Boolean get() = pos < limit

    private fun fail(): Nothing = throw TreasureMapCorruptionException("truncated or malformed data")

    fun byte(): Int {
        if (pos >= limit) fail()
        return buf[pos++].toInt() and 0xFF
    }

    fun varint(): Long {
        var shift = 0
        var result = 0L
        while (true) {
            val b = byte()
            result = result or ((b and 0x7F).toLong() shl shift)
            if ((b and 0x80) == 0) return result
            shift += 7
            if (shift > 63) fail()
        }
    }

    /**
     * A declared list or block count (a varint), validated BEFORE anything is allocated: it must fit in the
     * remaining bytes, where each claimed element needs at least [each] of them. Checksums make such a record
     * rare, but a crafted-but-valid one must raise corruption, not a huge allocation.
     */
    fun declaredCount(each: Int = 1): Int {
        val n = varint()
        if (n < 0 || n > (limit - pos) / each) fail()
        return n.toInt()
    }

    fun bytes(n: Int): ByteArray {
        if (n < 0 || n > limit - pos) fail()
        val r = buf.copyOfRange(pos, pos + n)
        pos += n
        return r
    }

    fun copyTo(
        dest: ByteArray,
        destOff: Int,
        n: Int,
    ) {
        if (n < 0 || n > limit - pos) fail()
        buf.copyInto(dest, destOff, pos, pos + n)
        pos += n
    }

    fun skip(n: Int) {
        if (n < 0 || n > limit - pos) fail()
        pos += n
    }

    fun int(): Int = (byte() shl 24) or (byte() shl 16) or (byte() shl 8) or byte()

    fun long(): Long = (int().toLong() shl 32) or (int().toLong() and 0xFFFFFFFFL)
}

internal fun FileHandle.readFully(
    offset: Long,
    size: Int,
): ByteArray {
    val out = ByteArray(size)
    var done = 0
    while (done < size) {
        val n = read(offset + done, out, done, size - done)
        if (n <= 0) throw TreasureMapCorruptionException("unexpected end of file")
        done += n
    }
    return out
}

/**
 * Runs [block] and drops any failure. For cleanup on paths where the original error (or nothing at all) matters more than
 * a failing close.
 */
internal inline fun ignoringErrors(block: () -> Unit) {
    try {
        block()
    } catch (ignored: Throwable) {
        // best effort
    }
}

internal inline fun <T> FileHandle.useHandle(block: (FileHandle) -> T): T {
    try {
        return block(this)
    } finally {
        close()
    }
}

/** Forces file contents to stable storage (Okio's FileHandle.flush maps to fsync on JVM/native). */
internal fun syncFile(
    fs: FileSystem,
    path: Path,
) {
    fs.openReadWrite(path).useHandle { it.flush() }
}

/** CRC-32C (Castagnoli), slicing-by-8: identical results to the bytewise algorithm, several times faster. */
internal object Crc32c {
    private const val TABLE_SIZE = 256
    private val POLY = 0x82F63B78UL.toInt()
    private val tables = Array(8) { IntArray(TABLE_SIZE) }

    init {
        for (n in 0 until TABLE_SIZE) {
            var c = n
            repeat(8) { c = if ((c and 1) != 0) (c ushr 1) xor POLY else c ushr 1 }
            tables[0][n] = c
        }
        for (n in 0 until TABLE_SIZE) {
            var c = tables[0][n]
            for (k in 1 until 8) {
                c = tables[0][c and 0xFF] xor (c ushr 8)
                tables[k][n] = c
            }
        }
    }

    fun compute(
        b: ByteArray,
        off: Int = 0,
        len: Int = b.size - off,
    ): Int {
        val t0 = tables[0]
        val t1 = tables[1]
        val t2 = tables[2]
        val t3 = tables[3]
        val t4 = tables[4]
        val t5 = tables[5]
        val t6 = tables[6]
        val t7 = tables[7]
        var c = -1
        var i = off
        val end = off + len
        while (end - i >= 8) {
            val lo =
                (
                    (b[i].toInt() and 0xFF) or ((b[i + 1].toInt() and 0xFF) shl 8) or
                        ((b[i + 2].toInt() and 0xFF) shl 16) or ((b[i + 3].toInt() and 0xFF) shl 24)
                ) xor c
            val hi =
                (b[i + 4].toInt() and 0xFF) or ((b[i + 5].toInt() and 0xFF) shl 8) or
                    ((b[i + 6].toInt() and 0xFF) shl 16) or ((b[i + 7].toInt() and 0xFF) shl 24)
            c = t7[lo and 0xFF] xor t6[(lo ushr 8) and 0xFF] xor t5[(lo ushr 16) and 0xFF] xor t4[lo ushr 24] xor
                t3[hi and 0xFF] xor t2[(hi ushr 8) and 0xFF] xor t1[(hi ushr 16) and 0xFF] xor t0[hi ushr 24]
            i += 8
        }
        while (i < end) {
            c = t0[(c xor b[i].toInt()) and 0xFF] xor (c ushr 8)
            i++
        }
        return c.inv()
    }
}

internal fun commonPrefix(
    a: ByteArray,
    b: ByteArray,
): Int {
    val n = minOf(a.size, b.size)
    var i = 0
    while (i < n && a[i] == b[i]) i++
    return i
}
