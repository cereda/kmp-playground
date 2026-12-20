// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.internal

import org.islandoftex.cartouche.ControlSequence
import org.islandoftex.cartouche.InspectionSession
import org.islandoftex.cartouche.ProcessResult
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.QueryResult
import org.islandoftex.cartouche.TeXEngine
import org.islandoftex.cartouche.TeXTarget

internal fun request(
    name: String,
    kind: TestKind,
): Query<*> =
    when (kind) {
        TestKind.MEANING -> Query.Meaning(ControlSequence(name))
        TestKind.VALUE -> Query.Value(ControlSequence(name))
        TestKind.ORIGIN -> Query.Origin(ControlSequence(name))
        TestKind.SOURCE -> Query.Source(ControlSequence(name))
    }

internal enum class TestKind {
    MEANING,
    VALUE,
    ORIGIN,
    SOURCE,
}

internal fun parse(
    request: Query<*>,
    standardOutput: String = "",
    standardError: String = "",
    exitCode: Int = 0,
    session: InspectionSession =
        InspectionSession(
            target = TeXTarget.Plain(TeXEngine.PDF),
        ),
): QueryResult =
    TexdefOutputParser.parse(
        session,
        request,
        ProcessResult(
            exitCode = exitCode,
            standardOutput = standardOutput,
            standardError = standardError,
        ),
    )
