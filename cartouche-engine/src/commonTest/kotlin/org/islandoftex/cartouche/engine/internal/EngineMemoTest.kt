// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine.internal

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class EngineMemoTest {
    @Test
    fun `memo computes each key once and keeps distinct keys separate`() {
        val memo = EngineMemo<String, Int>()
        var firstCalls = 0
        var secondCalls = 0

        val first =
            memo.getOrCompute("first") {
                firstCalls++
                1
            }
        val firstAgain =
            memo.getOrCompute("first") {
                firstCalls++
                2
            }
        val second =
            memo.getOrCompute("second") {
                secondCalls++
                2
            }

        assertEquals(1, first)
        assertEquals(1, firstAgain)
        assertEquals(2, second)
        assertEquals(1, firstCalls)
        assertEquals(1, secondCalls)
    }

    @Test
    fun `failed computations are not memoized`() {
        val memo = EngineMemo<String, Int>()
        var calls = 0

        assertFailsWith<IllegalStateException> {
            memo.getOrCompute("key") {
                calls++
                error("broken")
            }
        }
        assertEquals(
            2,
            memo.getOrCompute("key") {
                calls++
                2
            },
        )
        assertEquals(2, calls)
    }

    @Test
    fun `null-like probe outcomes can be wrapped and memoized`() {
        val memo = EngineMemo<String, Wrapped>()
        var calls = 0
        val value =
            memo.getOrCompute("missing") {
                calls++
                Wrapped(null)
            }
        val again =
            memo.getOrCompute("missing") {
                calls++
                Wrapped("unexpected")
            }

        assertEquals(null, value.value)
        assertEquals(null, again.value)
        assertEquals(1, calls)
        assertTrue(memo.getOrCompute("present") { Wrapped("ok") }.value == "ok")
    }

    @Test
    fun `values can be read and published directly`() {
        val memo = EngineMemo<String, Int>()

        assertEquals(null, memo.get("key"))
        memo.put("key", 1)
        assertEquals(1, memo.get("key"))
        memo.put("key", 2)
        assertEquals(2, memo.get("key"))
    }

    private data class Wrapped(
        val value: String?,
    )
}
