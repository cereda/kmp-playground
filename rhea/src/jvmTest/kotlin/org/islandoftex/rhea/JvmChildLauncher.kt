// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.rhea

/**
 * The portable child's launcher: the JVM that runs the suite, the
 * suite's own classpath, and the fixture's mode. The child is the
 * tier's own code, so the host's tools (a shell, a cat, a sleep)
 * never enter the portable proofs.
 */
internal fun child(vararg mode: String): List<String> =
    listOf(
        ProcessHandle.current().info().command().orElse("java"),
        "-cp",
        System.getProperty("java.class.path"),
        "org.islandoftex.rhea.JvmChild",
    ) + mode

/**
 * The run's face: the portable child, run to its verdict.
 */
internal fun runChild(
    vararg mode: String,
    options: RunOptions = RunOptions(),
): ProcessResult {
    val command = child(*mode)
    return Rhea.run(command.first(), args = command.drop(1), options = options)
}

/**
 * The session's face: the portable child, in conversation.
 */
internal fun startChild(
    vararg mode: String,
    options: RunOptions = RunOptions(),
): Session {
    val command = child(*mode)
    return Rhea.start(command.first(), args = command.drop(1), options = options)
}

/**
 * The child that outlives the graceful kill: the platform's own.
 *
 * The unix-likes' child traps the TERM — the shell's own face, for
 * the portable Java child cannot ignore a signal without the JDK's
 * internal API. The Windows' child needs no trick at all: the JVM's
 * destroy there is the TerminateProcess, which knows no gentler kill
 * than the outright one.
 */
internal fun stubbornChild(): List<String> =
    if (isWindows) {
        child("sleep", "60000")
    } else {
        listOf("/bin/sh", "-c", "trap \"\" TERM; while :; do sleep 1; done")
    }

/**
 * The run's stubborn face: the child that outlives the graceful
 * kill, run to its verdict.
 */
internal fun runStubborn(options: RunOptions = RunOptions()): ProcessResult {
    val command = stubbornChild()
    return Rhea.run(command.first(), args = command.drop(1), options = options)
}

/**
 * The session's stubborn face: the child that outlives the graceful
 * kill, in conversation.
 */
internal fun startStubborn(options: RunOptions = RunOptions()): Session {
    val command = stubbornChild()
    return Rhea.start(command.first(), args = command.drop(1), options = options)
}

/** The host's own face: the Windows answer is its own. */
private val isWindows: Boolean =
    System.getProperty("os.name").lowercase().startsWith("windows")
