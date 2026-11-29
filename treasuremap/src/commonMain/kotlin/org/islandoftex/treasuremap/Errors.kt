// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap

/** Base class of every failure TreasureMap reports about the database itself (I/O errors surface as `okio.IOException`). */
public open class TreasureMapException(
    message: String,
    cause: Throwable? = null,
) : RuntimeException(message, cause)

/** On-disk data failed validation: a checksum mismatch, a bad magic number, or a truncated file. The data is damaged. */
public class TreasureMapCorruptionException(
    message: String,
) : TreasureMapException(message)

/**
 * [TreasureMapCollection.insert] found a record that already has this id.
 *
 * @property id The id that already exists.
 */
public class DuplicateIdException(
    public val id: String,
) : TreasureMapException("a record with id '$id' already exists")

/**
 * A record that had to exist was not found, for example in [TreasureMapCollection.getOrThrow].
 *
 * @property id The id that was not found.
 */
public class NotFoundException(
    public val id: String,
) : TreasureMapException("no record with id '$id'")

/**
 * A [TreasureMapDb.changes] subscriber fell further behind than its buffer allows. The feed fails instead
 * of losing a change: re-read the range and start a new feed.
 */
public class FeedFellBehindException(
    message: String,
) : TreasureMapException(message)

/**
 * Another writer owns this database: the open was refused because a second writing process would race its
 * manifests and corrupt the data (see [TreasureMapOptions.lockPolicy]).
 *
 * The exception names the lock file. If you are certain the owner is dead (a crashed process), delete the
 * lock file and open again — that recovery step belongs to whoever KNOWS the owner died (the restart script,
 * the supervisor); the library cannot tell a dead owner from a live one, and refuses to guess.
 */
public class DatabaseLockedException(
    message: String,
) : TreasureMapException(message)
