// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine.internal

import org.islandoftex.cartouche.ComponentKind
import org.islandoftex.cartouche.TeXEngine

/** One asset required by a TeX-engine inspection. */
internal sealed interface EngineAssetRequirement {
    /** The human-readable name used in diagnostics. */
    val displayName: String

    /** The physical engine executable. */
    data class Engine(
        val executable: String,
    ) : EngineAssetRequirement {
        override val displayName: String
            get() = "TeX engine: $executable"
    }

    /** A preloaded TeX format. */
    data class Format(
        val name: String,
        val searchEngine: String,
    ) : EngineAssetRequirement {
        override val displayName: String
            get() = "TeX format: $name"
    }

    /** A LaTeX document class. */
    data class DocumentClass(
        val name: String,
    ) : EngineAssetRequirement {
        override val displayName: String
            get() = "LaTeX document class: $name.cls"
    }

    /** A LaTeX package. */
    data class Package(
        val name: String,
    ) : EngineAssetRequirement {
        override val displayName: String
            get() = "LaTeX package: $name.sty"
    }

    /** A plain-TeX input file. */
    data class Input(
        val name: String,
    ) : EngineAssetRequirement {
        override val displayName: String
            get() = "plain-TeX input: $name"
    }

    /** A ConTeXt module. */
    data class Module(
        val name: String,
    ) : EngineAssetRequirement {
        override val displayName: String
            get() = "ConTeXt module: $name"
    }

    /** A ConTeXt environment file. */
    data class EnvironmentFile(
        val name: String,
    ) : EngineAssetRequirement {
        override val displayName: String
            get() = "ConTeXt environment file: $name"
    }

    /** A ConTeXt product file. */
    data class Product(
        val name: String,
    ) : EngineAssetRequirement {
        override val displayName: String
            get() = "ConTeXt product: $name"
    }

    /** A ConTeXt component file. */
    data class Component(
        val name: String,
    ) : EngineAssetRequirement {
        override val displayName: String
            get() = "ConTeXt component: $name"
    }

    /** A package used by source-location discovery. */
    data class SourcePackage(
        val name: String,
    ) : EngineAssetRequirement {
        override val displayName: String
            get() = "source-location package: $name.sty"
    }

    /** The source file used to locate definitions in a preloaded format. */
    data class SourceFile(
        val name: String,
    ) : EngineAssetRequirement {
        override val displayName: String
            get() = "format source file: $name"
    }

    /** An optional source file used to enrich source discovery. */
    data class OptionalSourceFile(
        val name: String,
    ) : EngineAssetRequirement {
        override val displayName: String
            get() = "optional format source file: $name"
    }

    /** The file that declares one requested metadata component. */
    data class ComponentFile(
        val name: String,
        val componentKind: ComponentKind,
    ) : EngineAssetRequirement {
        override val displayName: String
            get() =
                when (componentKind) {
                    ComponentKind.PACKAGE -> "LaTeX package: $name.sty"
                    ComponentKind.CLASS -> "LaTeX document class: $name.cls"
                    ComponentKind.PRODUCT -> "ConTeXt product: $name"
                    ComponentKind.COMPONENT -> "ConTeXt component: $name"
                }
    }

    /** A host-side executable. */
    data class Tool(
        val executable: String,
    ) : EngineAssetRequirement {
        override val displayName: String
            get() = "host tool: $executable"
    }

    /** The directory in which TeX writes auxiliary files. */
    data class WorkingDirectory(
        val path: String,
    ) : EngineAssetRequirement {
        override val displayName: String
            get() = "writable working directory: $path"
    }

    /** The directory in which Cartouche writes generated inspection documents. */
    data class InspectionDirectory(
        val path: String,
    ) : EngineAssetRequirement {
        override val displayName: String
            get() = "writable inspection directory: $path"
    }
}

/** The result of inventorying every asset needed by one request. */
internal data class EngineAssetResolution(
    val requirements: List<EngineAssetRequirement>,
    val missing: List<EngineAssetRequirement>,
    val resolvedPaths: Map<EngineAssetRequirement, String>,
    val engineVersion: String?,
    val toolVersion: String?,
    val workingDirectory: String,
    val documentDirectory: String,
    val engine: TeXEngine,
) {
    /** Whether every required asset is available. */
    val isComplete: Boolean
        get() = missing.isEmpty()
}

/** Returns the resolved TeX asset paths suitable for cache stamping. */
internal fun EngineAssetResolution.cacheStampPaths(): List<String> =
    resolvedPaths.entries
        .filter { (requirement, path) -> requirement.isCacheStamp() && path.isNotBlank() }
        .map { (_, path) -> path }
        .distinct()

private fun EngineAssetRequirement.isCacheStamp(): Boolean =
    when (this) {
        is EngineAssetRequirement.Engine,
        is EngineAssetRequirement.Tool,
        is EngineAssetRequirement.WorkingDirectory,
        is EngineAssetRequirement.InspectionDirectory,
        -> false

        else -> true
    }
