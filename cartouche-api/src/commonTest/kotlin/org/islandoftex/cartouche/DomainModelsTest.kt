// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class DomainModelsTest {
    @Test
    fun `control sequences canonicalize their leading backslash`() {
        val plain = ControlSequence("section")
        val escaped = ControlSequence("\\section")

        assertEquals("section", plain.name)
        assertEquals(plain, escaped)
        assertEquals(plain, plain)
        assertFalse(plain.equals("section"))
        assertEquals(plain.hashCode(), escaped.hashCode())
        assertEquals("\\section", plain.toString())
        assertEquals("count0", ControlSequence("count0").name)
    }

    @Test
    fun `control sequences reject names outside the supported grammar`() {
        listOf(
            "",
            "   ",
            "\\",
            "sec\\tion",
            "two words",
            "null\u0000name",
            "escape\u001Bname",
            "delete\u007Fname",
            "next-line\u0085name",
            "#modifier",
            "^modifier",
        ).forEach { raw ->
            assertFailsWith<IllegalArgumentException>("accepted '$raw'") {
                ControlSequence(raw)
            }
        }
    }

    @Test
    fun `single-character TeX control symbols remain available`() {
        assertEquals("#", ControlSequence("#").name)
        assertEquals("^", ControlSequence("^").name)
        assertNotEquals(ControlSequence("#"), ControlSequence("^"))
    }

    @Test
    fun `document classes keep their option order`() {
        val documentClass = DocumentClass("article", "11pt", "a4paper")

        assertEquals("article", documentClass.name)
        assertEquals(listOf("11pt", "a4paper"), documentClass.options)
        assertEquals(documentClass, DocumentClass.of("article", "11pt", "a4paper"))
    }

    @Test
    fun `document classes reject malformed names and options`() {
        assertFailsWith<IllegalArgumentException> { DocumentClass("") }
        assertFailsWith<IllegalArgumentException> { DocumentClass("two classes") }
        assertFailsWith<IllegalArgumentException> { DocumentClass("article", " ") }
    }

    @Test
    fun `dependencies keep their names and package option order`() {
        val dependency = PackageDependency("xparse", "log-declarations=false", "quiet")

        assertEquals("xparse", dependency.name)
        assertEquals(
            listOf("log-declarations=false", "quiet"),
            dependency.options,
        )
        assertEquals(
            dependency,
            PackageDependency.of("xparse", "log-declarations=false", "quiet"),
        )
        assertEquals("answers.tex", InputDependency("answers.tex").name)
    }

    @Test
    fun `dependencies reject malformed names and options`() {
        assertFailsWith<IllegalArgumentException> { InputDependency("") }
        assertFailsWith<IllegalArgumentException> { InputDependency("two files") }
        assertFailsWith<IllegalArgumentException> { PackageDependency("") }
        assertFailsWith<IllegalArgumentException> { PackageDependency("two packages") }
        assertFailsWith<IllegalArgumentException> { PackageDependency("pkg", " ") }
    }

    @Test
    fun `contexts reject malformed names and preserve TeX source`() {
        assertEquals("itemize", InspectionContext.Environment("itemize").name)
        assertFailsWith<IllegalArgumentException> { InspectionContext.Environment("") }
        assertFailsWith<IllegalArgumentException> {
            InspectionContext.Environment("two environments")
        }
        assertFailsWith<IllegalArgumentException> {
            InspectionContext.Before(" ")
        }
        assertFailsWith<IllegalArgumentException> {
            InspectionContext.After("text\u0000more")
        }
        assertFailsWith<IllegalArgumentException> {
            InspectionContext.OtherCode("text\u001Bmore")
        }
        assertEquals(
            "\\foo\n\\bar",
            InspectionContext.OtherCode("\\foo\n\\bar").code,
        )
    }

    @Test
    fun `targets expose their format engine and development mode`() {
        val plain = TeXTarget.Plain()
        val latex = TeXTarget.LaTeX(TeXEngine.LUA, development = true)

        assertEquals(TeXFormat.PLAIN, plain.format)
        assertEquals(TeXEngine.PDF, plain.engine)
        assertIs<TeXTarget.SourceCapable>(plain)
        assertEquals(TeXFormat.LATEX, latex.format)
        assertEquals(TeXEngine.LUA, latex.engine)
        assertEquals(true, latex.development)
    }

    @Test
    fun `context targets expose the format and require LuaMetaTeX`() {
        val context = TeXTarget.Context()

        assertEquals(TeXFormat.CONTEXT, context.format)
        assertEquals(TeXEngine.LUAMETATEX, context.engine)
        assertEquals(TeXTarget.Context(TeXEngine.LUAMETATEX), context)
        assertFailsWith<IllegalArgumentException> { TeXTarget.Context(TeXEngine.PDF) }
        assertFailsWith<IllegalArgumentException> { TeXTarget.Context(TeXEngine.LUA) }
        assertFailsWith<IllegalArgumentException> { TeXTarget.Context(TeXEngine.XE) }
        assertFailsWith<IllegalArgumentException> { TeXTarget.Plain(TeXEngine.LUAMETATEX) }
        assertFailsWith<IllegalArgumentException> { TeXTarget.LaTeX(TeXEngine.LUAMETATEX) }
    }

    @Test
    fun `context dependencies validate their names`() {
        assertEquals("mymodule", ModuleDependency("mymodule").name)
        assertEquals("myenv.tex", EnvironmentFileDependency("myenv.tex").name)
        assertEquals("myproduct", ProductDependency("myproduct").name)
        assertEquals("mycomponent.tex", ComponentDependency("mycomponent.tex").name)
        listOf("", "two modules", "bad\u0000name").forEach { name ->
            assertFailsWith<IllegalArgumentException> { ModuleDependency(name) }
            assertFailsWith<IllegalArgumentException> { EnvironmentFileDependency(name) }
            assertFailsWith<IllegalArgumentException> { ProductDependency(name) }
            assertFailsWith<IllegalArgumentException> { ComponentDependency(name) }
        }
        listOf("a{b", "a[b", "a,b", "a\\b", "a%b", "a#b", "a^b", "a&b", "a=b").forEach { name ->
            assertFailsWith<IllegalArgumentException> { ModuleDependency(name) }
        }
        listOf("a{b", "a[b", "a,b", "a\\b", "a%b", "a#b", "a^b", "a&b").forEach { name ->
            assertFailsWith<IllegalArgumentException> { ProductDependency(name) }
            assertFailsWith<IllegalArgumentException> { ComponentDependency(name) }
        }
        assertFailsWith<IllegalArgumentException> { EnvironmentFileDependency("two files") }
        assertFailsWith<IllegalArgumentException> { ProductDependency("two files") }
        assertFailsWith<IllegalArgumentException> { ComponentDependency("two files") }
    }

    @Test
    fun `names reject unsafe TeX delimiters`() {
        listOf("a{b", "a[b", "a,b", "a\\b", "a%b", "a#b", "a^b", "a&b", "a=b")
            .forEach { name ->
                assertFailsWith<IllegalArgumentException>("accepted '$name'") {
                    DocumentClass(name)
                }
                assertFailsWith<IllegalArgumentException>("accepted '$name'") {
                    PackageDependency(name)
                }
                assertFailsWith<IllegalArgumentException>("accepted '$name'") {
                    InspectionContext.Environment(name)
                }
            }
    }

    @Test
    fun `input paths reject unsafe TeX delimiters`() {
        listOf("a{b", "a[b", "a,b", "a\\b", "a%b", "a#b", "a^b", "a&b")
            .forEach { name ->
                assertFailsWith<IllegalArgumentException>("accepted '$name'") {
                    InputDependency(name)
                }
            }
    }

    @Test
    fun `names paths and options reject control characters`() {
        listOf("\u0000", "\u001B", "\u007F", "\u0085").forEach { control ->
            assertFailsWith<IllegalArgumentException> { DocumentClass("article$control") }
            assertFailsWith<IllegalArgumentException> { PackageDependency("pkg$control") }
            assertFailsWith<IllegalArgumentException> { InputDependency("input$control.tex") }
            assertFailsWith<IllegalArgumentException> { InspectionContext.Environment("env$control") }
            assertFailsWith<IllegalArgumentException> { DocumentClass("article", "option$control") }
            assertFailsWith<IllegalArgumentException> { PackageDependency("pkg", "option$control") }
        }
    }

    @Test
    fun `context code allows layout control characters and rejects the rest`() {
        val layoutCode = "line\tone\ntwo\rthree"
        assertEquals(layoutCode, InspectionContext.Before(layoutCode).code)
        assertEquals(layoutCode, InspectionContext.After(layoutCode).code)
        assertEquals(layoutCode, InspectionContext.OtherCode(layoutCode).code)
        listOf("\u0000", "\u0007", "\u001B", "\u007F", "\u0085").forEach { control ->
            assertFailsWith<IllegalArgumentException> {
                InspectionContext.Before("code$control")
            }
            assertFailsWith<IllegalArgumentException> {
                InspectionContext.After("code$control")
            }
            assertFailsWith<IllegalArgumentException> {
                InspectionContext.OtherCode("code$control")
            }
        }
    }

    @Test
    fun `options keep safe key-value syntax`() {
        assertEquals(
            listOf("log-declarations=false", "quiet"),
            PackageDependency("xparse", "log-declarations=false", "quiet").options,
        )
        listOf("a,b", "a]b", "a%b").forEach { option ->
            assertFailsWith<IllegalArgumentException>("accepted '$option'") {
                PackageDependency("xparse", option)
            }
            assertFailsWith<IllegalArgumentException>("accepted '$option'") {
                DocumentClass("article", option)
            }
        }
    }

    @Test
    fun `queries validate their public values`() {
        assertEquals(QueryKind.INSPECT, Query.Inspect(ControlSequence("x")).kind)
        assertEquals(QueryKind.PGF_KEY, Query.PGFKey("/tikz/x").kind)
        assertEquals(PGFKeyMode.COMMON, Query.PGFKey("/tikz/x").mode)
        assertFalse(Query.Inspect(ControlSequence("x")).requiresLaTeX)
        assertFalse(Query.EnvironmentEndpoints("quote").requiresLaTeX)
        assertFalse(Query.Origin(ControlSequence("section")).requiresLaTeX)
        assertFalse(Query.Source(ControlSequence("section")).requiresLaTeX)
        assertTrue(Query.PGFKey("/tikz/x").requiresLaTeX)
        assertFalse(Query.ComponentMetadata("x", ComponentKind.PACKAGE).requiresLaTeX)
        assertEquals(ComponentKind.PACKAGE, Query.ComponentMetadata("x", ComponentKind.PACKAGE).componentKind)
        assertEquals(ComponentKind.PRODUCT, ComponentKind.valueOf("PRODUCT"))
        assertEquals(ComponentKind.COMPONENT, ComponentKind.valueOf("COMPONENT"))
        assertFailsWith<IllegalArgumentException> { Query.EnvironmentEndpoints("") }
        assertFailsWith<IllegalArgumentException> { Query.PGFKey("") }
        assertFailsWith<IllegalArgumentException> { Query.ComponentMetadata("", ComponentKind.CLASS) }
        assertFailsWith<InvalidRequestException> {
            Query.DefinitionCatalog(ignoredPatterns = listOf("["))
        }
    }

    @Test
    fun `source excerpts may omit their location`() {
        assertEquals(null, SourceExcerpt("source excerpt").location)
    }

    @Test
    fun `reports expose top-level and composite failures`() {
        val first = Query.Meaning(ControlSequence("first"))
        val second = Query.Meaning(ControlSequence("second"))
        val failure =
            QueryResult.Failure(
                first,
                InspectionDiagnostic(InspectionFailureKind.TOOL_ERROR, "broken", 1),
            )
        val composite =
            QueryResult.Inspect(
                query = Query.Inspect(ControlSequence("second")),
                meaning = FactResult.Failure(failure.diagnostic),
                value = FactResult.Success("1"),
                origin = FactResult.Unsupported("unsupported"),
                source = FactResult.Success(SourceExcerpt("source", null)),
            )
        val report =
            QueryReport(
                session = InspectionSession(TeXTarget.Plain()),
                results =
                    listOf(
                        failure,
                        QueryResult.Meaning(first, "macro"),
                        composite,
                    ),
            )

        assertEquals(listOf(failure), report.failures)
        assertEquals(2, report.diagnostics.size)
        assertTrue(report.hasFailure)
        assertFalse(QueryResult.Meaning(second, "undefined").hasFailure)
    }
}
