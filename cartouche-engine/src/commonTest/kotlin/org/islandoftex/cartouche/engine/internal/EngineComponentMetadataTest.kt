// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine.internal

import org.islandoftex.cartouche.ComponentKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class EngineComponentMetadataTest {
    @Test
    fun `package metadata uses the positional declaration grammar`() {
        val metadata = parse("\\ProvidesPackage{example}[2024/01/02 v1.2 A test package]")

        assertEquals("1.2", metadata?.version)
        assertEquals("2024/01/02", metadata?.date)
        assertEquals("A test package", metadata?.description)
    }

    @Test
    fun `package metadata accepts a hyphenated date`() {
        val metadata = parse("\\ProvidesPackage{example}[2026-08-26 v2.18e AMS math features]")

        assertEquals("2.18e", metadata?.version)
        assertEquals("2026-08-26", metadata?.date)
        assertEquals("AMS math features", metadata?.description)
    }

    @Test
    fun `class metadata uses the positional declaration grammar`() {
        val metadata =
            parse(
                text = "\\ProvidesClass{example}[v2.0 A test class]",
                componentKind = ComponentKind.CLASS,
            )

        assertEquals("2.0", metadata?.version)
        assertNull(metadata?.date)
        assertEquals("A test class", metadata?.description)
    }

    @Test
    fun `date version and description fields are independently optional`() {
        val cases =
            listOf(
                Triple("2024/01/02", null, null),
                Triple(null, "1.2", null),
                Triple("2024/01/02", null, "A description"),
                Triple(null, "1.2", "A description"),
                Triple(null, null, "A description"),
            )

        cases.forEach { (date, version, description) ->
            val identification =
                listOfNotNull(date, version, description).joinToString(" ")
            val metadata = parse("\\ProvidesPackage{example}[$identification]")

            assertEquals(date, metadata?.date)
            assertEquals(version, metadata?.version)
            assertEquals(description, metadata?.description)
        }
    }

    @Test
    fun `an omitted or empty identification has no metadata fields`() {
        listOf("\\ProvidesPackage{example}", "\\ProvidesPackage{example}[]").forEach { text ->
            val metadata = parse(text)

            assertNull(metadata?.version)
            assertNull(metadata?.date)
            assertNull(metadata?.description)
        }
    }

    @Test
    fun `later date and version tokens remain part of the description`() {
        val metadata = parse("\\ProvidesPackage{example}[v1.0 Released 2024/01/02 for v2 tools]")

        assertEquals("1.0", metadata?.version)
        assertNull(metadata?.date)
        assertEquals("Released 2024/01/02 for v2 tools", metadata?.description)
    }

    @Test
    fun `declaration matching is exact for command name and component kind`() {
        assertNull(parse("\\ProvidesPackage{other}[v1.0]"))
        assertNull(parse("\\ProvidesPackageX{example}[v1.0]"))
        assertNull(
            parse(
                text = "\\ProvidesPackage{example}[v1.0]",
                componentKind = ComponentKind.CLASS,
            ),
        )
    }

    @Test
    fun `commented and verbatim declarations are inactive`() {
        val commented = parse("% \\ProvidesPackage{example}[v1.0]")
        val verbatim =
            parse(
                "\\begin{verbatim}\n" +
                    "\\ProvidesPackage{example}[v1.0]\n" +
                    "\\end{verbatim}",
            )

        assertNull(commented)
        assertNull(verbatim)
    }

    @Test
    fun `an unterminated identification is malformed`() {
        assertNull(parse("\\ProvidesPackage{example}[v1.0"))
    }

    @Test
    fun `a balanced identification may contain a bracket inside braces`() {
        val metadata = parse("\\ProvidesPackage{example}[v1.0 Uses {a]b}]")

        assertEquals("1.0", metadata?.version)
        assertEquals("Uses {a]b}", metadata?.description)
    }

    @Test
    fun `declarations need not begin at the start of a line`() {
        val metadata = parse("prefix \\ProvidesPackage{example}[v1.0]")

        assertEquals("1.0", metadata?.version)
    }

    @Test
    fun `ConTeXt product declarations accept bracketed and space forms`() {
        listOf(
            "\\startproduct[example]\n\\stopproduct",
            "\\startproduct example\n\\stopproduct",
            "\\startproduct  example\n\\stopproduct",
        ).forEach { text ->
            val metadata = parse(text, ComponentKind.PRODUCT)

            assertNotNull(metadata)
            assertNull(metadata.version)
            assertNull(metadata.date)
            assertNull(metadata.description)
        }
    }

    @Test
    fun `ConTeXt component declarations accept bracketed and space forms`() {
        listOf(
            "\\startcomponent[example]\n\\stopcomponent",
            "\\startcomponent example\n\\stopcomponent",
        ).forEach { text ->
            val metadata = parse(text, ComponentKind.COMPONENT)

            assertNotNull(metadata)
            assertNull(metadata.version)
            assertNull(metadata.date)
            assertNull(metadata.description)
        }
    }

    @Test
    fun `ConTeXt declarations match exact names and kinds`() {
        assertNull(parse("\\startproduct[other]", ComponentKind.PRODUCT))
        assertNull(parse("\\startproduct example-extra", ComponentKind.PRODUCT))
        assertNull(parse("\\startproduct[example]", ComponentKind.COMPONENT))
        assertNull(parse("\\startcomponent[example]", ComponentKind.PRODUCT))
        assertNull(parse("\\startproductX example", ComponentKind.PRODUCT))
        assertNull(parse("% \\startproduct[example]", ComponentKind.PRODUCT))
        assertNull(
            parse(
                "\\begin{verbatim}\n\\startproduct[example]\n\\end{verbatim}",
                ComponentKind.PRODUCT,
            ),
        )
    }

    @Test
    fun `ConTeXt declarations may be surrounded by other content`() {
        val text =
            "% product file\n" +
                "\\environment example-env\n" +
                "\\startproduct [example]\n" +
                "body\n" +
                "\\stopproduct\n"

        assertNotNull(parse(text, ComponentKind.PRODUCT))
    }

    @Test
    fun `a non-bracket suffix is treated as absent metadata`() {
        val metadata = parse("\\ProvidesPackage{example} trailing text")

        assertNotNull(metadata)
        assertNull(metadata.version)
        assertNull(metadata.date)
        assertNull(metadata.description)
    }

    @Test
    fun `identification ignores escaped characters and tracks nested brackets`() {
        val escaped = parse("\\ProvidesPackage{example}[v1.0 Uses \\] safely]")
        assertEquals("1.0", escaped?.version)
        assertEquals("Uses \\] safely", escaped?.description)

        val nested = parse("\\ProvidesPackage{example}[v1.0 [nested] tail]")
        assertEquals("1.0", nested?.version)
        assertEquals("[nested] tail", nested?.description)

        val bracketed = parse("\\ProvidesPackage{example}[v1.0 Uses {a[b}]")
        assertEquals("1.0", bracketed?.version)
        assertEquals("Uses {a[b}", bracketed?.description)
    }

    private fun parse(
        text: String,
        componentKind: ComponentKind = ComponentKind.PACKAGE,
    ): EngineComponentMetadata? = EngineComponentMetadataParser.parse(text, "example", componentKind)
}
