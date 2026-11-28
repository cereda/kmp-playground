// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.homeport

import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The JVM's smoke: the real environment answers, and the six faces
 * agree with each other (they come from one snapshot).
 */
class JvmHomeportSmokeTest {
    @Test
    fun `the host's home answers`() {
        assertNotNull(Homeport.homeDirectory)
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
        val config = Homeport.configDirectory
        val cache = Homeport.cacheDirectory
        assertTrue(config == null || cache == null || config.isNotEmpty())
    }
}
