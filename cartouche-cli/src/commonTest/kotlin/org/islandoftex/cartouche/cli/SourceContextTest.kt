// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cli

import org.islandoftex.cartouche.SourceLocation
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SourceContextTest {
    @Test
    fun `context returns two lines before and three after with truncation flags`() {
        val fileSystem = FakeSourceFileSystem(mapOf("/tex/file.tex" to lines(1..10)))
        val reader = CachedSourceContextReader(fileSystem)

        val context = reader.context(SourceLocation("/tex/file.tex", 5), "line 5")

        assertNotNull(context)
        assertEquals(
            listOf(
                SourceContextLine(3, "line 3"),
                SourceContextLine(4, "line 4"),
            ),
            context.before,
        )
        assertEquals(
            listOf(
                SourceContextLine(6, "line 6"),
                SourceContextLine(7, "line 7"),
                SourceContextLine(8, "line 8"),
            ),
            context.after,
        )
        assertTrue(context.ellipsisBefore)
        assertTrue(context.ellipsisAfter)
    }

    @Test
    fun `context handles excerpt boundaries and multiline excerpts`() {
        val fileSystem = FakeSourceFileSystem(mapOf("/tex/file.tex" to lines(1..4)))
        val reader = CachedSourceContextReader(fileSystem)

        val nearStart = reader.context(SourceLocation("/tex/file.tex", 1), "line 1")
        assertNotNull(nearStart)
        assertTrue(nearStart.before.isEmpty())
        assertEquals(listOf(2, 3, 4), nearStart.after.map { it.number })
        assertFalse(nearStart.ellipsisBefore)
        assertFalse(nearStart.ellipsisAfter)

        val multiline =
            reader.context(
                SourceLocation("/tex/file.tex", 2),
                "line 2  \nline 3",
            )
        assertNotNull(multiline)
        assertEquals(listOf(SourceContextLine(1, "line 1")), multiline.before)
        assertEquals(listOf(SourceContextLine(4, "line 4")), multiline.after)
    }

    @Test
    fun `context caches file reads and evicts the oldest cached file`() {
        val fileSystem =
            FakeSourceFileSystem(
                mapOf(
                    "/tex/a.tex" to lines(1..5),
                    "/tex/b.tex" to lines(1..5),
                    "/tex/c.tex" to lines(1..5),
                ),
            )
        val reader = CachedSourceContextReader(fileSystem, maxCachedFiles = 2)

        assertNotNull(reader.context(SourceLocation("/tex/a.tex", 3), "line 3"))
        assertNotNull(reader.context(SourceLocation("/tex/a.tex", 3), "line 3"))
        assertEquals(1, fileSystem.reads["/tex/a.tex"])

        assertNotNull(reader.context(SourceLocation("/tex/b.tex", 3), "line 3"))
        assertNotNull(reader.context(SourceLocation("/tex/c.tex", 3), "line 3"))
        assertNotNull(reader.context(SourceLocation("/tex/a.tex", 3), "line 3"))
        assertEquals(2, fileSystem.reads["/tex/a.tex"])

        assertNull(reader.context(SourceLocation("/tex/missing.tex", 3), "line 3"))
        assertNull(reader.context(SourceLocation("/tex/missing.tex", 3), "line 3"))
        assertEquals(1, fileSystem.reads["/tex/missing.tex"])
    }

    @Test
    fun `context skips unavailable oversized and mismatched sources`() {
        val fileSystem =
            FakeSourceFileSystem(
                mapOf(
                    "/tex/file.tex" to lines(1..5),
                ),
            )
        val reader = CachedSourceContextReader(fileSystem, maxSourceBytes = 1024)
        assertNotNull(reader.context(SourceLocation("/tex/file.tex", 3), "line 3"))
        assertNull(reader.context(SourceLocation("/tex/missing.tex", 1), "line 1"))
        assertNull(reader.context(SourceLocation("/tex/file.tex", 3), "line 4"))
        assertNull(reader.context(SourceLocation("/tex/file.tex", 9), "line 9"))
        assertNull(reader.context(SourceLocation("/tex/file.tex", 3), "line 3\nextra"))

        val tooManyLines = (1..200).joinToString("\n") { index -> "line $index" }
        assertNull(reader.context(SourceLocation("/tex/file.tex", 1), tooManyLines))

        val oversized = CachedSourceContextReader(fileSystem, maxSourceBytes = 4)
        assertNull(oversized.context(SourceLocation("/tex/file.tex", 3), "line 3"))

        val unreadable =
            UnreadableSourceFileSystem(
                RequestFileRead.Failed(RequestReadFailure.UNREADABLE),
            )
        assertNull(CachedSourceContextReader(unreadable).context(SourceLocation("/tex/file.tex", 1), "line 1"))
    }

    private fun lines(range: IntRange): ByteArray {
        val text = range.joinToString("\n") { index -> "line $index" }
        return text.encodeToByteArray()
    }

    private class FakeSourceFileSystem(
        private val files: Map<String, ByteArray>,
    ) : RequestFileSystem {
        val reads = mutableMapOf<String, Int>()

        override fun readFile(path: String): RequestFileRead {
            reads[path] = (reads[path] ?: 0) + 1
            val bytes = files[path] ?: return RequestFileRead.Failed(RequestReadFailure.UNREADABLE)
            return RequestFileRead.Bytes(bytes)
        }

        override fun readStdin(): ByteArray? = null
    }

    private class UnreadableSourceFileSystem(
        private val result: RequestFileRead,
    ) : RequestFileSystem {
        override fun readFile(path: String): RequestFileRead = result

        override fun readStdin(): ByteArray? = null
    }
}
