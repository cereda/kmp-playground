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
        assertEquals("/xdg/config", faces.config.base)
        assertEquals("/xdg/data", faces.data.base)
        assertEquals("/xdg/cache", faces.cache.base)
        assertEquals("/xdg/state", faces.state.base)
    }

    @Test
    fun `the XDG layout falls back to the home's dot-directories`() {
        val faces =
            xdgFaces(
                environment("HOME" to "/home/user"),
                "/",
            )
        assertEquals("/home/user", faces.home)
        assertEquals("/home/user/.config", faces.config.base)
        assertEquals("/home/user/.local/share", faces.data.base)
        assertEquals("/home/user/.cache", faces.cache.base)
        assertEquals("/home/user/.local/state", faces.state.base)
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
        assertEquals("/home/user/.config", faces.config.base)
        assertEquals("/home/user/.cache", faces.cache.base)
    }

    @Test
    fun `the XDG layout without a home answers only the overrides`() {
        val faces =
            xdgFaces(
                environment("XDG_DATA_HOME" to "/xdg/data"),
                "/",
            )
        assertNull(faces.home)
        assertNull(faces.config.base)
        assertEquals("/xdg/data", faces.data.base)
        assertNull(faces.cache.base)
    }

    @Test
    fun `the XDG layout keeps no subdirectory of its own`() {
        val faces =
            xdgFaces(
                environment("HOME" to "/home/user"),
                "/",
            )
        assertEquals("", faces.config.subdirectory)
        assertEquals("", faces.data.subdirectory)
        assertEquals("", faces.cache.subdirectory)
        assertEquals("", faces.state.subdirectory)
    }

    @Test
    fun `the Apple layout lives under the Library's house`() {
        val faces =
            appleFaces(
                environment("HOME" to "/Users/user"),
                "/",
            )
        assertEquals("/Users/user", faces.home)
        assertEquals("/Users/user/Library/Preferences", faces.config.base)
        assertEquals("/Users/user/Library/Application Support", faces.data.base)
        assertEquals("/Users/user/Library/Caches", faces.cache.base)
        assertEquals("/Users/user/Library/Saved Application State", faces.state.base)
    }

    @Test
    fun `the Apple layout keeps no subdirectory of its own`() {
        val faces =
            appleFaces(
                environment("HOME" to "/Users/user"),
                "/",
            )
        assertEquals("", faces.cache.subdirectory)
        assertEquals("", faces.state.subdirectory)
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
        assertEquals("C:\\Users\\user\\AppData\\Roaming", faces.config.base)
        assertEquals("C:\\Users\\user\\AppData\\Local", faces.data.base)
        assertEquals("C:\\Users\\user\\AppData\\Local", faces.cache.base)
        assertEquals("C:\\Users\\user\\AppData\\Local", faces.state.base)
    }

    @Test
    fun `the Windows layout tucks the cache and the state away`() {
        val faces =
            windowsFaces(
                environment(
                    "USERPROFILE" to "C:\\Users\\user",
                    "APPDATA" to "C:\\Users\\user\\AppData\\Roaming",
                    "LOCALAPPDATA" to "C:\\Users\\user\\AppData\\Local",
                ),
            )
        assertEquals("", faces.config.subdirectory)
        assertEquals("", faces.data.subdirectory)
        assertEquals("Cache", faces.cache.subdirectory)
        assertEquals("State", faces.state.subdirectory)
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
        assertEquals("C:\\Users\\user\\AppData\\Roaming", faces.config.base)
        assertNull(faces.data.base)
    }

    @Test
    fun `the Windows layout without a home answers only the variables`() {
        val faces =
            windowsFaces(
                environment("APPDATA" to "C:\\Users\\user\\AppData\\Roaming"),
            )
        assertNull(faces.home)
        assertEquals("C:\\Users\\user\\AppData\\Roaming", faces.config.base)
        assertNull(faces.cache.base)
    }
}
