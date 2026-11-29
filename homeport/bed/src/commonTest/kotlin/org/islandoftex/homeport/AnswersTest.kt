// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.homeport

import kotlin.test.Test

/**
 * The bed's own answers: what the platform really says, printed for
 * the record. This file belongs to the playground alone; the library
 * itself keeps no such noise.
 */
class AnswersTest {
    @Test
    fun `the platform's own answers`() {
        val environment = systemEnvironment()
        println("=== homeport's answers ===")
        println("separator: ${Homeport.separator}")
        println("home: ${Homeport.home}")
        println("config: ${Homeport.config}")
        println("data: ${Homeport.data}")
        println("cache: ${Homeport.cache}")
        println("state: ${Homeport.state}")
        val house = Homeport.app("acme", "IoT")
        println("house.config: ${house.config}")
        println("house.data: ${house.data}")
        println("house.cache: ${house.cache}")
        println("house.state: ${house.state}")
        println("HOME: ${environment.read("HOME")}")
        println("USERPROFILE: ${environment.read("USERPROFILE")}")
        println("XDG_CONFIG_HOME: ${environment.read("XDG_CONFIG_HOME")}")
        println("XDG_DATA_HOME: ${environment.read("XDG_DATA_HOME")}")
        println("XDG_CACHE_HOME: ${environment.read("XDG_CACHE_HOME")}")
        println("XDG_STATE_HOME: ${environment.read("XDG_STATE_HOME")}")
        println("APPDATA: ${environment.read("APPDATA")}")
        println("LOCALAPPDATA: ${environment.read("LOCALAPPDATA")}")
    }
}
