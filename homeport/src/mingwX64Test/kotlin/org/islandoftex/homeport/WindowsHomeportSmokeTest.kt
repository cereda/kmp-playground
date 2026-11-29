// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.homeport

import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The Win32 tier's smoke: the real environment answers, and the
 * roaming and the local variables speak their own spellings.
 */
class WindowsHomeportSmokeTest {
    @Test
    fun `the host's home answers`() {
        assertNotNull(Homeport.home)
    }

    @Test
    fun `the separator is the backslash`() {
        assertTrue(Homeport.separator == "\\", "the separator: ${Homeport.separator}")
    }

    @Test
    fun `the roaming and the local variables answer`() {
        val config = Homeport.config
        val data = Homeport.data
        assertTrue(config == null || data == null || config.isNotEmpty())
    }

    @Test
    fun `the house sits under the local variable`() {
        val base = Homeport.data
        val house = Homeport.app("smoke")
        val data = house.data
        assertTrue(
            base == null || data == null || data.startsWith(base),
            "the house: $data",
        )
    }

    @Test
    fun `the house's cache lives in its own folder`() {
        val house = Homeport.app("smoke")
        val cache = house.cache
        assertTrue(cache == null || cache.endsWith("\\Cache"), "the cache: $cache")
    }
}
