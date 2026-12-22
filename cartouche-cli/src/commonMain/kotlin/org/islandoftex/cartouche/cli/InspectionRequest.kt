// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cli

import org.islandoftex.cartouche.InspectionSession
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.QueryReport
import org.islandoftex.cartouche.TeXTarget

internal enum class BackendChoice(
    val cliName: String,
) {
    TEXDEF("texdef"),
    ENGINE("engine"),
    ;

    companion object {
        fun fromCliName(value: String): BackendChoice? = entries.firstOrNull { it.cliName == value }
    }
}

internal enum class OutputFormat {
    TEXT,
    JSON,
    ;

    companion object {
        fun fromCliName(value: String): OutputFormat? = entries.firstOrNull { it.name.equals(value, ignoreCase = true) }
    }
}

internal enum class ColorPolicy {
    AUTO,
    ALWAYS,
    NEVER,
    ;

    companion object {
        fun fromCliName(value: String): ColorPolicy? = entries.firstOrNull { it.name.equals(value, ignoreCase = true) }
    }
}

internal enum class ProgressPolicy {
    AUTO,
    ALWAYS,
    NEVER,
    ;

    companion object {
        fun fromCliName(value: String): ProgressPolicy? {
            for (entry in entries) {
                if (entry.name.equals(value, ignoreCase = true)) {
                    return entry
                }
            }
            return null
        }
    }
}

internal enum class AnimationPolicy {
    AUTO,
    ALWAYS,
    NEVER,
    ;

    companion object {
        fun fromCliName(value: String): AnimationPolicy? {
            for (entry in entries) {
                if (entry.name.equals(value, ignoreCase = true)) {
                    return entry
                }
            }
            return null
        }
    }
}

internal enum class UnicodePolicy {
    AUTO,
    ALWAYS,
    NEVER,
    ;

    companion object {
        fun fromCliName(value: String): UnicodePolicy? {
            for (entry in entries) {
                if (entry.name.equals(value, ignoreCase = true)) {
                    return entry
                }
            }
            return null
        }
    }
}

internal enum class WrapPolicy {
    AUTO,
    ALWAYS,
    NEVER,
    ;

    companion object {
        fun fromCliName(value: String): WrapPolicy? = entries.firstOrNull { it.name.equals(value, ignoreCase = true) }
    }
}

internal data class ResolvedGlobalOptions(
    val backend: BackendChoice,
    val output: OutputFormat,
    val color: ColorPolicy,
    val progress: ProgressPolicy = ProgressPolicy.AUTO,
    val animation: AnimationPolicy = AnimationPolicy.AUTO,
    val unicode: UnicodePolicy = UnicodePolicy.AUTO,
    val wrap: WrapPolicy = WrapPolicy.AUTO,
    val wrapMarker: Boolean = true,
    val jobs: Int,
)

internal data class InspectionRequest(
    val backend: BackendChoice,
    val session: InspectionSession,
    val queries: List<Query<*>>,
) {
    init {
        require(queries.isNotEmpty()) {
            "An inspection request must contain at least one query."
        }
        queries.forEach(session::validate)
    }
}

internal data class ExecutedPlan(
    val request: InspectionRequest,
    val report: QueryReport,
)

internal fun validateBackendTargetCompatibility(request: InspectionRequest) {
    if (request.backend == BackendChoice.TEXDEF && request.session.target is TeXTarget.Context) {
        throw CliFailureException(
            ExitCode.USAGE,
            "The transitional texdef backend does not support ConTeXt targets. " +
                "Use the first-party engine backend for ConTeXt.",
        )
    }
}

internal interface InspectionExecutor {
    fun ensureAvailable(backend: BackendChoice)

    fun execute(request: InspectionRequest): QueryReport

    fun executeAll(
        requests: List<InspectionRequest>,
        jobs: Int,
    ): List<QueryReport> {
        require(jobs > 0) { "The job count must be positive." }
        return requests.map(::execute)
    }

    fun capabilities(backend: BackendChoice): org.islandoftex.cartouche.BackendCapabilities

    /** Releases invocation-scoped resources; the default implementation does nothing. */
    fun shutdown() {}
}

internal fun interface RequestLoader {
    fun load(path: String): String
}

internal fun interface EditorLauncher {
    fun launch(
        executable: String,
        arguments: List<String>,
    ): Int
}

internal interface CliEnvironment {
    fun variable(name: String): String?
}

internal object EmptyCliEnvironment : CliEnvironment {
    override fun variable(name: String): String? = null
}

internal object NoOpEditorLauncher : EditorLauncher {
    override fun launch(
        executable: String,
        arguments: List<String>,
    ): Int =
        throw CliFailureException(
            ExitCode.MISSING_ASSET,
            "The editor '$executable' cannot be launched in this environment.",
        )
}
