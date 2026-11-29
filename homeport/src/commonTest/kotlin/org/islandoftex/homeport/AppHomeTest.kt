// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.homeport

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/**
 * The house's own proofs: the application's own face sits under the
 * platform's own base, the namespace's folder sits above the
 * application's own name, and the segments' face sits below them.
 */
class AppHomeTest {
    /**
     * The fake's own face: a map of variables, and the reader that
     * speaks it.
     */
    private fun environment(vararg variables: Pair<String, String>): EnvironmentReader {
        val table = variables.toMap()
        return EnvironmentReader { name -> table[name] }
    }

    /**
     * The XDG's own faces, with a fake home.
     */
    private fun xdg(): Faces =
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

    @Test
    fun `the house answers its own name and namespace`() {
        val house = AppHome("acme", null, xdg(), "/")
        assertEquals("acme", house.name)
        assertNull(house.namespace)
    }

    @Test
    fun `the house sits under the platform's own bases`() {
        val house = AppHome("acme", null, xdg(), "/")
        assertEquals("/xdg/config/acme", house.config)
        assertEquals("/xdg/data/acme", house.data)
        assertEquals("/xdg/cache/acme", house.cache)
        assertEquals("/xdg/state/acme", house.state)
    }

    @Test
    fun `the namespace's folder sits above the application's own name`() {
        val house = AppHome("acme", "IoT", xdg(), "/")
        assertEquals("IoT", house.namespace)
        assertEquals("/xdg/config/IoT/acme", house.config)
        assertEquals("/xdg/data/IoT/acme", house.data)
        assertEquals("/xdg/cache/IoT/acme", house.cache)
        assertEquals("/xdg/state/IoT/acme", house.state)
    }

    @Test
    fun `the house falls back to the home's dot-directories`() {
        val faces =
            xdgFaces(
                environment("HOME" to "/home/user"),
                "/",
            )
        val house = AppHome("acme", null, faces, "/")
        assertEquals("/home/user/.config/acme", house.config)
        assertEquals("/home/user/.local/share/acme", house.data)
        assertEquals("/home/user/.cache/acme", house.cache)
        assertEquals("/home/user/.local/state/acme", house.state)
    }

    @Test
    fun `the segments sit below the house`() {
        val house = AppHome("acme", null, xdg(), "/")
        assertEquals("/xdg/config/acme/themes/v1", house.config("themes", "v1"))
        assertEquals("/xdg/data/acme/library.db", house.data("library.db"))
        assertEquals("/xdg/cache/acme/index", house.cache("index"))
        assertEquals("/xdg/state/acme/history", house.state("history"))
    }

    @Test
    fun `the empty segments drop out`() {
        val house = AppHome("acme", null, xdg(), "/")
        assertEquals("/xdg/config/acme/themes", house.config("", "themes"))
        assertEquals("/xdg/config/acme", house.config())
    }

    @Test
    fun `the Apple house sits under the Library's house`() {
        val faces =
            appleFaces(
                environment("HOME" to "/Users/user"),
                "/",
            )
        val house = AppHome("acme", null, faces, "/")
        assertEquals("/Users/user/Library/Preferences/acme", house.config)
        assertEquals("/Users/user/Library/Application Support/acme", house.data)
        assertEquals("/Users/user/Library/Caches/acme", house.cache)
        assertEquals("/Users/user/Library/Saved Application State/acme", house.state)
    }

    @Test
    fun `the Windows house splits the roaming and the local`() {
        val faces =
            windowsFaces(
                environment(
                    "USERPROFILE" to "C:\\Users\\user",
                    "APPDATA" to "C:\\Users\\user\\AppData\\Roaming",
                    "LOCALAPPDATA" to "C:\\Users\\user\\AppData\\Local",
                ),
            )
        val house = AppHome("acme", null, faces, "\\")
        assertEquals("C:\\Users\\user\\AppData\\Roaming\\acme", house.config)
        assertEquals("C:\\Users\\user\\AppData\\Local\\acme", house.data)
        assertEquals("C:\\Users\\user\\AppData\\Local\\acme\\Cache", house.cache)
        assertEquals("C:\\Users\\user\\AppData\\Local\\acme\\State", house.state)
    }

    @Test
    fun `the Windows house keeps the namespace's folder above`() {
        val faces =
            windowsFaces(
                environment(
                    "USERPROFILE" to "C:\\Users\\user",
                    "APPDATA" to "C:\\Users\\user\\AppData\\Roaming",
                    "LOCALAPPDATA" to "C:\\Users\\user\\AppData\\Local",
                ),
            )
        val house = AppHome("acme", "IoT", faces, "\\")
        assertEquals("C:\\Users\\user\\AppData\\Roaming\\IoT\\acme", house.config)
        assertEquals("C:\\Users\\user\\AppData\\Local\\IoT\\acme", house.data)
        assertEquals("C:\\Users\\user\\AppData\\Local\\IoT\\acme\\Cache", house.cache)
        assertEquals("C:\\Users\\user\\AppData\\Local\\IoT\\acme\\State", house.state)
    }

    @Test
    fun `the Windows segments speak the backslash`() {
        val faces =
            windowsFaces(
                environment(
                    "USERPROFILE" to "C:\\Users\\user",
                    "LOCALAPPDATA" to "C:\\Users\\user\\AppData\\Local",
                ),
            )
        val house = AppHome("acme", null, faces, "\\")
        assertEquals("C:\\Users\\user\\AppData\\Local\\acme\\Cache\\themes\\v1", house.cache("themes", "v1"))
    }

    @Test
    fun `the house without a base answers nothing`() {
        val faces =
            xdgFaces(
                environment("XDG_CONFIG_HOME" to "/xdg/config"),
                "/",
            )
        val house = AppHome("acme", null, faces, "/")
        assertEquals("/xdg/config/acme", house.config)
        assertNull(house.data)
        assertNull(house.cache)
        assertNull(house.state)
        assertNull(house.cache("themes"))
    }

    @Test
    fun `the blank name is refused`() {
        assertFailsWith<IllegalArgumentException> { Homeport.app("  ") }
        assertFailsWith<IllegalArgumentException> { Homeport.app("") }
    }

    @Test
    fun `the blank namespace is refused`() {
        assertFailsWith<IllegalArgumentException> { Homeport.app("acme", "  ") }
        assertFailsWith<IllegalArgumentException> { Homeport.app("acme", "") }
    }

    @Test
    fun `the namespace can be named`() {
        val named = Homeport.app("acme", namespace = "IoT")
        val positional = Homeport.app("acme", "IoT")
        assertEquals("IoT", named.namespace)
        assertEquals(positional.namespace, named.namespace)
    }
}
