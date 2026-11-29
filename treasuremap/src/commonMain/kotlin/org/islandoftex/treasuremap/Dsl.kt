// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap

/**
 * Opens (creating it if needed) the database at [storage]. Equivalent to [TreasureMapDb.open].
 *
 * ```
 * val db = treasureMap(Storage.directory(FileSystem.SYSTEM, "/data/db")) { cache = 64.mb }
 * ```
 */
public suspend fun treasureMap(
    storage: Storage,
    configure: TreasureMapOptions.() -> Unit = {},
): TreasureMapDb = TreasureMapDb.open(storage, configure)

private const val BYTES_PER_KIB = 1024L

/** This many kibibytes, in bytes: `4.kb` is 4096. */
public val Int.kb: Long get() = this * BYTES_PER_KIB

/** This many mebibytes, in bytes: `16.mb`. */
public val Int.mb: Long get() = this * BYTES_PER_KIB * BYTES_PER_KIB

/** This many gibibytes, in bytes: `2.gb`. */
public val Int.gb: Long get() = this * BYTES_PER_KIB * BYTES_PER_KIB * BYTES_PER_KIB

/** Alias of [TreasureMapOptions.memTableBytes]. */
public var TreasureMapOptions.memTable: Long
    get() = memTableBytes
    set(v) {
        memTableBytes = v
    }

/** Alias of [TreasureMapOptions.blockCacheBytes]. */
public var TreasureMapOptions.cache: Long
    get() = blockCacheBytes
    set(v) {
        blockCacheBytes = v
    }

/** Runs [block] with this database and always closes it afterwards, even if [block] throws. */
public suspend inline fun <R> TreasureMapDb.use(block: (TreasureMapDb) -> R): R {
    try {
        return block(this)
    } finally {
        close()
    }
}
