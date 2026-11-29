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
        assertNotNull(Homeport.home)
    }

    @Test
    fun `the separator is the slash`() {
        assertTrue(Homeport.separator == "/", "the separator: ${Homeport.separator}")
    }

    @Test
    fun `the Library's house answers`() {
        val home = Homeport.home
        val config = Homeport.config
        assertTrue(home == null || config == null || config.startsWith(home), "the config: $config")
    }

    @Test
    fun `the house sits under the Library's house`() {
        val base = Homeport.data
        val house = Homeport.app("smoke")
        val data = house.data
        assertTrue(
            base == null || data == null || data.startsWith(base),
            "the house: $data",
        )
    }
}
