// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.homeport

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The Linux tier's smoke: the real environment answers, and the
 * XDG's own variables speak their own spellings.
 */
class LinuxHomeportSmokeTest {
    /**
     * The environment's own reading: the variables the tier itself
     * reads.
     */
    private val environment = systemEnvironment()

    @Test
    fun `the host's home answers`() {
        assertNotNull(Homeport.home)
    }

    @Test
    fun `the separator is the slash`() {
        assertTrue(Homeport.separator == "/", "the separator: ${Homeport.separator}")
    }

    @Test
    fun `the home answers the environment's own`() {
        assertEquals(assertNotNull(environment.read("HOME")), Homeport.home)
    }

    @Test
    fun `the configuration answers the XDG's own variable`() {
        val home = assertNotNull(environment.read("HOME"))
        val expected = environment.read("XDG_CONFIG_HOME")?.takeUnless { it.isEmpty() } ?: "$home/.config"
        assertEquals(expected, Homeport.config)
    }

    @Test
    fun `the data answers the XDG's own variable`() {
        val home = assertNotNull(environment.read("HOME"))
        val expected = environment.read("XDG_DATA_HOME")?.takeUnless { it.isEmpty() } ?: "$home/.local/share"
        assertEquals(expected, Homeport.data)
    }

    @Test
    fun `the cache answers the XDG's own variable`() {
        val home = assertNotNull(environment.read("HOME"))
        val expected = environment.read("XDG_CACHE_HOME")?.takeUnless { it.isEmpty() } ?: "$home/.cache"
        assertEquals(expected, Homeport.cache)
    }

    @Test
    fun `the state answers the XDG's own variable`() {
        val home = assertNotNull(environment.read("HOME"))
        val expected = environment.read("XDG_STATE_HOME")?.takeUnless { it.isEmpty() } ?: "$home/.local/state"
        assertEquals(expected, Homeport.state)
    }

    @Test
    fun `the house answers the XDG's own spelling`() {
        val base = assertNotNull(Homeport.config)
        assertEquals("$base/acme", Homeport.app("acme").config)
        assertEquals("$base/IoT/acme", Homeport.app("acme", "IoT").config)
    }

    @Test
    fun `the house's cache lives under the XDG's own cache`() {
        val base = assertNotNull(Homeport.cache)
        assertEquals("$base/acme", Homeport.app("acme").cache)
        assertEquals("$base/acme/themes", Homeport.app("acme").cache("themes"))
    }
}
