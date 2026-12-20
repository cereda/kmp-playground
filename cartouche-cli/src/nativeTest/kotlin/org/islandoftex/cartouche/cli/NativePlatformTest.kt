// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cli

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class NativePlatformTest {
    @Test
    fun `native version uses the generated distribution version`() {
        assertEquals(CARTOUCHE_CLI_VERSION, platformCliVersion())
        assertTrue(platformCliVersion().isNotBlank())
    }

    @Test
    fun `native environment exposes process variables`() {
        assertNull(NativeCliEnvironment.variable("CARTOUCHE_DEFINITELY_MISSING_VARIABLE"))
        val path = NativeCliEnvironment.variable("PATH")
        assertNotNull(path)
        assertTrue(path.isNotEmpty())
        assertSame(NativeCliEnvironment, platformCliEnvironment)
    }

    @Test
    fun `native runtime wiring isolates the prepared presentation`() {
        val runtime = preparePlatformCliRuntime()
        assertSame(platformCliEnvironment, runtime.environment)
        assertEquals(defaultTerminalEncoding(), runtime.outputEncoding)
        val presentation = platformCliPresentation(runtime.environment)
        assertNotNull(presentation)
    }
}
