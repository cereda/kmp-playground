// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.spi

import org.islandoftex.cartouche.BackendCapabilities
import org.islandoftex.cartouche.InspectionSession
import org.islandoftex.cartouche.InvalidRequestException
import org.islandoftex.cartouche.ProcessException
import org.islandoftex.cartouche.ProcessUnavailableException
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.QueryResult

/**
 * Executes queries for one backend implementation.
 *
 * Backends translate Cartouche's backend-neutral session and query into
 * the commands and output format of one inspection mechanism.
 */
public interface InspectionBackend {
    /** The backend's stable name. */
    public val name: String

    /**
     * Executes one query under the given session.
     *
     * @param session the complete inspection session.
     * @param query the query to execute.
     * @return the typed query answer.
     * @throws InvalidRequestException when the query is incompatible with
     *   the session.
     * @throws ProcessUnavailableException when the backend command cannot be
     *   launched.
     * @throws ProcessException when the process boundary itself fails.
     */
    public fun execute(
        session: InspectionSession,
        query: Query<*>,
    ): QueryResult

    /**
     * The backend implementation's reported version.
     *
     * @return the backend's version.
     * @throws ProcessUnavailableException when the backend command cannot be
     *   launched.
     * @throws ProcessException when the process boundary itself fails.
     */
    public fun version(): String

    /**
     * Whether the backend can be reached.
     *
     * @return `true` when the backend's availability probe succeeds.
     * @throws ProcessUnavailableException when the backend command cannot be
     *   launched.
     * @throws ProcessException when the process boundary itself fails.
     */
    public fun isAvailable(): Boolean

    /**
     * The backend's machine-readable capabilities.
     *
     * @return the backend's capabilities.
     * @throws ProcessUnavailableException when the backend command cannot be
     *   launched.
     * @throws ProcessException when the process boundary itself fails.
     */
    public fun capabilities(): BackendCapabilities

    /**
     * Returns resolved host file paths that participate in answering [query]
     * under [session] and should invalidate a cached answer when changed.
     *
     * Backends may return an empty list when they cannot establish resolved
     * paths; the default implementation does so for compatibility. Returning
     * paths must not change query results or launch additional work solely to
     * satisfy the cache.
     *
     * @param session the complete inspection session.
     * @param query the query whose cached answer is being stored.
     * @return resolved dependency, format, or source paths to stamp.
     */
    public fun resolvedStampPaths(
        session: InspectionSession,
        query: Query<*>,
    ): List<String> = emptyList()
}
