// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.homeport

/**
 * The JVM's own environment: the variables the JVM hands over.
 */
internal actual fun systemEnvironment(): EnvironmentReader = EnvironmentReader { name -> System.getenv(name) }

/**
 * The JVM's own separator: the host's own file separator.
 */
internal actual fun platformSeparator(): String = System.getProperty("file.separator") ?: "/"

/**
 * The JVM's own faces: the host's own layout — the JVM runs
 * everywhere, so the host's own name picks the face.
 */
internal actual fun readFaces(environment: EnvironmentReader): Faces {
    val host = System.getProperty("os.name").orEmpty().lowercase()
    return when {
        host.contains("win") -> windowsFaces(environment)
        host.contains("mac") || host.contains("darwin") -> appleFaces(environment, platformSeparator())
        else -> xdgFaces(environment, platformSeparator())
    }
}
