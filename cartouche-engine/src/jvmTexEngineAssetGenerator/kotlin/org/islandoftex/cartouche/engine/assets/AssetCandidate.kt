// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine.assets

import org.islandoftex.cartouche.InspectionFailureKind
import org.islandoftex.cartouche.QueryKind
import org.islandoftex.cartouche.QueryResult
import org.islandoftex.cartouche.TeXEngine

internal enum class AssetTarget {
    PLAIN,
    LATEX,
}

internal data class AssetProbe(
    val target: AssetTarget,
    val kind: QueryKind,
    val request: String,
)

internal data class AssetCandidate(
    val engine: TeXEngine,
    val target: AssetTarget,
    val kind: QueryKind,
    val request: String,
    val outcome: AssetOutcome,
)

internal sealed interface AssetOutcome {
    data class Text(
        val text: String,
    ) : AssetOutcome

    data class Origin(
        val fileName: String,
    ) : AssetOutcome

    data class Source(
        val fileName: String,
        val line: Int,
        val text: String,
    ) : AssetOutcome

    data class Failure(
        val kind: InspectionFailureKind,
        val exitCode: Int?,
    ) : AssetOutcome
}

internal data class AssetAvailability(
    val name: String,
    val available: Boolean,
)

internal val ASSET_PROBES =
    listOf(
        AssetProbe(AssetTarget.PLAIN, QueryKind.MEANING, "noindent"),
        AssetProbe(AssetTarget.PLAIN, QueryKind.VALUE, "hsize"),
        AssetProbe(AssetTarget.LATEX, QueryKind.MEANING, "section"),
        AssetProbe(AssetTarget.LATEX, QueryKind.VALUE, "textwidth"),
        AssetProbe(
            AssetTarget.LATEX,
            QueryKind.MEANING,
            "cartoucheundefinedcommand",
        ),
        AssetProbe(AssetTarget.LATEX, QueryKind.ORIGIN, "emph"),
        AssetProbe(AssetTarget.LATEX, QueryKind.SOURCE, "emph"),
    )

internal fun QueryResult.toAssetOutcome(): AssetOutcome =
    when (this) {
        is QueryResult.Meaning -> {
            AssetOutcome.Text(text.normalizedAssetText())
        }

        is QueryResult.Value -> {
            AssetOutcome.Text(text.normalizedAssetText())
        }

        is QueryResult.Origin -> {
            AssetOutcome.Origin(origin.fileName)
        }

        is QueryResult.Source -> {
            val location = excerpt.location
            if (location == null) {
                AssetOutcome.Failure(InspectionFailureKind.MALFORMED_OUTPUT, null)
            } else {
                AssetOutcome.Source(
                    fileName = location.file.assetFileName(),
                    line = location.line,
                    text = excerpt.text.normalizedAssetText(),
                )
            }
        }

        is QueryResult.Failure -> {
            AssetOutcome.Failure(diagnostic.kind, diagnostic.exitCode)
        }

        else -> {
            AssetOutcome.Failure(InspectionFailureKind.MALFORMED_OUTPUT, null)
        }
    }

private fun String.normalizedAssetText(): String =
    replace("\r\n", "\n")
        .replace('\r', '\n')
        .lines()
        .joinToString("\n") { line -> line.trimEnd() }
        .trimEnd('\n')

private fun String.assetFileName(): String = substringAfterLast('/').substringAfterLast('\\')
