// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.homeport

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The Win32 tier's smoke: the real environment answers, and the
 * roaming and the local variables speak their own spellings.
 */
class WindowsHomeportSmokeTest {
    /**
     * The environment's own reading: the variables the tier itself
     * reads.
     */
    private val environment = systemEnvironment()

    /**
     * The variable's own value, when it speaks (the empty value is
     * no value at all).
     */
    private fun variable(name: String): String? = environment.read(name)?.takeUnless { it.isEmpty() }

    @Test
    fun `the host's home answers`() {
        assertNotNull(Homeport.home)
    }

    @Test
    fun `the separator is the backslash`() {
        assertTrue(Homeport.separator == "\\", "the separator: ${Homeport.separator}")
    }

    @Test
    fun `the home answers the user's own profile`() {
        val profile = variable("USERPROFILE")
        if (profile != null) {
            assertEquals(profile, Homeport.home)
        } else {
            val drive = assertNotNull(variable("HOMEDRIVE"))
            val path = assertNotNull(variable("HOMEPATH"))
            assertEquals(drive + path, Homeport.home)
        }
    }

    @Test
    fun `the roaming variable keeps the configuration`() {
        assertEquals(variable("APPDATA"), Homeport.config)
    }

    @Test
    fun `the local variable keeps the data and the cache and the state`() {
        val local = variable("LOCALAPPDATA")
        assertEquals(local, Homeport.data)
        assertEquals(local, Homeport.cache)
        assertEquals(local, Homeport.state)
    }

    @Test
    fun `the house keeps the namespace's folder above`() {
        val local = variable("LOCALAPPDATA")
        val house = Homeport.app("acme", "IoT")
        assertEquals(local?.let { "$it\\IoT\\acme" }, house.data)
        assertEquals(local?.let { "$it\\IoT\\acme\\Cache" }, house.cache)
        assertEquals(local?.let { "$it\\IoT\\acme\\State" }, house.state)
    }

    @Test
    fun `the roaming house keeps the configuration`() {
        val roaming = variable("APPDATA")
        val house = Homeport.app("acme", "IoT")
        assertEquals(roaming?.let { "$it\\IoT\\acme" }, house.config)
    }

    @Test
    fun `the house's cache lives in its own folder`() {
        val local = variable("LOCALAPPDATA")
        val house = Homeport.app("acme")
        assertEquals(local?.let { "$it\\acme\\Cache" }, house.cache)
        assertEquals(local?.let { "$it\\acme\\Cache\\themes" }, house.cache("themes"))
    }
}
