// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.homeport

import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The POSIX tier's smoke: the real environment answers, and the
 * home's own face is the one the XDG layout builds upon.
 */
class PosixHomeportSmokeTest {
    @Test
    fun `the host's home answers`() {
        assertNotNull(Homeport.home)
    }

    @Test
    fun `the separator is the slash`() {
        assertTrue(Homeport.separator == "/", "the separator: ${Homeport.separator}")
    }

    @Test
    fun `the home's dot-directories answer`() {
        val home = Homeport.home
        val config = Homeport.config
        assertTrue(home == null || config == null || config.startsWith(home), "the config: $config")
    }

    @Test
    fun `the house sits under the host's own base`() {
        val base = Homeport.config
        val house = Homeport.app("smoke")
        val config = house.config
        assertTrue(
            base == null || config == null || config.startsWith(base),
            "the house: $config",
        )
    }
}
