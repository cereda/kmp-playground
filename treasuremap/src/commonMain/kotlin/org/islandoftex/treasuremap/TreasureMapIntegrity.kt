// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap

/**
 * The result of [TreasureMapDb.verify]: what the deep integrity check looked at, and what it found.
 *
 * @property ok True when nothing was found — every table block re-read from disk with a valid checksum, every
 *   entry decoded, the footer counts agree, and every manifest-recorded file is on disk.
 * @property problems What was found, one human-readable line each; empty when [ok].
 * @property tables How many live tables were checked.
 * @property entries How many entries the tables hold — tombstones and shadowed older versions included
 *   (compaction reduces them); [TreasureMapCollection.count] is the number of live records.
 */
public data class TreasureMapIntegrity(
    public val ok: Boolean,
    public val problems: List<String>,
    public val tables: Int,
    public val entries: Long,
)
