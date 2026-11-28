// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.homeport

/**
 * The faces' own bundle: the home directory and the five beside it,
 * read from one environment snapshot (the faces agree — they speak
 * the same moment).
 *
 * @property home the user's home directory
 * @property config the configuration's directory
 * @property data the data's directory (the roaming kind on Windows)
 * @property dataLocal the data's directory (the machine's own kind)
 * @property cache the cache's directory
 * @property state the state's directory
 */
internal class Faces(
    val home: String?,
    val config: String?,
    val data: String?,
    val dataLocal: String?,
    val cache: String?,
    val state: String?,
)

/**
 * The environment's own reading: the platform's reader, as the
 * library's own seam.
 */
internal expect fun systemEnvironment(): EnvironmentReader

/**
 * The platform's own path separator: the slash on the unix-likes,
 * the backslash on Windows.
 */
internal expect fun platformSeparator(): String

/**
 * The platform's own faces: the home and the five beside it, as the
 * platform spells them.
 */
internal expect fun readFaces(environment: EnvironmentReader): Faces

/**
 * The XDG layout's own faces: the base directory specification's
 * variables win, and each unset (or empty) variable falls back to
 * the home's own dot-directory.
 *
 * @param separator the path separator the layout spells with
 */
internal fun xdgFaces(
    environment: EnvironmentReader,
    separator: String,
): Faces {
    val home = environment.override("HOME")
    return Faces(
        home = home,
        config = environment.override("XDG_CONFIG_HOME") ?: home?.let { join(separator, it, ".config") },
        data = environment.override("XDG_DATA_HOME") ?: home?.let { join(separator, it, ".local", "share") },
        dataLocal = environment.override("XDG_DATA_HOME") ?: home?.let { join(separator, it, ".local", "share") },
        cache = environment.override("XDG_CACHE_HOME") ?: home?.let { join(separator, it, ".cache") },
        state = environment.override("XDG_STATE_HOME") ?: home?.let { join(separator, it, ".local", "state") },
    )
}

/**
 * The Apple layout's own faces: the Library's house, under the home.
 *
 * @param separator the path separator the layout spells with
 */
internal fun appleFaces(
    environment: EnvironmentReader,
    separator: String,
): Faces {
    val home = environment.override("HOME")
    val preferences = home?.let { join(separator, it, "Library", "Preferences") }
    val support = home?.let { join(separator, it, "Library", "Application Support") }
    val caches = home?.let { join(separator, it, "Library", "Caches") }
    val saved = home?.let { join(separator, it, "Library", "Saved Application State") }
    return Faces(
        home = home,
        config = preferences,
        data = support,
        dataLocal = support,
        cache = caches,
        state = saved,
    )
}

/**
 * The Windows layout's own faces: the roaming and the local
 * variables, with the home's own two spellings as the fallback.
 */
internal fun windowsFaces(environment: EnvironmentReader): Faces {
    val home =
        environment.override("USERPROFILE")
            ?: environment.override("HOMEDRIVE")?.let { drive ->
                environment.override("HOMEPATH")?.let { path -> drive + path }
            }
    val roaming = environment.override("APPDATA")
    val local = environment.override("LOCALAPPDATA")
    return Faces(
        home = home,
        config = roaming,
        data = roaming,
        dataLocal = local,
        cache = local,
        state = local,
    )
}

/**
 * The override's own face: the variable's value, when it speaks
 * (the empty value is no value at all — the base directory
 * specification's own law).
 */
internal fun EnvironmentReader.override(name: String): String? = read(name)?.takeUnless { it.isEmpty() }

/**
 * The join's own face: the parts meet with the platform's
 * separator. The empty parts drop out; a part's own surrounding
 * separators give way (the root's own face — a part of separators
 * alone — stays); the first part keeps its own leading separator
 * (the absolute path's face).
 */
internal fun join(
    separator: String,
    vararg parts: String,
): String =
    parts
        .filter { it.isNotEmpty() }
        .fold(StringBuilder()) { builder, part ->
            val leading = part.takeWhile { it == separator[0] }
            val body = part.trim(separator[0])
            when {
                // the root's own face: the separators alone
                body.isEmpty() -> {
                    if (builder.isEmpty()) {
                        builder.append(separator)
                    }
                    builder
                }

                // the first part keeps its own leading separator
                builder.isEmpty() -> {
                    builder.append(leading).append(body)
                }

                else -> {
                    if (!builder.endsWith(separator)) {
                        builder.append(separator)
                    }
                    builder.append(body)
                }
            }
        }.toString()
