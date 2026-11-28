// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.homeport

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * The layout proofs: each platform's own face, read from a fake
 * environment (the library reads the real one; the proofs read their
 * own).
 */
class FacesTest {
    /**
     * The fake's own face: a map of variables, and the reader that
     * speaks it.
     */
    private fun environment(vararg variables: Pair<String, String>): EnvironmentReader {
        val table = variables.toMap()
        return EnvironmentReader { name -> table[name] }
    }

    @Test
    fun `the XDG layout honors its own variables`() {
        val faces =
            xdgFaces(
                environment(
                    "HOME" to "/home/user",
                    "XDG_CONFIG_HOME" to "/xdg/config",
                    "XDG_DATA_HOME" to "/xdg/data",
                    "XDG_CACHE_HOME" to "/xdg/cache",
                    "XDG_STATE_HOME" to "/xdg/state",
                ),
                "/",
            )
        assertEquals("/home/user", faces.home)
        assertEquals("/xdg/config", faces.config)
        assertEquals("/xdg/data", faces.data)
        assertEquals("/xdg/data", faces.dataLocal)
        assertEquals("/xdg/cache", faces.cache)
        assertEquals("/xdg/state", faces.state)
    }

    @Test
    fun `the XDG layout falls back to the home's dot-directories`() {
        val faces =
            xdgFaces(
                environment("HOME" to "/home/user"),
                "/",
            )
        assertEquals("/home/user", faces.home)
        assertEquals("/home/user/.config", faces.config)
        assertEquals("/home/user/.local/share", faces.data)
        assertEquals("/home/user/.local/share", faces.dataLocal)
        assertEquals("/home/user/.cache", faces.cache)
        assertEquals("/home/user/.local/state", faces.state)
    }

    @Test
    fun `the XDG layout treats the empty variable as unset`() {
        val faces =
            xdgFaces(
                environment(
                    "HOME" to "/home/user",
                    "XDG_CONFIG_HOME" to "",
                    "XDG_CACHE_HOME" to "",
                ),
                "/",
            )
        assertEquals("/home/user/.config", faces.config)
        assertEquals("/home/user/.cache", faces.cache)
    }

    @Test
    fun `the XDG layout without a home answers only the overrides`() {
        val faces =
            xdgFaces(
                environment("XDG_DATA_HOME" to "/xdg/data"),
                "/",
            )
        assertNull(faces.home)
        assertNull(faces.config)
        assertEquals("/xdg/data", faces.data)
        assertNull(faces.cache)
    }

    @Test
    fun `the Apple layout lives under the Library's house`() {
        val faces =
            appleFaces(
                environment("HOME" to "/Users/user"),
                "/",
            )
        assertEquals("/Users/user", faces.home)
        assertEquals("/Users/user/Library/Preferences", faces.config)
        assertEquals("/Users/user/Library/Application Support", faces.data)
        assertEquals("/Users/user/Library/Application Support", faces.dataLocal)
        assertEquals("/Users/user/Library/Caches", faces.cache)
        assertEquals("/Users/user/Library/Saved Application State", faces.state)
    }

    @Test
    fun `the Windows layout splits the roaming and the local`() {
        val faces =
            windowsFaces(
                environment(
                    "USERPROFILE" to "C:\\Users\\user",
                    "APPDATA" to "C:\\Users\\user\\AppData\\Roaming",
                    "LOCALAPPDATA" to "C:\\Users\\user\\AppData\\Local",
                ),
            )
        assertEquals("C:\\Users\\user", faces.home)
        assertEquals("C:\\Users\\user\\AppData\\Roaming", faces.config)
        assertEquals("C:\\Users\\user\\AppData\\Roaming", faces.data)
        assertEquals("C:\\Users\\user\\AppData\\Local", faces.dataLocal)
        assertEquals("C:\\Users\\user\\AppData\\Local", faces.cache)
        assertEquals("C:\\Users\\user\\AppData\\Local", faces.state)
    }

    @Test
    fun `the Windows layout spells the home in two parts when it must`() {
        val faces =
            windowsFaces(
                environment(
                    "HOMEDRIVE" to "C:",
                    "HOMEPATH" to "\\Users\\user",
                    "APPDATA" to "C:\\Users\\user\\AppData\\Roaming",
                ),
            )
        assertEquals("C:\\Users\\user", faces.home)
        assertEquals("C:\\Users\\user\\AppData\\Roaming", faces.config)
        assertNull(faces.dataLocal)
    }

    @Test
    fun `the Windows layout without a home answers only the variables`() {
        val faces =
            windowsFaces(
                environment("APPDATA" to "C:\\Users\\user\\AppData\\Roaming"),
            )
        assertNull(faces.home)
        assertEquals("C:\\Users\\user\\AppData\\Roaming", faces.config)
        assertNull(faces.cache)
    }
}
