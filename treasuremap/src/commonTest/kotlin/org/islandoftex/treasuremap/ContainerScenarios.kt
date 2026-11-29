// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import kotlin.random.Random
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The container scenarios, written against any host [FileSystem], so the same checks run on the in-memory fake
 * (all platforms) and on a real disk (JVM). If only the fake fails, the problem is the fake, not the container.
 */
internal object ContainerScenarios {
    private fun firstDifference(
        expected: ByteArray,
        actual: ByteArray,
    ): String {
        val differingAt = if (expected.size == actual.size) expected.indices.firstOrNull { expected[it] != actual[it] } else null
        return when {
            expected.size != actual.size -> "expected ${expected.size} bytes but read ${actual.size}"
            differingAt != null -> "first difference at offset $differingAt of ${expected.size}"
            else -> "identical"
        }
    }

    fun verify(
        c: TreasureMapFileSystem,
        model: Map<String, ByteArray>,
    ) {
        c.checkInvariants()
        for ((name, data) in model) {
            val actual = c.read(name.toPath()) { readByteArray() }
            assertTrue(data.contentEquals(actual), "content of $name: ${firstDifference(data, actual)}")
            assertEquals(data.size.toLong(), c.metadata(name.toPath()).size, "size of $name")
        }
        assertEquals(model.keys.sorted(), c.list("/".toPath()).map { it.toString() }.sorted(), "directory listing")
    }

    fun randomOperations(
        host: FileSystem,
        file: Path,
    ) {
        var c = TreasureMapFileSystem.open(host, file)
        val model = HashMap<String, ByteArray>()
        val rnd = Random(1)
        repeat(3000) {
            val name = "/f${rnd.nextInt(12)}"
            when (rnd.nextInt(7)) {
                0, 1, 2 -> { // (re)write through a sink, like an SSTable
                    val data = rnd.nextBytes(rnd.nextInt(0, 20_000))
                    c.write(name.toPath()) { write(data) }
                    model[name] = data
                }

                3 -> { // append through a read-write handle, like the WAL
                    val old = model[name]
                    if (old != null) {
                        val extra = rnd.nextBytes(rnd.nextInt(1, 3000))
                        val h = c.openReadWrite(name.toPath())
                        h.write(old.size.toLong(), extra, 0, extra.size)
                        h.close()
                        model[name] = old + extra
                    }
                }

                4 -> {
                    c.delete(name.toPath())
                    model.remove(name)
                }

                5 -> { // atomic replace via rename
                    val data = rnd.nextBytes(rnd.nextInt(0, 5000))
                    c.write("$name.tmp".toPath()) { write(data) }
                    c.atomicMove("$name.tmp".toPath(), name.toPath())
                    model[name] = data
                }

                else -> {
                    model[name]?.let { assertContentEquals(it, c.read(name.toPath()) { readByteArray() }) }
                }
            }
        }
        verify(c, model)
        c.shutdown()
        c = TreasureMapFileSystem.open(host, file) // everything survives a reopen
        verify(c, model)
        c.shutdown()
    }

    suspend fun concurrentWriters(
        host: FileSystem,
        file: Path,
    ) {
        val c = TreasureMapFileSystem.open(host, file)
        val results =
            withContext(Dispatchers.Default) {
                (0 until 6)
                    .map { w ->
                        async {
                            val rnd = Random(w)
                            val name = "/w$w"
                            var data = ByteArray(0)
                            val h = c.openReadWrite(name.toPath())
                            repeat(300) {
                                val chunk = rnd.nextBytes(rnd.nextInt(1, 800))
                                h.write(data.size.toLong(), chunk, 0, chunk.size) // publishes the size each time
                                data += chunk
                            }
                            h.close()
                            val big = rnd.nextBytes(100_000) // and a sink-written file next to it
                            c.write("/s$w".toPath()) { write(big) }
                            listOf(name to data, "/s$w" to big)
                        }
                    }.awaitAll()
                    .flatten()
            }
        val expected = HashMap<String, ByteArray>()
        for ((n, d) in results) expected[n] = d
        verify(c, expected)
        c.shutdown()
        val again = TreasureMapFileSystem.open(host, file)
        verify(again, expected)
        again.shutdown()
    }

    /**
     * Repeats the concurrent scenario on fresh containers. The race this guards against (two handles allocating
     * the same space) only shows up occasionally, so one run proves little: many runs do.
     */
    suspend fun stress(
        host: FileSystem,
        dir: Path,
        rounds: Int = 25,
    ) {
        host.createDirectories(dir)
        repeat(rounds) { round -> concurrentWriters(host, dir / "stress-$round.tmap") }
    }
}
