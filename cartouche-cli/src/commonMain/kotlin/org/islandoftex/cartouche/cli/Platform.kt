// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cli

import kotlinx.coroutines.CoroutineDispatcher

/** The dispatcher used for blocking backend work. */
internal expect val platformIoDispatcher: CoroutineDispatcher

/** Process-level runtime state prepared before a CLI invocation starts. */
internal class PlatformCliRuntime(
    val environment: CliEnvironment,
    val streamsAdapted: Boolean,
    val outputEncoding: TerminalEncoding,
)

/** Returns the CLI version compiled into this distribution. */
internal expect fun platformCliVersion(): String

/** Returns the process environment behind the CLI environment port. */
internal expect val platformCliEnvironment: CliEnvironment

/** Returns the host filesystem source used to load request documents. */
internal expect fun platformRequestFileSystem(): RequestFileSystem

/** Returns the host editor launcher. */
internal expect fun platformEditorLauncher(): EditorLauncher

/** Returns the host line input for the REPL. */
internal expect fun platformReplInput(): ReplInput

/** Creates the default Mordant presentation for the host platform. */
internal expect fun platformCliPresentation(environment: CliEnvironment): CliPresentation

/** Prepares host terminal streams and runtime capabilities for the CLI. */
internal expect fun preparePlatformCliRuntime(): PlatformCliRuntime

/** Terminates the process with [status] after the CLI run completes. */
internal expect fun exitCliProcess(status: Int): Nothing
