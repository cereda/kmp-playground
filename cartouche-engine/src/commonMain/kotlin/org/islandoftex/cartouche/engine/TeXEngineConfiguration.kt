// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine

import kotlin.time.Duration

/**
 * The host-side configuration of Cartouche's TeX-engine backend.
 *
 * @property executables the physical TeX engine executables.
 * @property kpseWhich the `kpsewhich` executable used to inventory assets.
 * @property workingDirectory the directory in which TeX runs and writes
 *   its auxiliary files.
 * @property timeout the maximum duration of each host-side process.
 */
public data class TeXEngineConfiguration(
    public val executables: TeXEngineExecutables = TeXEngineExecutables(),
    public val kpseWhich: String = "kpsewhich",
    public val workingDirectory: String? = null,
    public val timeout: Duration? = null,
) {
    init {
        require(kpseWhich.isNotBlank()) { "The kpsewhich executable cannot be blank." }
        require(workingDirectory == null || workingDirectory.isNotBlank()) {
            "The TeX working directory cannot be blank."
        }
        require(timeout == null || timeout >= Duration.ZERO) {
            "The TeX process timeout cannot be negative."
        }
    }
}
