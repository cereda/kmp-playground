// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.homeport

/**
 * The macOS faces' own face: the Library's house, under the home.
 */
internal actual fun readFaces(environment: EnvironmentReader): Faces = appleFaces(environment, platformSeparator())
