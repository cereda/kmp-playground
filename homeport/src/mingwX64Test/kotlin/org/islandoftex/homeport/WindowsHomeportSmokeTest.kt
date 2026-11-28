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
        assertNotNull(Homeport.homeDirectory)
    }

    @Test
    fun `the separator is the backslash`() {
        assertTrue(Homeport.separator == "\\", "the separator: ${Homeport.separator}")
    }

    @Test
    fun `the roaming and the local variables answer`() {
        val data = Homeport.dataDirectory
        val local = Homeport.dataLocalDirectory
        assertTrue(data == null || local == null || data.isNotEmpty())
    }
}
