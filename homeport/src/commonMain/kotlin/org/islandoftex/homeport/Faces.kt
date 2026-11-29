// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.homeport

/**
 * One face's own shape: the base directory the platform keeps that
 * purpose in, and the subdirectory the platform's own layout tucks
 * under the application's own folder (Windows keeps its cache and
 * its state in one folder of their own).
 *
 * @property base the platform's own base directory
 * @property subdirectory the platform's own subdirectory, when the
 * layout has one
 */
internal class Face(
    val base: String?,
    val subdirectory: String = "",
) {
    /**
     * The application's own face: the base, the namespace's folder
     * (when there is one), the application's own name and the
     * platform's own subdirectory.
     *
     * @param separator the path separator the layout spells with
     * @param namespace the vendor's own folder, when there is one
     * @param name the application's own name
     * @return the application's own face; null when the platform
     * cannot speak the base
     */
    fun appPath(
        separator: String,
        namespace: String?,
        name: String,
    ): String? {
        val root = base ?: return null
        val vendor = namespace.orEmpty()
        return if (subdirectory.isEmpty()) {
            join(separator, root, vendor, name)
        } else {
            join(separator, root, vendor, name, subdirectory)
        }
    }
}

/**
 * The faces' own bundle: the home directory and the four beside it,
 * read from one environment snapshot (the faces agree — they speak
 * the same moment).
 *
 * @property home the user's home directory
 * @property config the configuration's face
 * @property data the data's face
 * @property cache the cache's face
 * @property state the state's face
 */
internal class Faces(
    val home: String?,
    val config: Face,
    val data: Face,
    val cache: Face,
    val state: Face,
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
 * The platform's own faces: the home and the four beside it, as the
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
        config = Face(environment.override("XDG_CONFIG_HOME") ?: home?.let { join(separator, it, ".config") }),
        data = Face(environment.override("XDG_DATA_HOME") ?: home?.let { join(separator, it, ".local", "share") }),
        cache = Face(environment.override("XDG_CACHE_HOME") ?: home?.let { join(separator, it, ".cache") }),
        state = Face(environment.override("XDG_STATE_HOME") ?: home?.let { join(separator, it, ".local", "state") }),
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
    return Faces(
        home = home,
        config = Face(home?.let { join(separator, it, "Library", "Preferences") }),
        data = Face(home?.let { join(separator, it, "Library", "Application Support") }),
        cache = Face(home?.let { join(separator, it, "Library", "Caches") }),
        state = Face(home?.let { join(separator, it, "Library", "Saved Application State") }),
    )
}

/**
 * The Windows layout's own faces: the roaming variable keeps the
 * configuration, the local one keeps the data, the cache and the
 * state — the last two in a subdirectory of the application's own
 * folder, for Windows keeps them all in one place.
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
        config = Face(roaming),
        data = Face(local),
        cache = Face(local, "Cache"),
        state = Face(local, "State"),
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
