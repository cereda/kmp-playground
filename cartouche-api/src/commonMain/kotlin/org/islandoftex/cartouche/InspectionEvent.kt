// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche

/**
 * Receives narrow, structured inspection lifecycle events.
 *
 * Implementations receive events in deterministic backend-operation order.
 * Cartouche does not include command lines, arguments, paths, or TeX output
 * in these events.
 */
public fun interface InspectionEventSink {
    /**
     * Records one inspection lifecycle event.
     *
     * @param event the event to record.
     */
    public fun emit(event: InspectionEvent)
}

/** A structured lifecycle event emitted during an inspection. */
public sealed interface InspectionEvent {
    /** A host-process lifecycle event. */
    public data class Process(
        /** The process lifecycle phase. */
        public val phase: Phase,
        /** The process exit code, when one was obtained. */
        public val exitCode: Int? = null,
    ) : InspectionEvent {
        /** The observable process lifecycle phase. */
        public enum class Phase {
            /** The process was launched. */
            STARTED,

            /** The process completed normally. */
            COMPLETED,

            /** The process boundary failed. */
            FAILED,
        }
    }

    /** An asset-resolution event. */
    public data class Asset(
        /** The category of the inspected asset. */
        public val kind: Kind,
        /** The asset-resolution outcome. */
        public val phase: Phase,
    ) : InspectionEvent {
        /** The category of an inspected asset. */
        public enum class Kind {
            /** A TeX engine executable. */
            ENGINE,

            /** The Kpathsea lookup executable. */
            KPATHSEA,

            /** A document class. */
            DOCUMENT_CLASS,

            /** A package. */
            PACKAGE,

            /** A plain-TeX input. */
            INPUT,

            /** The engine's working directory. */
            WORKING_DIRECTORY,

            /** The directory for generated inspection files. */
            TEMPORARY_DIRECTORY,

            /** The selected format's source file. */
            FORMAT_SOURCE,
        }

        /** The asset-resolution outcome. */
        public enum class Phase {
            /** The asset was resolved and is usable. */
            RESOLVED,

            /** The asset could not be resolved. */
            MISSING,
        }
    }

    /** A protocol-parsing event. */
    public data class Protocol(
        /** The protocol-parsing outcome. */
        public val phase: Phase,
    ) : InspectionEvent {
        /** The protocol-parsing outcome. */
        public enum class Phase {
            /** The response was parsed successfully. */
            PARSED,

            /** The response could not be parsed. */
            FAILED,
        }
    }

    /** A cleanup event. */
    public data class Cleanup(
        /** The cleanup outcome. */
        public val phase: Phase,
    ) : InspectionEvent {
        /** The cleanup outcome. */
        public enum class Phase {
            /** Temporary inspection artifacts were cleaned up. */
            COMPLETED,

            /** Cleanup did not complete successfully. */
            FAILED,
        }
    }
}
