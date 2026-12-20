// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine.internal

/** The effective output layout selected by one assembled TeX invocation. */
internal data class EngineInvocationLayout(
    val jobName: String,
    val outputDirectory: String,
)

/** Derives recorder and cleanup locations from exact TeX arguments. */
internal object EngineInvocationLayoutParser {
    /** Parses the last effective job-name and output-directory options. */
    fun parse(
        arguments: List<String>,
        fallbackJobName: String,
        workingDirectory: String,
        fileSystem: EngineFileSystem,
    ): EngineInvocationLayout {
        val jobName =
            arguments
                .lastOptionValue(JOB_NAME_PREFIX, LONG_JOB_NAME_PREFIX)
                ?.takeIf { value -> value.isNotEmpty() }
                ?: fallbackJobName
        val outputDirectory =
            arguments
                .lastOptionValue(OUTPUT_DIRECTORY_PREFIX, LONG_OUTPUT_DIRECTORY_PREFIX)
                ?.takeIf { value -> value.isNotEmpty() }
                ?.let { directory -> absoluteDirectory(directory, workingDirectory, fileSystem) }
                ?: workingDirectory
        return EngineInvocationLayout(
            jobName = jobName,
            outputDirectory = outputDirectory,
        )
    }

    private fun List<String>.lastOptionValue(vararg prefixes: String): String? =
        asReversed()
            .firstNotNullOfOrNull { argument ->
                prefixes
                    .firstOrNull { prefix -> argument.startsWith(prefix) }
                    ?.let { prefix -> argument.removePrefix(prefix) }
            }

    private fun absoluteDirectory(
        directory: String,
        workingDirectory: String,
        fileSystem: EngineFileSystem,
    ): String =
        if (isAbsolute(directory)) {
            fileSystem.absolutePath(directory)
        } else {
            fileSystem.absolutePath(joinEnginePath(workingDirectory, directory))
        }

    private fun isAbsolute(path: String): Boolean =
        path.startsWith('/') ||
            path.startsWith('\\') ||
            WINDOWS_ABSOLUTE.matches(path)
}

private const val JOB_NAME_PREFIX = "-jobname="
private const val LONG_JOB_NAME_PREFIX = "--jobname="
private const val OUTPUT_DIRECTORY_PREFIX = "-output-directory="
private const val LONG_OUTPUT_DIRECTORY_PREFIX = "--output-directory="
private val WINDOWS_ABSOLUTE = Regex("^[A-Za-z]:[\\\\/].*")
