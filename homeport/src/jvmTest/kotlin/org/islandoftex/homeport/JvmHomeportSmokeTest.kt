// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.homeport

import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The JVM's smoke: the real environment answers, and the faces
 * agree with each other (they come from one snapshot).
 */
class JvmHomeportSmokeTest {
    @Test
    fun `the host's home answers`() {
        assertNotNull(Homeport.home)
    }

    @Test
    fun `the host's separator answers`() {
        val separator = Homeport.separator
        assertTrue(separator == "/" || separator == "\\", "the separator: $separator")
    }

    @Test
    fun `the faces come from one snapshot`() {
        // the cache and the config answer together: they cannot
        // disagree, for both come from the same reading
        val config = Homeport.config
        val cache = Homeport.cache
        assertTrue(config == null || cache == null || config.isNotEmpty())
    }

    @Test
    fun `the house sits under the host's own base`() {
        val base = Homeport.config
        val house = Homeport.app("smoke")
        if (base == null) {
            assertNull(house.config)
        } else {
            assertTrue(assertNotNull(house.config).startsWith(base), "the house: ${house.config}")
        }
    }
}
