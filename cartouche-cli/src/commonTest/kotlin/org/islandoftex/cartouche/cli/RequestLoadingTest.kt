// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cli

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RequestLoadingTest {
    @Test
    fun `strict UTF-8 decoding accepts valid encodings`() {
        assertEquals("", decodeRequestDocumentUtf8(byteArrayOf()))
        assertEquals("plain ascii", decodeRequestDocumentUtf8("plain ascii".encodeToByteArray()))
        assertEquals("café → ✓", decodeRequestDocumentUtf8("café → ✓".encodeToByteArray()))
        val boundaryScalars =
            "\u00E9\u07FF\u0800\uD7FF\uE000\uFFFF" +
                listOf(0x40000, 0x80000, 0xC0000, 0x100000, 0x10FFFF)
                    .joinToString("") { codePoint -> scalarString(codePoint) }
        assertEquals(boundaryScalars, decodeRequestDocumentUtf8(boundaryScalars.encodeToByteArray()))
        assertEquals("\u0000", decodeRequestDocumentUtf8(byteArrayOf(0)))
    }

    @Test
    fun `strict UTF-8 decoding rejects overlong surrogate and truncated sequences`() {
        val invalidSequences =
            listOf(
                byteArrayOf(0x80.toByte()),
                byteArrayOf(0xC0.toByte(), 0x80.toByte()),
                byteArrayOf(0xC1.toByte(), 0xBF.toByte()),
                byteArrayOf(0xC2.toByte()),
                byteArrayOf(0xE0.toByte(), 0x80.toByte(), 0x80.toByte()),
                byteArrayOf(0xED.toByte(), 0xA0.toByte(), 0x80.toByte()),
                byteArrayOf(0xF0.toByte(), 0x80.toByte(), 0x80.toByte(), 0x80.toByte()),
                byteArrayOf(0xF4.toByte(), 0x90.toByte(), 0x80.toByte(), 0x80.toByte()),
                byteArrayOf(0xFF.toByte()),
                byteArrayOf(0xC3.toByte(), 0x28.toByte()),
                byteArrayOf(0xE2.toByte(), 0x82.toByte()),
                byteArrayOf(0xF0.toByte(), 0x9F.toByte(), 0x98.toByte()),
            )
        invalidSequences.forEach { bytes ->
            val failure = assertFailsWith<CliFailureException> { decodeRequestDocumentUtf8(bytes) }
            assertEquals(ExitCode.USAGE, failure.exitCode)
            assertTrue(failure.message.contains("not valid UTF-8"))
        }
    }

    @Test
    fun `host request loader maps file and stdin outcomes`() {
        val loader =
            HostRequestLoader(
                FakeRequestFileSystem(
                    fileResult = RequestFileRead.Bytes("{\"ok\":true}".encodeToByteArray()),
                    stdinResult = "{\"stdin\":true}".encodeToByteArray(),
                ),
            )
        assertEquals("{\"ok\":true}", loader.load("request.json"))
        assertEquals("{\"stdin\":true}", loader.load("-"))
    }

    @Test
    fun `host request loader reports missing invalid and malformed sources`() {
        val unreadable =
            HostRequestLoader(
                FakeRequestFileSystem(
                    fileResult = RequestFileRead.Failed(RequestReadFailure.UNREADABLE),
                ),
            )
        val missing = assertFailsWith<CliFailureException> { unreadable.load("missing.json") }
        assertEquals(ExitCode.MISSING_ASSET, missing.exitCode)
        assertTrue(missing.message.contains("could not be read"))

        val invalid =
            HostRequestLoader(
                FakeRequestFileSystem(
                    fileResult = RequestFileRead.Failed(RequestReadFailure.INVALID_PATH),
                ),
            )
        val invalidPath = assertFailsWith<CliFailureException> { invalid.load("bad.json") }
        assertEquals(ExitCode.MISSING_ASSET, invalidPath.exitCode)
        assertTrue(invalidPath.message.contains("path is invalid"))

        val stdinFailure =
            HostRequestLoader(
                FakeRequestFileSystem(
                    fileResult = RequestFileRead.Bytes(byteArrayOf()),
                    stdinResult = null,
                ),
            )
        val stdin = assertFailsWith<CliFailureException> { stdinFailure.load("-") }
        assertEquals(ExitCode.MISSING_ASSET, stdin.exitCode)
        assertTrue(stdin.message.contains("standard input"))

        val malformed =
            HostRequestLoader(
                FakeRequestFileSystem(
                    fileResult = RequestFileRead.Bytes(byteArrayOf(0xC3.toByte(), 0x28.toByte())),
                ),
            )
        val invalidUtf8 = assertFailsWith<CliFailureException> { malformed.load("request.json") }
        assertEquals(ExitCode.USAGE, invalidUtf8.exitCode)
    }

    @Test
    fun `host request file system contract keeps byte reads separated`() {
        val fileSystem =
            FakeRequestFileSystem(
                fileResult = RequestFileRead.Bytes(byteArrayOf(1, 2, 3)),
                stdinResult = byteArrayOf(4, 5),
            )
        val file = fileSystem.readFile("anything")
        assertTrue(file is RequestFileRead.Bytes)
        assertContentEquals(byteArrayOf(1, 2, 3), file.value)
        assertContentEquals(byteArrayOf(4, 5), fileSystem.readStdin())

        val empty = FakeRequestFileSystem()
        assertNull(empty.readStdin())
    }

    @Suppress("MagicNumber")
    private fun scalarString(codePoint: Int): String {
        if (codePoint <= 0xFFFF) {
            return codePoint.toChar().toString()
        }
        val adjusted = codePoint - 0x10000
        val high = (0xD800 + (adjusted shr 10)).toChar()
        val low = (0xDC00 + (adjusted and 0x3FF)).toChar()
        return charArrayOf(high, low).concatToString()
    }

    private class FakeRequestFileSystem(
        private val fileResult: RequestFileRead =
            RequestFileRead.Failed(RequestReadFailure.UNREADABLE),
        private val stdinResult: ByteArray? = null,
    ) : RequestFileSystem {
        override fun readFile(path: String): RequestFileRead = fileResult

        override fun readStdin(): ByteArray? = stdinResult
    }
}
