// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap

import okio.Buffer
import okio.Sink
import okio.Source
import okio.Timeout

/*
 * okio's ForwardingSink / ForwardingSource are JVM-only in the okio version in use, so the test helpers use
 * these minimal common-code equivalents (which work on every target).
 */

internal open class SinkWrapper(
    private val delegate: Sink,
) : Sink {
    override fun write(
        source: Buffer,
        byteCount: Long,
    ) = delegate.write(source, byteCount)

    override fun flush() = delegate.flush()

    override fun timeout(): Timeout = delegate.timeout()

    override fun close() = delegate.close()
}

internal open class SourceWrapper(
    private val delegate: Source,
) : Source {
    override fun read(
        sink: Buffer,
        byteCount: Long,
    ): Long = delegate.read(sink, byteCount)

    override fun timeout(): Timeout = delegate.timeout()

    override fun close() = delegate.close()
}
