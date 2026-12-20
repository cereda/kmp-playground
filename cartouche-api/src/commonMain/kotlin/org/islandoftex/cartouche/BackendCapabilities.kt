// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche

/** Optional capabilities beyond the core query kinds. */
public enum class BackendFeature {
    /** The backend can collect definitions throughout the session. */
    SESSION_CATALOG,

    /** The backend preserves each supplied TeX argument exactly. */
    EXACT_TEX_OPTIONS,

    /** The backend honors a separate temporary directory. */
    TEMPORARY_DIRECTORY,

    /** The backend can enable TeX shell escape. */
    SHELL_ESCAPE,
}

/**
 * A backend's machine-readable capability description.
 *
 * @property backendName the backend's stable name.
 * @property backendVersion the backend implementation's version.
 * @property available whether the backend can currently be reached.
 * @property formats the supported macro languages.
 * @property engines the supported TeX engines.
 * @property queries the supported query kinds.
 * @property features optional capabilities beyond the core query kinds.
 */
public data class BackendCapabilities(
    public val backendName: String,
    public val backendVersion: String,
    public val available: Boolean,
    public val formats: Set<TeXFormat>,
    public val engines: Set<TeXEngine>,
    public val queries: Set<QueryKind>,
    public val features: Set<BackendFeature>,
)
