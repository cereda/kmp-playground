// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cli

import com.github.ajalt.clikt.core.CliktCommand
import com.github.ajalt.clikt.core.CliktError
import com.github.ajalt.clikt.core.PrintHelpMessage
import com.github.ajalt.clikt.core.PrintMessage
import com.github.ajalt.clikt.core.ProgramResult
import com.github.ajalt.clikt.core.UsageError
import com.github.ajalt.clikt.core.parse

/** Cartouche's command-line entry point. */
public fun main(args: Array<String>) {
    val runtime = preparePlatformCliRuntime()
    val presentation =
        LazyCliPresentation {
            MordantCliPresentation(
                environment = runtime.environment,
                outputEncoding = runtime.outputEncoding,
                streamsAdapted = runtime.streamsAdapted,
            )
        }
    exitCliProcess(
        runCli(
            args,
            environment = runtime.environment,
            presentation = presentation,
        ),
    )
}

/** Runs the CLI without terminating the host process. */
@Suppress("LongParameterList")
internal fun runCli(
    args: Array<String>,
    executor: InspectionExecutor? = null,
    requestLoader: RequestLoader? = null,
    editorLauncher: EditorLauncher? = null,
    environment: CliEnvironment = platformCliEnvironment,
    cacheDirectoryProvider: () -> String? = { defaultCacheDirectory() },
    presentation: CliPresentation? = null,
    replInput: ReplInput? = null,
): Int {
    if (args.size == 1 && args[0] == "--version") {
        return try {
            println(platformCliVersion())
            ExitCode.SUCCESS.code
        } finally {
            executor?.shutdown()
        }
    }
    val preParsed = PreParsedPackageOptions()
    val remaining = preprocessArguments(args.toList(), preParsed)
    val resolvedCacheDirectory =
        lazy(LazyThreadSafetyMode.NONE) {
            cacheDirectoryProvider()
        }
    val actualExecutor =
        executor ?: LazyInspectionExecutor {
            FacadeInspectionExecutor(cacheDirectory = resolvedCacheDirectory.value)
        }
    return try {
        val command =
            CartoucheCli(
                executor = actualExecutor,
                requestLoader = requestLoader ?: LazyRequestLoader { HostRequestLoader(platformRequestFileSystem()) },
                editorLauncher = editorLauncher ?: LazyEditorLauncher { platformEditorLauncher() },
                environment = environment,
                version = platformCliVersion(),
                preParsed = preParsed,
                presentation = presentation ?: LazyCliPresentation { platformCliPresentation(environment) },
                cacheDirectoryProvider = { resolvedCacheDirectory.value },
                replInput = replInput ?: LazyReplInput { platformReplInput() },
            )
        executeCliCommand(command, remaining)
    } finally {
        actualExecutor.shutdown()
    }
}

internal fun executeCliCommand(
    command: CartoucheCli,
    arguments: List<String>,
): Int =
    try {
        command.parse(arguments)
        ExitCode.SUCCESS.code
    } catch (usage: UsageError) {
        command.echoHelp(usage, err = true)
        ExitCode.USAGE.code
    } catch (help: PrintHelpMessage) {
        command.echoHelp(help, err = help.error)
        if (help.error) ExitCode.USAGE.code else help.statusCode
    } catch (message: PrintMessage) {
        command.echo(message.message.orEmpty())
        message.statusCode
    } catch (result: ProgramResult) {
        result.statusCode
    } catch (error: CliktError) {
        command.echoHelp(error, err = true)
        error.statusCode
    }

internal fun executeInteractiveCliCommand(
    command: CartoucheCli,
    arguments: List<String>,
): Int =
    try {
        command.parse(arguments)
        ExitCode.SUCCESS.code
    } catch (usage: UsageError) {
        command.echoErrorOnly(usage)
        ExitCode.USAGE.code
    } catch (help: PrintHelpMessage) {
        command.echoHelp(help, err = help.error)
        if (help.error) ExitCode.USAGE.code else help.statusCode
    } catch (message: PrintMessage) {
        command.echo(message.message.orEmpty())
        message.statusCode
    } catch (result: ProgramResult) {
        result.statusCode
    } catch (error: CliktError) {
        command.echoErrorOnly(error)
        error.statusCode
    }

private fun CliktCommand.echoErrorOnly(error: CliktError) {
    val formatted = getFormattedHelp(error) ?: return
    echo(extractInteractiveError(formatted), err = true)
}

internal fun extractInteractiveError(message: String): String {
    val lines = message.lines()
    val errorIndex = lines.indexOfFirst { line -> TerminalText.visibleText(line).startsWith("Error:") }
    return if (errorIndex >= 0) lines.drop(errorIndex).joinToString("\n") else message
}

internal fun CliktCommand.echoHelp(
    error: CliktError,
    err: Boolean,
) {
    echo(getFormattedHelp(error), err = err)
}
