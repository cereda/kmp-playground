// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche

/**
 * A general process-boundary failure.
 *
 * [ProcessUnavailableException] identifies a command that could not be
 * launched. Plain [ProcessException] identifies other boundary failures,
 * including timeout, interruption, destruction, and host-side capture
 * failures.
 *
 * @param message the failure's explanation.
 * @param cause the underlying failure, when there was one.
 */
public open class ProcessException(
    message: String,
    cause: Throwable? = null,
) : RuntimeException(message, cause)

/**
 * The command could not be launched.
 *
 * This distinguishes an unavailable or unusable command from a process
 * boundary that launched the command but was then destroyed, timed out, or
 * otherwise failed.
 *
 * @param message the failure's explanation.
 * @param cause the underlying launch failure, when there was one.
 */
public class ProcessUnavailableException(
    message: String,
    cause: Throwable? = null,
) : ProcessException(message, cause)

/**
 * An invalid request or configuration detected before execution.
 *
 * @param message the validation failure's explanation.
 */
public class InvalidRequestException(
    message: String,
) : IllegalArgumentException(message)
