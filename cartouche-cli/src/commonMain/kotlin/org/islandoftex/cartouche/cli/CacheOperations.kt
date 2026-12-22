// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cli

import org.islandoftex.cartouche.cache.TreasureMapInspectionCache
import org.islandoftex.cartouche.cache.TreasureMapProbeCache
import org.islandoftex.homeport.Homeport

/**
 * One snapshot of the persistent cache state.
 *
 * [available] is true when a nonblank default cache root was resolved; it does
 * not probe writability or single-writer lock availability.
 */
internal data class CacheStatus(
    val available: Boolean,
    val directory: String?,
    val entries: Int,
    val bytes: Long,
    val schema: Int,
)

/** The cache actions exposed by the CLI. */
internal interface CacheOperations {
    fun status(): CacheStatus

    fun clear(): Int

    fun prune(): Int
}

/** The default cache operations over the Homeport-rooted TreasureMap store. */
internal class DefaultCacheOperations(
    private val directory: String?,
) : CacheOperations {
    private val usableDirectory: String? =
        directory?.takeIf { path -> path.isNotBlank() }
    private val inspectionCache: TreasureMapInspectionCache? =
        usableDirectory?.let(::TreasureMapInspectionCache)
    private val probeCache: TreasureMapProbeCache? =
        usableDirectory?.let(::TreasureMapProbeCache)

    override fun status(): CacheStatus =
        if (inspectionCache == null || probeCache == null) {
            CacheStatus(
                available = false,
                directory = null,
                entries = 0,
                bytes = 0L,
                schema = TreasureMapInspectionCache.SCHEMA,
            )
        } else {
            CacheStatus(
                available = true,
                directory = inspectionCache.directory,
                entries = inspectionCache.size + probeCache.size,
                bytes = inspectionCache.diskSize(),
                schema = TreasureMapInspectionCache.SCHEMA,
            )
        }

    override fun clear(): Int = (inspectionCache?.clear() ?: 0) + (probeCache?.clear() ?: 0)

    override fun prune(): Int = (inspectionCache?.prune() ?: 0) + (probeCache?.prune() ?: 0)
}

/** Resolves Cartouche's default Homeport cache root. */
internal fun defaultCacheDirectory(): String? = Homeport.app("cartouche", namespace = "IoT").cache("v1")
