// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.rhea

import java.io.File
import kotlin.system.exitProcess

/**
 * The JVM tier's own child: the portable vehicle the tier's proofs
 * ride where the host has no shell to offer. The modes answer the
 * faces the suite needs — the streams, the exit code, the sleep, the
 * stdin, the prompt, the cwd, the environment.
 *
 * The bytes are written by hand (an explicit newline, an explicit
 * flush), so every host's answer is the same byte for byte: the
 * portable proofs' expectations are the shell proofs' own, unchanged.
 */
object JvmChild {
    /** The prompt's own pace: the child outlives the prompt on purpose. */
    private const val PROMPT_SLEEP_MS = 30_000L

    /**
     * The modes' own vocabulary: the name to the child's face. The
     * dispatch is a lookup, so no single face carries the whole
     * suite's complexity.
     */
    private val modes: Map<String, (Array<String>) -> Unit> =
        mapOf(
            "out" to { args -> out(args[1]) },
            "err" to { args -> err(args[1]) },
            "both" to { args -> both(args[1], args[2]) },
            "mixed" to { _ -> mixed() },
            "exit" to { args -> exitWith(args[1], args[2]) },
            "say" to { args -> say(args[1], args[2]) },
            "sleep" to { args -> sleepFor(args[1]) },
            "cat" to { _ -> cat() },
            "lines" to { _ -> lines() },
            "prompt" to { args -> prompt(args[1]) },
            "pwd" to { _ -> pwd() },
            "env" to { args -> env(args[1]) },
        )

    @JvmStatic
    fun main(args: Array<String>) {
        val handler = modes[args.firstOrNull()]
        if (handler == null) {
            err("unknown mode")
            return
        }
        handler(args)
    }

    /** The stdout's write: the text, a newline, and the flush. */
    private fun out(text: String) {
        System.out.print(text + "\n")
        System.out.flush()
    }

    /** The stderr's write: the text, a newline, and the flush. */
    private fun err(text: String) {
        System.err.print(text + "\n")
        System.err.flush()
    }

    /** The both's face: the stdout's word, then the stderr's own. */
    private fun both(
        said: String,
        complained: String,
    ) {
        out(said)
        err(complained)
    }

    /** The mixed's face: the three words, the two streams, in order. */
    private fun mixed() {
        out("one")
        err("two")
        out("three")
    }

    /** The exit's face: the word first, the code after it. */
    private fun exitWith(
        code: String,
        said: String,
    ) {
        out(said)
        exitProcess(code.toInt())
    }

    /** The say's face: the word, then the wait. */
    private fun say(
        said: String,
        millis: String,
    ) {
        out(said)
        Thread.sleep(millis.toLong())
    }

    /** The sleep's face: the wait alone. */
    private fun sleepFor(millis: String) {
        Thread.sleep(millis.toLong())
    }

    /** The cat's face: the stdin rides the stdout, byte for byte. */
    private fun cat() {
        System.`in`.copyTo(System.out)
        System.out.flush()
    }

    /** The lines' face: every line answers "saw-<line>". */
    private fun lines() {
        System.`in`.bufferedReader().forEachLine { line -> out("saw-$line") }
    }

    /** The prompt's face: the text without a newline, then the wait. */
    private fun prompt(text: String) {
        System.out.print(text)
        System.out.flush()
        Thread.sleep(PROMPT_SLEEP_MS)
    }

    /** The pwd's face: the working directory, physically spelled. */
    private fun pwd() {
        out(File(".").canonicalPath)
    }

    /** The env's face: the variable's own value. */
    private fun env(name: String) {
        out(System.getenv(name) ?: "")
    }
}
