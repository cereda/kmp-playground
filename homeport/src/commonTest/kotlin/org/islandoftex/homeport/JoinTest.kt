// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.homeport

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The join's own proofs: the pieces meet with the platform's
 * separator, and the awkward parts (the empty one, the absolute
 * one, the root's own) keep their faces.
 */
class JoinTest {
    @Test
    fun `the pieces meet with the separator`() {
        assertEquals("one/two/three", join("/", "one", "two", "three"))
    }

    @Test
    fun `the empty pieces drop out`() {
        assertEquals("one/two", join("/", "one", "", "two"))
    }

    @Test
    fun `the first piece keeps its own leading separator`() {
        assertEquals("/one/two", join("/", "/one", "two"))
    }

    @Test
    fun `the root's own face stays`() {
        assertEquals("/", join("/", "/"))
    }

    @Test
    fun `the pieces' own surrounding separators give way`() {
        assertEquals("one/two", join("/", "one/", "/two"))
    }

    @Test
    fun `the Windows separator speaks for itself`() {
        assertEquals("C:\\one\\two", join("\\", "C:\\one", "two"))
    }

    @Test
    fun `the Windows drive keeps its own face`() {
        assertEquals("C:\\one\\two", join("\\", "C:\\one\\", "two"))
    }

    @Test
    fun `no pieces make no path`() {
        assertEquals("", join("/"))
        assertTrue(join("/", "").isEmpty())
    }
}
