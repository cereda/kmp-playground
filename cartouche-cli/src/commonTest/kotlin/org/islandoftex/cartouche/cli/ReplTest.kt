// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cli

import org.islandoftex.cartouche.ControlSequence
import org.islandoftex.cartouche.Query
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ReplTest {
    @Test
    fun `buffered REPL input reads LF CRLF and final unterminated lines`() {
        val input = byteInput("first\r\nsecond\nthird\n\r\n".encodeToByteArray())

        assertEquals(ReplRead.Line("first"), input.readLine())
        assertEquals(ReplRead.Line("second"), input.readLine())
        assertEquals(ReplRead.Line("third"), input.readLine())
        assertEquals(ReplRead.Line(""), input.readLine())
        assertEquals(ReplRead.End, input.readLine())
        assertEquals(ReplRead.End, input.readLine())

        val final = byteInput("tail".encodeToByteArray())
        assertEquals(ReplRead.Line("tail"), final.readLine())
        assertEquals(ReplRead.End, final.readLine())
    }

    @Test
    fun `buffered REPL input reports malformed UTF-8 and read failures`() {
        val malformed = byteInput(byteArrayOf(0xC3.toByte(), 0x28))

        assertEquals(ReplRead.MalformedUtf8, malformed.readLine())
        assertEquals(ReplRead.Failure, BufferedLineReplInput { REPL_READ_FAILURE }.readLine())
    }

    @Test
    fun `REPL exit code follows existing batch precedence`() {
        assertEquals(ExitCode.SUCCESS.code, replExitCode(emptyList()))
        assertEquals(ExitCode.SUCCESS.code, replExitCode(listOf(0, 0)))
        assertEquals(ExitCode.SEMANTIC_FAILURE.code, replExitCode(listOf(0, 1)))
        assertEquals(ExitCode.TOOL_FAILURE.code, replExitCode(listOf(1, 4)))
        assertEquals(ExitCode.MISSING_ASSET.code, replExitCode(listOf(1, 4, 3)))
        assertEquals(ExitCode.USAGE.code, replExitCode(listOf(1, 4, 3, 2)))
    }

    @Test
    fun `headless REPL session skips blanks and reports fatal input outcomes`() {
        val executed = mutableListOf<String>()
        val session =
            ReplSession(
                ScriptedReplInput(
                    listOf(
                        ReplRead.Line("   "),
                        ReplRead.Line("meaning one"),
                        ReplRead.Line("quit"),
                        ReplRead.Line("meaning two"),
                    ),
                ),
            ) { line ->
                executed += line
                1
            }

        assertEquals(ReplOutcome.Completed(1), session.run())
        assertEquals(listOf("meaning one"), executed)
        assertEquals(
            ReplOutcome.Fatal("The repl input is not valid UTF-8."),
            ReplSession(ScriptedReplInput(listOf(ReplRead.MalformedUtf8))) { 0 }.run(),
        )
    }

    @Test
    fun `repl executes each line as a fresh command and stops on exit`() {
        val executor = RecordingExecutor()
        val result =
            testCli(
                "repl",
                executor = executor,
                replInput =
                    scriptedReplInput(
                        "",
                        "meaning foo",
                        "components --target latex --package amsmath",
                        "definitions --search \"foo bar\"",
                        "--output json value bar",
                        "exit",
                        "meaning ignored",
                    ),
            )

        result.requireStatus(0)
        assertContains(result.stdout, "meaning: \\foo -> meaning")
        assertContains(result.stdout, "target: latex")
        assertContains(result.stdout, "package: amsmath")
        assertContains(result.stdout, "catalog: <empty>")
        assertContains(result.stdout, "\"kind\":\"value\"")
        assertFalse(result.stdout.contains("ignored"))
        assertEquals(
            listOf(
                Query.Meaning(ControlSequence("foo")),
                Query.DefinitionCatalog(),
                Query.Value(ControlSequence("bar")),
            ),
            executor.requests.flatMap { request -> request.queries },
        )
    }

    @Test
    fun `repl stops on quit and ignores later lines`() {
        val executor = RecordingExecutor()
        val result =
            testCli(
                "repl",
                executor = executor,
                replInput = scriptedReplInput("meaning first", "quit", "meaning second"),
            )

        result.requireStatus(0)
        assertContains(result.stdout, "meaning: \\first -> meaning")
        assertFalse(result.stdout.contains("second"))
        assertEquals(
            listOf(Query.Meaning(ControlSequence("first"))),
            executor.requests.flatMap { request -> request.queries },
        )
    }

    @Test
    fun `repl continues after failures and aggregates their exit codes`() {
        val executor =
            RecordingExecutor(
                responder = { query ->
                    if (query is Query.Meaning && query.controlSequence.name == "bad") {
                        failureResult(query)
                    } else {
                        successfulResult(query)
                    }
                },
            )

        val result =
            testCli(
                "repl",
                executor = executor,
                replInput =
                    scriptedReplInput(
                        "meaning ok",
                        "unknown-command",
                        "meaning bad",
                        "meaning again",
                    ),
            )

        result.requireStatus(2)
        assertContains(result.stdout, "meaning: \\ok -> meaning")
        assertContains(result.stdout, "failure (not-found): absent")
        assertContains(result.stdout, "meaning: \\again -> meaning")
        assertContains(result.stderr, "unknown-command")
        assertEquals(3, executor.requests.size)
    }

    @Test
    fun `repl rejects invocation options before reading input`() {
        listOf(
            "repl --output json",
            "repl --jobs 2",
            "--backend engine repl",
            "repl --color never",
            "repl --progress never",
            "repl --animation never",
            "repl --unicode never",
            "repl --wrap never",
            "repl --no-wrap-marker",
            "repl --package amsmath",
            "repl --class article",
        ).forEach { arguments ->
            val executor = RecordingExecutor()
            val result =
                testCli(
                    arguments,
                    executor = executor,
                    replInput = scriptedReplInput("meaning foo"),
                )
            result.requireStatus(2)
            assertTrue(executor.requests.isEmpty())
        }
    }

    @Test
    fun `repl rejects nested repl and request stdin while continuing valid lines`() {
        val executor = RecordingExecutor()
        val result =
            testCli(
                "repl",
                executor = executor,
                replInput = scriptedReplInput("repl", "request -", "meaning ok"),
            )

        result.requireStatus(2)
        assertContains(result.stderr, "cannot be invoked inside a repl")
        assertContains(result.stderr, "cannot read standard input inside a repl")
        assertContains(result.stdout, "meaning: \\ok -> meaning")
        assertEquals(
            listOf(Query.Meaning(ControlSequence("ok"))),
            executor.requests.flatMap { request -> request.queries },
        )
    }

    @Test
    fun `repl allows request files and propagates their output`() {
        val executor = RecordingExecutor()
        val loader =
            RequestLoader { path ->
                assertEquals("plan.json", path)
                """
                {
                  "schemaVersion": 1,
                  "plans": [{
                    "backend": "texdef",
                    "session": {"target": {"format": "plain", "engine": "pdf"}},
                    "queries": [{"kind": "meaning", "controlSequence": "bar"}]
                  }]
                }
                """.trimIndent()
            }

        val result =
            testCli(
                "repl",
                executor = executor,
                requestLoader = loader,
                replInput = scriptedReplInput("request plan.json"),
            )

        result.requireStatus(0)
        assertContains(result.stdout, "meaning: \\bar -> meaning")
        assertEquals(
            listOf(Query.Meaning(ControlSequence("bar"))),
            executor.requests.flatMap { request -> request.queries },
        )
    }

    @Test
    fun `repl line help hides the nested repl command`() {
        val help = testCli("repl", replInput = scriptedReplInput("--help"))

        help.requireStatus(0)
        assertContains(help.stdout, "meaning")
        assertFalse(help.stdout.contains("repl"))
    }

    @Test
    fun `interactive REPL shows a banner prompt and concise errors`() {
        val executor = RecordingExecutor()
        val result =
            testCli(
                "repl",
                executor = executor,
                replInput =
                    interactiveReplInput(
                        "unknown-command",
                        "meaning foo",
                        "exit",
                    ),
            )

        result.requireStatus(2)
        assertTrue(
            result.stdout.startsWith(
                "Cartouche REPL. Enter commands without the `cartouche` prefix.",
            ),
        )
        assertContains(result.stdout, "Type `help` for commands, or `exit`/`quit` to leave.")
        assertContains(result.stdout, "meaning: \\foo -> meaning")
        assertEquals(3, Regex("cartouche> ").findAll(result.stdout).count())
        assertContains(result.stderr, "Error: no such subcommand unknown-command")
        assertFalse(result.stderr.contains("Usage:"))
        assertFalse(result.stderr.contains("Type `help` to list commands."))
        assertEquals(
            listOf(Query.Meaning(ControlSequence("foo"))),
            executor.requests.flatMap { request -> request.queries },
        )
    }

    @Test
    fun `interactive REPL error extraction preserves styled diagnostics and drops usage`() {
        val formatted =
            "\u001B[38;5;186mUsage:\u001B[39m cartouche \u001B[2m[<options>]\u001B[22m\n\n" +
                "\u001B[38;5;174mError:\u001B[39m no such subcommand \u001B[38;5;111mhello\u001B[39m"

        assertEquals(
            "\u001B[38;5;174mError:\u001B[39m no such subcommand \u001B[38;5;111mhello\u001B[39m",
            extractInteractiveError(formatted),
        )
        assertEquals("Error: no such subcommand hello", extractInteractiveError("Error: no such subcommand hello"))
    }

    @Test
    fun `interactive REPL help aliases print root and command help`() {
        val executor = RecordingExecutor()
        val result =
            testCli(
                "repl",
                executor = executor,
                replInput =
                    interactiveReplInput(
                        "help",
                        "? inspect",
                        "help meaning",
                        "?",
                        "exit",
                    ),
            )

        result.requireStatus(0)
        assertContains(result.stdout, "Usage: [<options>] <command> [<args>]...")
        assertContains(result.stdout, "Usage: inspect")
        assertContains(result.stdout, "Usage: meaning")
        assertFalse(result.stdout.contains("Usage: cartouche"))
        assertFalse(result.stdout.contains("repl"))
        assertTrue(executor.requests.isEmpty())

        val unknown =
            testCli(
                "repl",
                executor = executor,
                replInput = interactiveReplInput("help nope", "meaning --bad foo", "exit"),
            )
        unknown.requireStatus(2)
        assertContains(unknown.stderr, "no such subcommand")
        assertContains(unknown.stderr, "nope")
        assertContains(unknown.stderr, "no such option --bad")
        assertFalse(unknown.stderr.contains("Usage:"))
        assertFalse(unknown.stderr.contains("Type `help` to list commands."))
    }

    @Test
    fun `headless REPL stays silent and unchanged`() {
        val result =
            testCli(
                "repl",
                executor = RecordingExecutor(),
                replInput =
                    scriptedReplInput(
                        "help",
                        "unknown-command",
                        "meaning foo",
                    ),
            )

        result.requireStatus(2)
        assertFalse(result.stdout.contains("Cartouche REPL"))
        assertFalse(result.stdout.contains("cartouche> "))
        assertContains(result.stdout, "meaning: \\foo -> meaning")
        assertContains(result.stderr, "no such subcommand")
        assertFalse(result.stderr.contains("Type `help` to list commands."))
    }

    @Test
    fun `repl treats malformed UTF-8 and read failures as fatal usage errors`() {
        val malformedExecutor = RecordingExecutor()
        val malformed =
            testCli(
                "repl",
                executor = malformedExecutor,
                replInput =
                    ScriptedReplInput(
                        listOf(ReplRead.Line("meaning ok"), ReplRead.MalformedUtf8),
                    ),
            )
        malformed.requireStatus(2)
        assertContains(malformed.stdout, "meaning: \\ok -> meaning")
        assertContains(malformed.stderr, "not valid UTF-8")

        val failure =
            testCli(
                "repl",
                executor = RecordingExecutor(),
                replInput = ScriptedReplInput(listOf(ReplRead.Failure)),
            )
        failure.requireStatus(2)
        assertContains(failure.stderr, "could not be read")
    }

    private fun byteInput(bytes: ByteArray): ReplInput {
        var index = 0
        return BufferedLineReplInput {
            if (index < bytes.size) {
                bytes[index++].toInt() and BYTE_MASK
            } else {
                REPL_READ_EOF
            }
        }
    }

    private companion object {
        const val BYTE_MASK = 0xFF
    }
}
