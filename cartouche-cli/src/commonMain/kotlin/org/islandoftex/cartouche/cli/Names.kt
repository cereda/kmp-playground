// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cli

import org.islandoftex.cartouche.BackendFeature
import org.islandoftex.cartouche.ComponentKind
import org.islandoftex.cartouche.DefinitionCatalogDetail
import org.islandoftex.cartouche.DefinitionCatalogScope
import org.islandoftex.cartouche.DefinitionVisibility
import org.islandoftex.cartouche.InspectionFailureKind
import org.islandoftex.cartouche.PGFKeyMode
import org.islandoftex.cartouche.QueryKind
import org.islandoftex.cartouche.TeXEngine
import org.islandoftex.cartouche.TeXFormat

internal val InspectionFailureKind.cliName: String
    get() =
        when (this) {
            InspectionFailureKind.COMPILE_ERROR -> "compile-error"
            InspectionFailureKind.TOOL_ERROR -> "tool-error"
            InspectionFailureKind.NOT_FOUND -> "not-found"
            InspectionFailureKind.MALFORMED_OUTPUT -> "malformed-output"
            InspectionFailureKind.MISSING_ASSET -> "missing-asset"
            InspectionFailureKind.UNSUPPORTED -> "unsupported"
        }

internal val QueryKind.cliName: String
    get() =
        when (this) {
            QueryKind.INSPECT -> "inspect"
            QueryKind.MEANING -> "meaning"
            QueryKind.VALUE -> "value"
            QueryKind.ORIGIN -> "origin"
            QueryKind.SOURCE -> "source"
            QueryKind.ENVIRONMENT_ENDPOINTS -> "environment-endpoints"
            QueryKind.PGF_KEY -> "pgf-key"
            QueryKind.DEFINITION_CATALOG -> "definition-catalog"
            QueryKind.COMPONENT_METADATA -> "component-metadata"
        }

internal val BackendFeature.cliName: String
    get() =
        when (this) {
            BackendFeature.SESSION_CATALOG -> "session-catalog"
            BackendFeature.EXACT_TEX_OPTIONS -> "exact-tex-options"
            BackendFeature.TEMPORARY_DIRECTORY -> "temporary-directory"
            BackendFeature.SHELL_ESCAPE -> "shell-escape"
        }

internal val TeXFormat.cliName: String
    get() =
        when (this) {
            TeXFormat.PLAIN -> "plain"
            TeXFormat.LATEX -> "latex"
            TeXFormat.CONTEXT -> "context"
        }

internal val TeXEngine.cliName: String
    get() =
        when (this) {
            TeXEngine.PDF -> "pdf"
            TeXEngine.LUA -> "lua"
            TeXEngine.XE -> "xe"
            TeXEngine.LUAMETATEX -> "luametatex"
        }

internal val DefinitionCatalogScope.cliName: String
    get() =
        when (this) {
            DefinitionCatalogScope.SELECTED_COMPONENTS -> "selected-components"
            DefinitionCatalogScope.SESSION -> "session"
        }

internal val DefinitionVisibility.cliName: String
    get() =
        when (this) {
            DefinitionVisibility.USER_LEVEL -> "user"
            DefinitionVisibility.COMPLETE -> "complete"
        }

internal val DefinitionCatalogDetail.cliName: String
    get() =
        when (this) {
            DefinitionCatalogDetail.NAMES -> "names"
            DefinitionCatalogDetail.MEANINGS -> "meanings"
            DefinitionCatalogDetail.FULL -> "full"
        }

internal val PGFKeyMode.cliName: String
    get() =
        when (this) {
            PGFKeyMode.COMMON -> "common"
            PGFKeyMode.EXACT -> "exact"
        }

internal val ComponentKind.cliName: String
    get() =
        when (this) {
            ComponentKind.PACKAGE -> "package"
            ComponentKind.CLASS -> "class"
            ComponentKind.PRODUCT -> "product"
            ComponentKind.COMPONENT -> "component"
        }
