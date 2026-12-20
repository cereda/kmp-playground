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
        MordantCliPresentation(
            environment = runtime.environment,
            outputEncoding = runtime.outputEncoding,
            streamsAdapted = runtime.streamsAdapted,
        )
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
    requestLoader: RequestLoader = HostRequestLoader(platformRequestFileSystem()),
    editorLauncher: EditorLauncher = platformEditorLauncher(),
    environment: CliEnvironment = platformCliEnvironment,
    cacheDirectory: String? = defaultCacheDirectory(),
    presentation: CliPresentation = platformCliPresentation(environment),
): Int {
    val preParsed = PreParsedPackageOptions()
    val remaining = preprocessArguments(args.toList(), preParsed)
    val actualExecutor = executor ?: FacadeInspectionExecutor(cacheDirectory = cacheDirectory)
    val command =
        CartoucheCli(
            executor = actualExecutor,
            requestLoader = requestLoader,
            editorLauncher = editorLauncher,
            environment = environment,
            version = platformCliVersion(),
            preParsed = preParsed,
            presentation = presentation,
            cacheDirectory = cacheDirectory,
            cacheOperations = DefaultCacheOperations(cacheDirectory),
        )
    return try {
        command.parse(remaining)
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
}

private fun CliktCommand.echoHelp(
    error: CliktError,
    err: Boolean,
) {
    echo(getFormattedHelp(error), err = err)
}
