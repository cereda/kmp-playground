// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoBuf

/**
 * The catalog records, per collection, which schema version and which indexes its data was written with,
 * so that opening the database with different code can be detected and fixed (index rebuilds, migrations).
 * It lives in the reserved key range that starts with the byte 0xFF, which no valid UTF-8 collection name can
 * start with. Raw keys beginning with 0xFF are reserved for TreasureMap-internal use.
 */
@Serializable
internal class IndexMeta(
    val name: String,
    val unique: Boolean,
    val version: Int,
    val kind: Int = 0,
) // kind: KeyKind.ordinal + 1, 0 = unknown (older catalogs)

@Serializable
internal class CatalogEntry(
    val schemaVersion: Int,
    val indexes: List<IndexMeta>,
)

internal fun catalogKey(collection: String): ByteArray =
    byteArrayOf(0xFF.toByte()) + "treasuremap.catalog.".encodeToByteArray() + collection.encodeToByteArray()

@OptIn(ExperimentalSerializationApi::class)
internal fun encodeCatalog(e: CatalogEntry): ByteArray = ProtoBuf.encodeToByteArray(CatalogEntry.serializer(), e)

@OptIn(ExperimentalSerializationApi::class)
internal fun decodeCatalog(b: ByteArray): CatalogEntry = ProtoBuf.decodeFromByteArray(CatalogEntry.serializer(), b)
