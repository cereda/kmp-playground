// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine

/**
 * An optional persistent cache for positive host probe facts used by
 * [TeXEngineBackend].
 *
 * Keys are opaque, deterministic strings produced by the backend. [load]
 * returns a cached positive fact only while the cache's observed files and
 * the supplied environment match that fact; otherwise it returns null.
 * Implementations must treat cache failures as misses so an inspection never
 * fails because of the cache.
 */
public interface EngineProbeCache {
    /**
     * Returns a fresh cached fact for [key], or null on a miss.
     *
     * @param key the backend's deterministic probe key.
     * @param environment the relevant environment values observed for this
     *   lookup; the cache compares them with the stored snapshot.
     */
    public fun load(
        key: String,
        environment: Map<String, String>,
    ): String?

    /**
     * Stores one successful positive fact for [key].
     *
     * @param key the backend's deterministic probe key.
     * @param value the positive probe value; negative results are never stored.
     * @param files the host files whose stamps must remain unchanged for the
     *   fact to stay valid.
     * @param environment the relevant environment values observed for this
     *   lookup.
     */
    public fun store(
        key: String,
        value: String,
        files: List<String>,
        environment: Map<String, String>,
    )
}
