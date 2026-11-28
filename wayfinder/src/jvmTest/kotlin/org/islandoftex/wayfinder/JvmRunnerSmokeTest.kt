// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.wayfinder

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * The JVM runner's smoke: a real ProcessBuilder child (hostname
 * answers everywhere), and the missing command.s IOException
 * wearing the boundary's exception.
 */
class JvmRunnerSmokeTest {
    @Test
    fun `a child runs and its output reads whole`() {
        val output = DefaultProcessRunner.getCommandOutput(listOf("hostname"))
        assertTrue(output.first().isNotBlank())
        assertTrue(output.size >= 1)
    }

    @Test
    fun `a missing command is a boundary failure`() {
        assertFailsWith<ProcessException> {
            DefaultProcessRunner.getCommandOutput(
                listOf("/no/such/command/anywhere"),
            )
        }
    }
}
