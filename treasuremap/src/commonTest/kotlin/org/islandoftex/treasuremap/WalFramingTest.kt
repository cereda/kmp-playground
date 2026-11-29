// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap

import org.islandoftex.treasuremap.internal.Records
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

/** The write-ahead log record is now built in one pass; it must stay byte for byte what the framing code always produced. */
class WalFramingTest {
    private fun randomBatch(
        rnd: Random,
        ops: Int,
    ): WriteBatch {
        val b = WriteBatch()
        repeat(ops) {
            val key = rnd.nextBytes(rnd.nextInt(0, if (rnd.nextInt(10) == 0) 400 else 20)) // 400 forces two-byte varints
            if (rnd.nextInt(4) == 0) b.delete(key) else b.put(key, rnd.nextBytes(rnd.nextInt(0, if (rnd.nextInt(10) == 0) 3000 else 60)))
        }
        return b
    }

    @Test fun theOnePassEncoderProducesExactlyTheOldFramedBytes() {
        val rnd = Random(5)
        repeat(300) {
            val batch = randomBatch(rnd, rnd.nextInt(1, 40))
            assertContentEquals(Records.frame(batch.encode()), batch.encodeFramed(), "batch $it")
        }
    }

    @Test fun aBatchWithManyOperationsNeedsAMultiByteCountAndStillMatches() {
        val batch = randomBatch(Random(9), 20_000) // the operation count is a two-byte varint
        assertContentEquals(Records.frame(batch.encode()), batch.encodeFramed())
    }

    @Test fun framedRecordsParseBackToTheSameOperations() {
        val rnd = Random(6)
        val batch = randomBatch(rnd, 50)
        val log = batch.encodeFramed() + batch.encodeFramed() // two records back to back, as in a log
        val parsed = ArrayList<ByteArray>()
        Records.parse(log) { parsed.add(it) }
        assertEquals(2, parsed.size)
        for (payload in parsed) {
            val seen = ArrayList<Pair<ByteArray, ByteArray?>>()
            WriteBatch.forEachOp(payload) { k, v -> seen.add(k to v) }
            assertEquals(batch.ops.size, seen.size)
            for ((i, op) in batch.ops.withIndex()) {
                assertContentEquals(op.key, seen[i].first)
                assertContentEquals(op.value, seen[i].second)
            }
        }
    }
}
