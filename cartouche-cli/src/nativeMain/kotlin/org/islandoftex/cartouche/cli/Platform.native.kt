// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cli

import com.github.ajalt.mordant.platform.MultiplatformSystem
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlin.system.exitProcess

internal actual val platformIoDispatcher: CoroutineDispatcher = Dispatchers.Default

internal actual fun platformCliVersion(): String = CARTOUCHE_CLI_VERSION

internal actual val platformCliEnvironment: CliEnvironment = NativeCliEnvironment

internal object NativeCliEnvironment : CliEnvironment {
    override fun variable(name: String): String? = MultiplatformSystem.readEnvironmentVariable(name)
}

internal actual fun platformCliPresentation(environment: CliEnvironment): CliPresentation =
    MordantCliPresentation(environment = environment)

internal actual fun exitCliProcess(status: Int): Nothing = exitProcess(status)
