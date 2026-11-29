// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.homeport

/**
 * The platform's own directories: the user's home and the four
 * beside it — the configuration's, the data's, the cache's and the
 * state's.
 *
 * Every face answers in the platform's own spelling, as a plain
 * string (the path type is the caller's business), and every face
 * honors its platform's own environment override. A face the
 * environment cannot speak answers null — the language's own idiom
 * for absence, never a blank string or a half-built path.
 *
 * The faces read the environment once, at the first ask, and answer
 * from that snapshot: the faces always agree with each other, and an
 * application's own house ([app]) is built from that very same
 * snapshot.
 */
public object Homeport {
    /**
     * The user's home directory: `$HOME` on the unix-likes,
     * `%USERPROFILE%` on Windows (its two-part spelling answers
     * when the whole one cannot). Null when the environment cannot
     * speak it.
     */
    public val home: String? get() = faces.home

    /**
     * The configuration's directory: the XDG's own variable on
     * Linux, the Library's `Preferences` on macOS, the roaming
     * `%APPDATA%` on Windows.
     */
    public val config: String? get() = faces.config.base

    /**
     * The data's directory: the XDG's own variable on Linux, the
     * Library's `Application Support` on macOS, the
     * `%LOCALAPPDATA%` on Windows.
     */
    public val data: String? get() = faces.data.base

    /**
     * The cache's directory: the XDG's own variable on Linux, the
     * Library's `Caches` on macOS, the `%LOCALAPPDATA%` on Windows.
     */
    public val cache: String? get() = faces.cache.base

    /**
     * The state's directory: the XDG's own variable on Linux, the
     * Library's `Saved Application State` on macOS, the
     * `%LOCALAPPDATA%` on Windows.
     */
    public val state: String? get() = faces.state.base

    /**
     * The platform's own path separator: the slash on the
     * unix-likes, the backslash on Windows. It is the platform's own
     * spelling, the one its path grammar and its file APIs are
     * described in.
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
     * The application's own house: the four directories the platform
     * keeps for it, under its own name.
     *
     * @param name the application's own name
     * @return the application's own house
     * @throws IllegalArgumentException when the name is blank
     */
    public fun app(name: String): AppHome {
        require(name.isNotBlank()) { "the application's name cannot be blank" }
        return AppHome(name, null, faces, platformSeparator())
    }

    /**
     * The application's own house, inside a vendor's own folder: the
     * namespace's folder sits above the application's own name, on
     * every platform alike.
     *
     * @param name the application's own name
     * @param namespace the vendor's own folder
     * @return the application's own house
     * @throws IllegalArgumentException when the name or the
     * namespace is blank
     */
    public fun app(
        name: String,
        namespace: String,
    ): AppHome {
        require(name.isNotBlank()) { "the application's name cannot be blank" }
        require(namespace.isNotBlank()) { "the namespace cannot be blank" }
        return AppHome(name, namespace, faces, platformSeparator())
    }

    /**
     * The faces' own snapshot: the environment speaks once, and the
     * faces answer from that moment.
     */
    private val faces: Faces by lazy { readFaces(systemEnvironment()) }
}
