// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cli

/** Why a request file could not be read before decoding. */
internal enum class RequestReadFailure {
    INVALID_PATH,
    UNREADABLE,
}

/** The byte-level result of reading one request file. */
internal sealed interface RequestFileRead {
    data class Bytes(
        val value: ByteArray,
    ) : RequestFileRead

    data class Failed(
        val reason: RequestReadFailure,
    ) : RequestFileRead
}

/** Host byte input for file and standard-input request loading. */
internal interface RequestFileSystem {
    fun readFile(path: String): RequestFileRead

    fun readStdin(): ByteArray?
}

/** Shared strict-UTF-8 request loader over a platform byte source. */
internal class HostRequestLoader(
    private val fileSystem: RequestFileSystem,
) : RequestLoader {
    override fun load(path: String): String {
        val bytes =
            if (path == "-") {
                readStdin()
            } else {
                readFile(path)
            }
        return decodeRequestDocumentUtf8(bytes)
    }

    private fun readStdin(): ByteArray =
        fileSystem.readStdin()
            ?: throw CliFailureException(
                ExitCode.MISSING_ASSET,
                "The request document could not be read from standard input.",
            )

    private fun readFile(path: String): ByteArray =
        when (val read = fileSystem.readFile(path)) {
            is RequestFileRead.Bytes -> {
                read.value
            }

            is RequestFileRead.Failed -> {
                when (read.reason) {
                    RequestReadFailure.INVALID_PATH -> {
                        throw CliFailureException(
                            ExitCode.MISSING_ASSET,
                            "The request document path is invalid: '$path'.",
                        )
                    }

                    RequestReadFailure.UNREADABLE -> {
                        throw CliFailureException(
                            ExitCode.MISSING_ASSET,
                            "The request document could not be read: '$path'.",
                        )
                    }
                }
            }
        }
}

/** Decodes a request document as strict UTF-8, rejecting malformed bytes. */
internal fun decodeRequestDocumentUtf8(bytes: ByteArray): String =
    try {
        bytes.decodeToString(throwOnInvalidSequence = true)
    } catch (_: CharacterCodingException) {
        throw CliFailureException(
            ExitCode.USAGE,
            "The request document is not valid UTF-8.",
        )
    }
