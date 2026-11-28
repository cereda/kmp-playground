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
        assertNotNull(Homeport.homeDirectory)
    }

    @Test
    fun `the separator is the slash`() {
        assertTrue(Homeport.separator == "/", "the separator: ${Homeport.separator}")
    }

    @Test
    fun `the home's dot-directories answer`() {
        val home = Homeport.homeDirectory
        val config = Homeport.configDirectory
        assertTrue(home == null || config == null || config.startsWith(home), "the config: $config")
    }
}
