// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cli

import java.io.ByteArrayInputStream
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class JvmMainTest {
    @Test
    fun `runCli maps command outcomes to process exit codes`() {
        assertEquals(0, runCli(arrayOf("--version"), executor = RecordingExecutor()))
        assertEquals(0, runCli(arrayOf("--help"), executor = RecordingExecutor()))
        assertEquals(2, runCli(arrayOf("--unknown-option"), executor = RecordingExecutor()))
        assertEquals(2, runCli(arrayOf("meaning"), executor = RecordingExecutor()))
        assertEquals(0, runCli(arrayOf("meaning", "foo"), executor = RecordingExecutor()))
        assertEquals(
            1,
            runCli(
                arrayOf("meaning", "foo"),
                executor =
                    RecordingExecutor(
                        responder = { query ->
                            failureResult(query)
                        },
                    ),
            ),
        )
        assertEquals(
            3,
            runCli(arrayOf("meaning", "foo"), executor = RecordingExecutor(available = false)),
        )
        assertEquals(
            2,
            runCli(
                arrayOf("meaning", "--scope", "bad", "foo"),
                executor = RecordingExecutor(),
            ),
        )
        assertEquals(
            2,
            runCli(arrayOf("meaning", "--output", "bad", "foo"), executor = RecordingExecutor()),
        )
        assertEquals(
            3,
            runCli(
                arrayOf("request", "missing.json"),
                executor = RecordingExecutor(),
                requestLoader = JvmRequestLoader(),
            ),
        )
        assertEquals(
            0,
            runCli(
                arrayOf("meaning", "--help"),
                executor = RecordingExecutor(),
            ),
        )
    }

    @Test
    fun `runCli wires presentation options and completion outcomes`() {
        assertEquals(
            2,
            runCli(arrayOf("meaning", "--progress", "bad", "foo"), executor = RecordingExecutor()),
        )
        assertEquals(
            2,
            runCli(arrayOf("meaning", "--animation", "bad", "foo"), executor = RecordingExecutor()),
        )
        assertEquals(
            2,
            runCli(arrayOf("meaning", "--unicode", "bad", "foo"), executor = RecordingExecutor()),
        )
        assertEquals(
            0,
            runCli(arrayOf("completion", "bash"), executor = RecordingExecutor()),
        )
        assertEquals(
            2,
            runCli(arrayOf("completion", "powershell"), executor = RecordingExecutor()),
        )
        val presentation = RecordingPresentation()
        assertEquals(
            0,
            runCli(
                arrayOf("--progress", "always", "meaning", "foo"),
                executor = RecordingExecutor(),
                presentation = presentation,
            ),
        )
        assertEquals(1, presentation.progressRuns)
        assertEquals(1, presentation.progressFinished)
    }

    @Test
    fun `JvmReplInput reads strict UTF-8 lines from a byte stream`() {
        val input = JvmReplInput(ByteArrayInputStream("first\r\nsecond\n".toByteArray(Charsets.UTF_8)))

        assertEquals(ReplRead.Line("first"), input.readLine())
        assertEquals(ReplRead.Line("second"), input.readLine())
        assertEquals(ReplRead.End, input.readLine())
        val malformed = JvmReplInput(ByteArrayInputStream(byteArrayOf(0xC3.toByte(), 0x28)))
        assertEquals(ReplRead.MalformedUtf8, malformed.readLine())
        assertEquals(
            0,
            runCli(
                arrayOf("repl"),
                executor = RecordingExecutor(),
                replInput = JvmReplInput(ByteArrayInputStream("exit\n".toByteArray(Charsets.UTF_8))),
            ),
        )
    }

    @Test
    fun `JvmReplInput delegates interactive editing to its terminal`() {
        val terminal =
            FakeReplTerminal(
                "edited\r".encodeToByteArray().map { byte -> byte.toInt() and 0xFF },
            )
        val input =
            JvmReplInput(
                ByteArrayInputStream("fallback\n".toByteArray(Charsets.UTF_8)),
                terminal,
            )

        assertTrue(input.interactive)
        assertTrue(input.supportsLineEditing)
        assertEquals(ReplRead.Line("edited"), input.readEditedLine(REPL_PROMPT_TEXT))
        assertEquals(1, terminal.rawRestores)
        assertFalse(terminal.rawMode)
    }

    @Test
    fun `JvmRequestLoader reads files and standard input as strict UTF-8`() {
        val loader = JvmRequestLoader()
        val file = Files.createTempFile("cartouche-request", ".json")
        try {
            Files.writeString(file, "{\"schemaVersion\":1}")
            assertEquals("{\"schemaVersion\":1}", loader.load(file.toString()))

            val missing = assertFailsWith<CliFailureException> { loader.load(file.toString() + ".missing") }
            assertEquals(ExitCode.MISSING_ASSET, missing.exitCode)

            val invalidPath = assertFailsWith<CliFailureException> { loader.load("bad\u0000path") }
            assertEquals(ExitCode.MISSING_ASSET, invalidPath.exitCode)

            Files.write(file, byteArrayOf(0xC3.toByte(), 0x28))
            val malformed = assertFailsWith<CliFailureException> { loader.load(file.toString()) }
            assertEquals(ExitCode.USAGE, malformed.exitCode)

            val original = System.`in`
            try {
                System.setIn(ByteArrayInputStream("{\"stdin\":true}".toByteArray(Charsets.UTF_8)))
                assertEquals("{\"stdin\":true}", loader.load("-"))
            } finally {
                System.setIn(original)
            }
        } finally {
            Files.deleteIfExists(file)
        }
    }

    @Test
    fun `JvmEditorLauncher reports launch errors and waits for completion`() {
        val launcher = JvmEditorLauncher()
        val missing =
            assertFailsWith<CliFailureException> {
                launcher.launch("/definitely/missing-editor", emptyList())
            }
        assertEquals(ExitCode.MISSING_ASSET, missing.exitCode)
        val command = successfulProcessCommand()
        assertEquals(0, launcher.launch(command.first, command.second))
    }

    @Test
    fun `Jvm environment exposes process variables`() {
        assertNull(JvmCliEnvironment.variable("CARTOUCHE_DEFINITELY_MISSING_VARIABLE"))
        assertNotNull(JvmCliEnvironment.variable("PATH"))
        assertTrue(JvmCliEnvironment.variable("PATH")!!.isNotEmpty())
        assertEquals(JvmCliEnvironment, platformCliEnvironment)
    }

    @Test
    fun `JVM platform wiring exposes the compiled runtime seams`() {
        assertTrue(platformCliVersion().isNotBlank())
        val file = Files.createTempFile("cartouche-platform-request", ".json")
        try {
            Files.writeString(file, "{\"ok\":true}")
            val read = platformRequestFileSystem().readFile(file.toString())
            assertTrue(read is RequestFileRead.Bytes)
            assertEquals("{\"ok\":true}", read.value.decodeToString())
        } finally {
            Files.deleteIfExists(file)
        }
        val command = successfulProcessCommand()
        assertEquals(0, platformEditorLauncher().launch(command.first, command.second))
        assertTrue(platformCliPresentation(JvmCliEnvironment) is MordantCliPresentation)
        val runtime = preparePlatformCliRuntime()
        assertEquals(JvmCliEnvironment, runtime.environment)
        assertTrue(runtime.outputEncoding.canEncode("plain"))
    }

    @Test
    fun `runCli defers cache resolution for parse and validation outcomes`() {
        var cacheResolutions = 0
        val cacheDirectoryProvider: () -> String? = {
            cacheResolutions += 1
            "/tmp/cartouche-unused-cache"
        }
        val executor = RecordingExecutor()

        assertEquals(
            0,
            runCli(
                arrayOf("--version"),
                executor = executor,
                cacheDirectoryProvider = cacheDirectoryProvider,
            ),
        )
        assertEquals(
            0,
            runCli(
                arrayOf("--help"),
                executor = executor,
                cacheDirectoryProvider = cacheDirectoryProvider,
            ),
        )
        assertEquals(
            2,
            runCli(
                arrayOf("--unknown-option"),
                executor = executor,
                cacheDirectoryProvider = cacheDirectoryProvider,
            ),
        )
        assertEquals(
            0,
            runCli(
                arrayOf("meaning", "foo"),
                executor = executor,
                cacheDirectoryProvider = cacheDirectoryProvider,
            ),
        )
        assertEquals(0, cacheResolutions)
    }

    @Test
    fun `cache commands resolve the provider-backed default directory`() {
        val directory = Files.createTempDirectory("cartouche-cache-provider")
        try {
            val command =
                CartoucheCli(
                    executor = RecordingExecutor(),
                    version = "1.2.3",
                    cacheDirectoryProvider = { directory.toString() },
                    replInput = scriptedReplInput(),
                )
            val result = command.testWithCartoucheExitCodes(listOf("cache", "status"))
            result.requireStatus(0)
            assertContains(result.stdout, "directory: $directory")
            assertContains(result.stdout, "available: true")
        } finally {
            directory.toFile().deleteRecursively()
        }
    }

    @Test
    fun `JVM console interactivity uses isTerminal when available`() {
        assertFalse(jvmConsoleInteractive(null))
        assertTrue(jvmConsoleInteractive(LegacyJvmConsole()))
        assertFalse(jvmConsoleInteractive(TerminalJvmConsole(false)))
        assertTrue(jvmConsoleInteractive(TerminalJvmConsole(true)))
        assertTrue(jvmConsoleInteractive(ThrowingJvmConsole()))
        assertFalse(JvmReplInput(ByteArrayInputStream("exit\n".toByteArray())).interactive)
    }

    private fun successfulProcessCommand(): Pair<String, List<String>> =
        if (System.getProperty("os.name").orEmpty().contains("win", ignoreCase = true)) {
            "cmd.exe" to listOf("/c", "exit 0")
        } else {
            "/bin/sh" to listOf("-c", "exit 0")
        }
}

internal class LegacyJvmConsole

internal class TerminalJvmConsole(
    private val terminal: Boolean,
) {
    fun isTerminal(): Boolean = terminal
}

internal class ThrowingJvmConsole {
    fun isTerminal(): Boolean = error("not a terminal")
}
