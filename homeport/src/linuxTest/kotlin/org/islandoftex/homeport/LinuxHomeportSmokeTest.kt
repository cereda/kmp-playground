// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.homeport

import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The Linux tier's smoke: the real environment answers, and the
 * XDG's own variables speak their own spellings.
 */
class LinuxHomeportSmokeTest {
    @Test
    fun `the host's home answers`() {
        assertNotNull(Homeport.home)
    }

    @Test
    fun `the separator is the slash`() {
        assertTrue(Homeport.separator == "/", "the separator: ${Homeport.separator}")
    }

    @Test
    fun `the XDG's own directories answer`() {
        val config = Homeport.config
        val cache = Homeport.cache
        assertTrue(config == null || config.isNotEmpty())
        assertTrue(cache == null || cache.isNotEmpty())
    }

    @Test
    fun `the house sits under the XDG's own base`() {
        val base = Homeport.cache
        val house = Homeport.app("smoke")
        val cache = house.cache
        assertTrue(
            base == null || cache == null || cache.startsWith(base),
            "the house: $cache",
        )
    }
}
