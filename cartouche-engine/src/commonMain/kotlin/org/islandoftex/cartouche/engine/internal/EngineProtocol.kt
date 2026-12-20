// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine.internal

/** The versioned marker protocol spoken by generated TeX documents. */
internal object EngineProtocol {
    /** The common, versioned marker prefix. */
    const val PREFIX: String = "@@CARTOUCHE-PROTOCOL/1:"

    /** The marker that starts a meaning answer. */
    const val MEANING_BEGIN: String = "MEANING-BEGIN@@"

    /** The marker that carries a meaning answer. */
    const val MEANING_PAYLOAD: String = "MEANING-PAYLOAD@@"

    /** The marker that ends a meaning answer. */
    const val MEANING_END: String = "MEANING-END@@"

    /** The marker that starts a value answer. */
    const val VALUE_BEGIN: String = "VALUE-BEGIN@@"

    /** The marker that carries a value answer. */
    const val VALUE_PAYLOAD: String = "VALUE-PAYLOAD@@"

    /** The marker that ends a value answer. */
    const val VALUE_END: String = "VALUE-END@@"

    /** The marker that starts a definition-file answer. */
    const val ORIGIN_FILE_BEGIN: String = "ORIGIN-FILE-BEGIN@@"

    /** The marker that carries a definition-file answer. */
    const val ORIGIN_FILE_PAYLOAD: String = "ORIGIN-FILE-PAYLOAD@@"

    /** The marker that ends a definition-file answer. */
    const val ORIGIN_FILE_END: String = "ORIGIN-FILE-END@@"

    /** The marker that starts a ConTeXt format provenance answer. */
    const val FORMAT_LOG_BEGIN: String = "FORMAT-LOG-BEGIN@@"

    /** The marker that carries a ConTeXt format provenance log path. */
    const val FORMAT_LOG_PAYLOAD: String = "FORMAT-LOG-PAYLOAD@@"

    /** The marker that ends a ConTeXt format provenance answer. */
    const val FORMAT_LOG_END: String = "FORMAT-LOG-END@@"

    /** The marker that starts one catalog-definition answer. */
    const val CATALOG_BEGIN: String = "CATALOG-BEGIN@@"

    /** The marker that carries one catalog definition's name. */
    const val CATALOG_NAME_PAYLOAD: String = "CATALOG-NAME-PAYLOAD@@"

    /** The marker that carries one catalog definition's meaning. */
    const val CATALOG_MEANING_PAYLOAD: String = "CATALOG-MEANING-PAYLOAD@@"

    /** The marker that ends one catalog-definition answer. */
    const val CATALOG_END: String = "CATALOG-END@@"

    /** The marker that reports one missing TeX-side asset. */
    const val ASSET_MISSING: String = "ASSET-MISSING:"

    /** The marker proving that the generated document completed. */
    const val DONE: String = "DONE@@"
}

/** One request-specific instance of the marker protocol. */
internal class EngineProtocolSession(
    val identifier: String,
) {
    /** The nonce-bound prefix shared by every frame in this session. */
    val prefix: String = EngineProtocol.PREFIX + identifier + ":"

    /** The marker that starts a meaning answer. */
    val meaningBegin: String = prefix + EngineProtocol.MEANING_BEGIN

    /** The marker that carries a meaning answer. */
    val meaningPayload: String = prefix + EngineProtocol.MEANING_PAYLOAD

    /** The marker that ends a meaning answer. */
    val meaningEnd: String = prefix + EngineProtocol.MEANING_END

    /** The marker that starts a value answer. */
    val valueBegin: String = prefix + EngineProtocol.VALUE_BEGIN

    /** The marker that carries a value answer. */
    val valuePayload: String = prefix + EngineProtocol.VALUE_PAYLOAD

    /** The marker that ends a value answer. */
    val valueEnd: String = prefix + EngineProtocol.VALUE_END

    /** The marker that starts a definition-file answer. */
    val originFileBegin: String = prefix + EngineProtocol.ORIGIN_FILE_BEGIN

    /** The marker that carries a definition-file answer. */
    val originFilePayload: String = prefix + EngineProtocol.ORIGIN_FILE_PAYLOAD

    /** The marker that ends a definition-file answer. */
    val originFileEnd: String = prefix + EngineProtocol.ORIGIN_FILE_END

    /** The marker that starts a ConTeXt format provenance answer. */
    val formatLogBegin: String = prefix + EngineProtocol.FORMAT_LOG_BEGIN

    /** The marker that carries a ConTeXt format provenance log path. */
    val formatLogPayload: String = prefix + EngineProtocol.FORMAT_LOG_PAYLOAD

    /** The marker that ends a ConTeXt format provenance answer. */
    val formatLogEnd: String = prefix + EngineProtocol.FORMAT_LOG_END

    /** The marker that starts one catalog-definition answer. */
    val catalogBegin: String = prefix + EngineProtocol.CATALOG_BEGIN

    /** The marker that carries one catalog definition's name. */
    val catalogNamePayload: String = prefix + EngineProtocol.CATALOG_NAME_PAYLOAD

    /** The marker that carries one catalog definition's meaning. */
    val catalogMeaningPayload: String = prefix + EngineProtocol.CATALOG_MEANING_PAYLOAD

    /** The marker that ends one catalog-definition answer. */
    val catalogEnd: String = prefix + EngineProtocol.CATALOG_END

    /** The marker proving that the generated document completed. */
    val done: String = prefix + EngineProtocol.DONE

    /** Builds the marker reporting one missing TeX-side asset. */
    fun assetMissing(
        kind: String,
        name: String,
    ): String = prefix + EngineProtocol.ASSET_MISSING + kind + ":" + name + "@@"
}
