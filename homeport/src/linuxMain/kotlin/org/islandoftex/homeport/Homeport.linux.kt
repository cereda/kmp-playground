// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.homeport

/**
 * The POSIX faces' own face: the XDG layout's own spelling. The
 * macOS tier earns its own (the Library's house), so this face
 * belongs to the Linux tier alone.
 */
internal actual fun readFaces(environment: EnvironmentReader): Faces = xdgFaces(environment, platformSeparator())
