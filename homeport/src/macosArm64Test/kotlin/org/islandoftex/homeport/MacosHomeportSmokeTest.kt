// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.homeport

import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The macOS tier's smoke: the real environment answers, and the
 * Library's house stands under the home.
 */
class MacosHomeportSmokeTest {
    @Test
    fun `the host's home answers`() {
        assertNotNull(Homeport.homeDirectory)
    }

    @Test
    fun `the separator is the slash`() {
        assertTrue(Homeport.separator == "/", "the separator: ${Homeport.separator}")
    }

    @Test
    fun `the Library's house answers`() {
        val home = Homeport.homeDirectory
        val config = Homeport.configDirectory
        assertTrue(home == null || config == null || config.startsWith(home), "the config: $config")
    }
}
