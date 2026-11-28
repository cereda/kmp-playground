// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.wayfinder

import org.islandoftex.rhea.ProcessResult
import org.islandoftex.rhea.Rhea

/**
 * The default [ProcessRunner], backed by rhea (the Island of TeX's
 * own process runner): the typed verdicts of a spawn, the capture
 * that survives every outcome, drained without deadlocks on every
 * tier. The command's own failure (a non-zero exit) is not the
 * boundary's business.
 */
public val DefaultProcessRunner: ProcessRunner =
    ProcessRunner { command ->
        try {
            when (val result = Rhea.run(command.first(), args = command.drop(1))) {
                is ProcessResult.Completed -> {
                    result.output.lines().dropLastWhile(String::isEmpty)
                }

                is ProcessResult.Destroyed -> {
                    throw ProcessException(
                        "The command ${command.first()} was destroyed by the boundary.",
                    )
                }
            }
        } catch (rhea: org.islandoftex.rhea.ProcessException) {
            throw ProcessException(
                "The command ${command.first()} could not run: ${rhea.message}",
                rhea,
            )
        }
    }
