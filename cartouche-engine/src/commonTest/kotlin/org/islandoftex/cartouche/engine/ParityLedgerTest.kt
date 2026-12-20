// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine

import com.goncalossilva.resources.Resource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Keeps the normative texdef ledger and executable matrix synchronized. */
class ParityLedgerTest {
    @Test
    fun `the parity ledger covers every documented capability`() {
        val rows = ledgerRows("CAP-")
        assertEquals(EXPECTED_CAPABILITIES, rows.map { it.id }.toSet())
        assertEquals(rows.size, rows.map { it.id }.distinct().size)
        rows.forEach { row ->
            assertTrue(row.cells[3] in ALLOWED_STATUSES, "${row.id}: unknown status ${row.cells[3]}")
        }
    }

    @Test
    fun `the live matrix covers every executable parity case`() {
        val rows = ledgerRows("LIVE-")
        val documentedCases = ParityContract.documentedCases()
        val expected = ParityContract.allCaseIds()
        assertEquals(documentedCases.size, expected.size, "The executable case identifiers are not unique.")
        assertEquals(expected, rows.map { it.id }.toSet())
        assertEquals(rows.size, rows.map { it.id }.distinct().size)
        val cases = documentedCases.associateBy { case -> case.id }
        rows.forEach { row ->
            val capabilities =
                row.cells[1]
                    .split(',')
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
            assertTrue(capabilities.isNotEmpty(), "${row.id}: no capability mapping")
            capabilities.forEach { capability ->
                assertTrue(
                    capability in EXPECTED_CAPABILITIES,
                    "${row.id}: unknown capability $capability",
                )
            }
            assertEquals(
                cases.getValue(row.id).capabilityIds.sorted(),
                capabilities.sorted(),
                "${row.id}: capability mapping differs from the executable case",
            )
        }
    }

    private fun ledgerRows(prefix: String): List<LedgerRow> =
        Resource("texdef-parity.md")
            .readText()
            .lines()
            .mapNotNull { line ->
                val cells = line.split('|').map { it.trim() }
                if (cells.size >= 4 && cells[1].startsWith(prefix)) {
                    LedgerRow(cells[1], cells.drop(1))
                } else {
                    null
                }
            }
}

private data class LedgerRow(
    val id: String,
    val cells: List<String>,
)

private val ALLOWED_STATUSES =
    setOf(
        "Equivalent",
        "Equivalent, typed",
        "Explicit expansion",
        "First-party extension",
        "Deferred",
        "Intentional difference",
        "Out of scope",
    )

private val EXPECTED_CAPABILITIES =
    setOf(
        "CAP-FORMAT-PLAIN",
        "CAP-FORMAT-LATEX",
        "CAP-FORMAT-DEVELOPMENT",
        "CAP-FORMAT-CONTEXT",
        "CAP-PROGRAM-NAME",
        "CAP-MEANING",
        "CAP-VALUE",
        "CAP-ORIGIN",
        "CAP-SOURCE",
        "CAP-UNDEFINED",
        "CAP-CONTROL-SYMBOL",
        "CAP-PACKAGE",
        "CAP-PACKAGE-OPTIONS",
        "CAP-CLASS",
        "CAP-CLASS-OPTIONS",
        "CAP-PLAIN-INPUT",
        "CAP-CONTEXT-ENVIRONMENT",
        "CAP-CONTEXT-NESTED",
        "CAP-CONTEXT-PREAMBLE",
        "CAP-CONTEXT-BEFORE-CLASS",
        "CAP-CONTEXT-BEFORE",
        "CAP-CONTEXT-AFTER",
        "CAP-CONTEXT-OTHER",
        "CAP-CONTEXT-ORDER",
        "CAP-DEFINITION-DIRECT",
        "CAP-DEFINITION-LET",
        "CAP-DEFINITION-FUTURELET",
        "CAP-DEFINITION-GLOBAL",
        "CAP-DEFINITION-CSNAME",
        "CAP-DEFINITION-ENVIRONMENT",
        "CAP-DEFINITION-ROBUST",
        "CAP-DEFINITION-PROTECTED",
        "CAP-DEFINITION-LONG",
        "CAP-DEFINITION-PREAMBLE-ONLY",
        "CAP-DEFINITION-REDEFINITION",
        "CAP-ENVIRONMENT-ENDPOINTS",
        "CAP-PGF-KEYS",
        "CAP-PGF-STRUCTURED",
        "CAP-TEX-OPTIONS",
        "CAP-TEMP-DIRECTORY",
        "CAP-LIST-USER",
        "CAP-LIST-ALL",
        "CAP-LIST-DEFINITIONS",
        "CAP-LIST-DEFINITIONS-ALL",
        "CAP-IGNORE-COMMANDS",
        "CAP-IGNORE-REGEX",
        "CAP-VERSION-TOOL",
        "CAP-VERSION-PACKAGE",
        "CAP-VERSION-CLASS",
        "CAP-EDIT",
        "CAP-EDITOR",
        "CAP-HELP",
        "CAP-MULTIPLE-NAMES",
        "CAP-INSPECT-COMPOSITE",
        "CAP-UNSUPPORTED-FACTS",
        "CAP-MISSING-ASSET",
        "CAP-REGISTER-ALIASES",
        "CAP-EXTENSION-DIRECT-REGISTER",
        "CAP-EXTENSION-STRUCTURED",
        "CAP-EXTENSION-NATIVE",
    )
