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
        assertNotNull(Homeport.homeDirectory)
    }

    @Test
    fun `the separator is the slash`() {
        assertTrue(Homeport.separator == "/", "the separator: ${Homeport.separator}")
    }

    @Test
    fun `the XDG's own directories answer`() {
        val config = Homeport.configDirectory
        val cache = Homeport.cacheDirectory
        assertTrue(config == null || config.isNotEmpty())
        assertTrue(cache == null || cache.isNotEmpty())
    }
}
