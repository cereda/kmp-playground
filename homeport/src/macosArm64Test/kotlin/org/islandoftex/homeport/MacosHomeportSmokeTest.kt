// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.homeport

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The macOS tier's smoke: the real environment answers, and the
 * Library's house stands under the home.
 */
class MacosHomeportSmokeTest {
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
    fun `the configuration lives in the Library's house`() {
        val home = assertNotNull(environment.read("HOME"))
        assertEquals("$home/Library/Preferences", Homeport.config)
    }

    @Test
    fun `the data lives in the Library's house`() {
        val home = assertNotNull(environment.read("HOME"))
        assertEquals("$home/Library/Application Support", Homeport.data)
    }

    @Test
    fun `the cache lives in the Library's house`() {
        val home = assertNotNull(environment.read("HOME"))
        assertEquals("$home/Library/Caches", Homeport.cache)
    }

    @Test
    fun `the state lives in the Library's house`() {
        val home = assertNotNull(environment.read("HOME"))
        assertEquals("$home/Library/Saved Application State", Homeport.state)
    }

    @Test
    fun `the house answers the Library's own spelling`() {
        val base = assertNotNull(Homeport.data)
        assertEquals("$base/acme", Homeport.app("acme").data)
        assertEquals("$base/IoT/acme", Homeport.app("acme", "IoT").data)
    }

    @Test
    fun `the house's cache lives in the Library's house`() {
        val base = assertNotNull(Homeport.cache)
        assertEquals("$base/acme", Homeport.app("acme").cache)
        assertEquals("$base/acme/themes", Homeport.app("acme").cache("themes"))
    }
}
