// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.homeport

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The JVM's smoke: the real environment answers, and the JVM picks
 * the host's own layout at runtime. The expectations here are the
 * host's own, written out by hand, so the JVM's answer is checked
 * against the platform rather than against the library itself.
 */
class JvmHomeportSmokeTest {
    /**
     * The host's own name: the JVM runs everywhere, so the host's
     * name is the one that speaks.
     */
    private val host = System.getProperty("os.name").orEmpty().lowercase()

    /**
     * The variable's own value, when it speaks (the empty value is
     * no value at all).
     */
    private fun variable(name: String): String? = System.getenv(name)?.takeUnless { it.isEmpty() }

    /**
     * The host's own separator: the backslash on Windows, the slash
     * everywhere else.
     */
    private val separator = if (host.contains("win")) "\\" else "/"

    /**
     * The host's own home.
     */
    private val home: String?
        get() =
            if (host.contains("win")) {
                variable("USERPROFILE")
                    ?: (variable("HOMEDRIVE")?.let { drive -> variable("HOMEPATH")?.let { path -> drive + path } })
            } else {
                variable("HOME")
            }

    /**
     * The host's own configuration directory.
     */
    private val config: String?
        get() =
            when {
                host.contains("win") -> variable("APPDATA")
                host.contains("mac") || host.contains("darwin") -> home?.let { "$it/Library/Preferences" }
                else -> variable("XDG_CONFIG_HOME") ?: home?.let { "$it/.config" }
            }

    /**
     * The host's own data directory.
     */
    private val data: String?
        get() =
            when {
                host.contains("win") -> variable("LOCALAPPDATA")
                host.contains("mac") || host.contains("darwin") -> home?.let { "$it/Library/Application Support" }
                else -> variable("XDG_DATA_HOME") ?: home?.let { "$it/.local/share" }
            }

    /**
     * The host's own cache directory.
     */
    private val cache: String?
        get() =
            when {
                host.contains("win") -> variable("LOCALAPPDATA")
                host.contains("mac") || host.contains("darwin") -> home?.let { "$it/Library/Caches" }
                else -> variable("XDG_CACHE_HOME") ?: home?.let { "$it/.cache" }
            }

    /**
     * The host's own state directory.
     */
    private val state: String?
        get() =
            when {
                host.contains("win") -> variable("LOCALAPPDATA")
                host.contains("mac") || host.contains("darwin") -> home?.let { "$it/Library/Saved Application State" }
                else -> variable("XDG_STATE_HOME") ?: home?.let { "$it/.local/state" }
            }

    @Test
    fun `the host's home answers`() {
        assertNotNull(Homeport.home)
        assertEquals(home, Homeport.home)
    }

    @Test
    fun `the host's separator answers`() {
        assertEquals(separator, Homeport.separator)
        assertTrue(separator == "/" || separator == "\\", "the separator: $separator")
    }

    @Test
    fun `the configuration answers the host's own spelling`() {
        assertEquals(config, Homeport.config)
    }

    @Test
    fun `the data answers the host's own spelling`() {
        assertEquals(data, Homeport.data)
    }

    @Test
    fun `the cache answers the host's own spelling`() {
        assertEquals(cache, Homeport.cache)
    }

    @Test
    fun `the state answers the host's own spelling`() {
        assertEquals(state, Homeport.state)
    }

    @Test
    fun `the house sits under the host's own base`() {
        val base = assertNotNull(Homeport.config)
        assertEquals("$base${separator}acme", Homeport.app("acme").config)
        assertEquals("$base${separator}IoT${separator}acme", Homeport.app("acme", "IoT").config)
    }

    @Test
    fun `the house's cache lives under the host's own base`() {
        val base = assertNotNull(Homeport.cache)
        val house = Homeport.app("acme")
        if (host.contains("win")) {
            assertEquals("$base${separator}acme${separator}Cache", house.cache)
        } else {
            assertEquals("$base${separator}acme", house.cache)
        }
    }
}
