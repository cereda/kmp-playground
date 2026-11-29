// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.homeport

/**
 * One application's own house: the four directories the platform
 * keeps for it — the configuration's, the data's, the cache's and
 * the state's — each in the platform's own spelling, each under the
 * platform's own base.
 *
 * The house is built from the very same environment snapshot the
 * platform's own faces answer from: the two can never disagree. A
 * face the environment cannot speak answers null — the language's
 * own idiom for absence.
 *
 * Every face is both a property (the directory itself) and a
 * function (that same directory, plus the given segments): the
 * property says where the purpose lives, the function says where
 * this particular thing inside it lives.
 *
 * @property name the application's own name
 * @property namespace the vendor's own folder, when there is one
 */
public class AppHome internal constructor(
    public val name: String,
    public val namespace: String?,
    private val faces: Faces,
    private val separator: String,
) {
    /**
     * The application's own configuration directory: the platform's
     * configuration base, the namespace's folder (when there is
     * one), and the application's own name.
     */
    public val config: String? get() = faces.config.appPath(separator, namespace, name)

    /**
     * The application's own data directory: the platform's data
     * base, the namespace's folder (when there is one), and the
     * application's own name.
     */
    public val data: String? get() = faces.data.appPath(separator, namespace, name)

    /**
     * The application's own cache directory: the platform's cache
     * base, the namespace's folder (when there is one), and the
     * application's own name.
     */
    public val cache: String? get() = faces.cache.appPath(separator, namespace, name)

    /**
     * The application's own state directory: the platform's state
     * base, the namespace's folder (when there is one), and the
     * application's own name.
     */
    public val state: String? get() = faces.state.appPath(separator, namespace, name)

    /**
     * The application's own configuration directory, plus the given
     * segments: the empty segments drop out.
     *
     * @param segments the pieces inside the directory
     * @return the path the segments spell
     */
    public fun config(vararg segments: String): String? = config?.let { join(separator, it, *segments) }

    /**
     * The application's own data directory, plus the given segments:
     * the empty segments drop out.
     *
     * @param segments the pieces inside the directory
     * @return the path the segments spell
     */
    public fun data(vararg segments: String): String? = data?.let { join(separator, it, *segments) }

    /**
     * The application's own cache directory, plus the given segments:
     * the empty segments drop out.
     *
     * @param segments the pieces inside the directory
     * @return the path the segments spell
     */
    public fun cache(vararg segments: String): String? = cache?.let { join(separator, it, *segments) }

    /**
     * The application's own state directory, plus the given segments:
     * the empty segments drop out.
     *
     * @param segments the pieces inside the directory
     * @return the path the segments spell
     */
    public fun state(vararg segments: String): String? = state?.let { join(separator, it, *segments) }
}
