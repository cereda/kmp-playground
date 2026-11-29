// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.homeport

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The POSIX tier's smoke: the real environment answers, and the
 * home's own face is the one the XDG layout builds upon.
 */
class PosixHomeportSmokeTest {
    /**
     * The environment's own reading: the variables the tier itself
     * reads.
     */
    private val environment = systemEnvironment()

    @Test
    fun `the host's home answers`() {
        assertNotNull(Homeport.home)
    }

    @Test
    fun `the separator is the slash`() {
        assertTrue(Homeport.separator == "/", "the separator: ${Homeport.separator}")
    }

    @Test
    fun `the home answers the environment's own`() {
        assertEquals(assertNotNull(environment.read("HOME")), Homeport.home)
    }

    @Test
    fun `every face lives under the home`() {
        val home = assertNotNull(environment.read("HOME"))
        for (face in listOf(Homeport.config, Homeport.data, Homeport.cache, Homeport.state)) {
            assertTrue(face == null || face.startsWith(home), "the face: $face")
        }
    }

    @Test
    fun `the house sits under the host's own base`() {
        val base = assertNotNull(Homeport.config)
        assertEquals("$base/acme", Homeport.app("acme").config)
        assertEquals("$base/IoT/acme", Homeport.app("acme", "IoT").config)
    }
}
