// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine.internal

import org.islandoftex.cartouche.InspectionEvent
import org.islandoftex.cartouche.InspectionEventSink
import org.islandoftex.cartouche.ProcessCommand
import org.islandoftex.cartouche.ProcessException
import org.islandoftex.cartouche.ProcessResult
import org.islandoftex.cartouche.ProcessRunner

/** Adds process lifecycle events to one engine process boundary. */
internal class EngineEventProcessRunner(
    private val delegate: ProcessRunner,
    private val eventSink: InspectionEventSink,
) : ProcessRunner {
    override fun run(command: ProcessCommand): ProcessResult {
        eventSink.emit(
            InspectionEvent.Process(
                phase = InspectionEvent.Process.Phase.STARTED,
            ),
        )
        val result =
            try {
                delegate.run(command)
            } catch (failure: ProcessException) {
                eventSink.emit(
                    InspectionEvent.Process(
                        phase = InspectionEvent.Process.Phase.FAILED,
                    ),
                )
                throw failure
            }
        eventSink.emit(
            InspectionEvent.Process(
                phase = InspectionEvent.Process.Phase.COMPLETED,
                exitCode = result.exitCode,
            ),
        )
        return result
    }
}

internal object NoOpEngineEventSink : InspectionEventSink {
    override fun emit(event: InspectionEvent) = Unit
}
