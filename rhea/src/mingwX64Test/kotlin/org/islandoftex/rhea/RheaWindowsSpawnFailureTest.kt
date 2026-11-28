// SPDX-License-Identifier: BSD-3-Clause
@file:OptIn(ExperimentalForeignApi::class)

package org.islandoftex.rhea

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import platform.windows.DWORDVar
import platform.windows.GetCurrentProcess
import platform.windows.GetProcessHandleCount
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * The refused spawn's face on the Windows tier: the pipes and the
 * fence's job are built before the child is refused — the
 * boundary's hygiene closes them (the ledger's arithmetic rides
 * the failure's message home; the session's face had no such care,
 * and the refusal leaked the whole table).
 */
class RheaWindowsSpawnFailureTest {
    @Test
    fun `the failed spawn's ledger speaks the leaks`() {
        memScoped {
            val before = alloc<DWORDVar>()
            GetProcessHandleCount(GetCurrentProcess(), before.ptr)
            assertFailsWith<ProcessException> {
                Rhea.start("rhea-no-such-executable-9f3a.exe")
            }
            val after = alloc<DWORDVar>()
            GetProcessHandleCount(GetCurrentProcess(), after.ptr)
            assertTrue(
                after.value - before.value < 5u,
                "the handles' face: before=${before.value} after=${after.value}",
            )
        }
    }
}
