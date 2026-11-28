// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.homeport

/**
 * The platform's own directories: the user's home and the five
 * beside it — the configuration's, the data's (twice: the roaming
 * kind and the machine's own), the cache's and the state's.
 *
 * Every face answers in the platform's own spelling, as a plain
 * string (the path type is the caller's business), and every face
 * honors the platform's own environment override. A face the
 * environment cannot speak answers null — the language's own idiom
 * for absence.
 *
 * The faces read the environment once, at the first ask, and answer
 * from that snapshot: the six faces always agree.
 */
public object Homeport {
    /**
     * The user's home directory: `$HOME` on the unix-likes,
     * `%USERPROFILE%` on Windows (its two-part spelling answers
     * when the whole one cannot). Null when the environment cannot
     * speak it.
     */
    public val homeDirectory: String? get() = faces.home

    /**
     * The configuration's directory: the XDG's own variable on
     * Linux, the Library's `Preferences` on macOS, the roaming
     * `%APPDATA%` on Windows.
     */
    public val configDirectory: String? get() = faces.config

    /**
     * The data's directory, the roaming kind: the XDG's own
     * variable on Linux, the Library's `Application Support` on
     * macOS, the roaming `%APPDATA%` on Windows.
     */
    public val dataDirectory: String? get() = faces.data

    /**
     * The data's directory, the machine's own kind: the XDG's own
     * variable on Linux, the Library's `Application Support` on
     * macOS, the `%LOCALAPPDATA%` on Windows.
     */
    public val dataLocalDirectory: String? get() = faces.dataLocal

    /**
     * The cache's directory: the XDG's own variable on Linux, the
     * Library's `Caches` on macOS, the `%LOCALAPPDATA%` on
     * Windows.
     */
    public val cacheDirectory: String? get() = faces.cache

    /**
     * The state's directory: the XDG's own variable on Linux, the
     * Library's `Saved Application State` on macOS, the
     * `%LOCALAPPDATA%` on Windows.
     */
    public val stateDirectory: String? get() = faces.state

    /**
     * The platform's own path separator: the slash on the
     * unix-likes, the backslash on Windows.
     */
    public val separator: String get() = platformSeparator()

    /**
     * Joins the parts with the platform's own separator: the empty
     * parts drop out, and a part's own surrounding separators give
     * way (the root's own face — a part of separators alone —
     * stays). The first part keeps its own leading separator, so
     * an absolute path stays absolute.
     *
     * @param parts the path's own pieces
     * @return the path the pieces spell
     */
    public fun join(vararg parts: String): String = join(platformSeparator(), *parts)

    /**
     * The faces' own snapshot: the environment speaks once, and the
     * six faces answer from that moment.
     */
    private val faces: Faces by lazy { readFaces(systemEnvironment()) }
}
