// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.spi

import org.islandoftex.cartouche.ComponentDependency
import org.islandoftex.cartouche.ComponentKind
import org.islandoftex.cartouche.ControlSequence
import org.islandoftex.cartouche.DocumentClass
import org.islandoftex.cartouche.EnvironmentFileDependency
import org.islandoftex.cartouche.InputDependency
import org.islandoftex.cartouche.InspectionContext
import org.islandoftex.cartouche.InspectionSession
import org.islandoftex.cartouche.InvalidRequestException
import org.islandoftex.cartouche.ModuleDependency
import org.islandoftex.cartouche.PackageDependency
import org.islandoftex.cartouche.ProductDependency
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.TeXDependency
import org.islandoftex.cartouche.TeXTarget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class InspectionSessionTest {
    @Test
    fun `a plain session accepts common configuration and meaning`() {
        val session =
            InspectionSession(
                target = TeXTarget.Plain(),
                dependencies = listOf(InputDependency("answers.tex")),
                contexts = listOf(InspectionContext.Before("\\relax")),
            )

        session.validate(Query.Meaning(ControlSequence("noindent")))
        session.validate(Query.Origin(ControlSequence("noindent")))
        session.validate(Query.Source(ControlSequence("noindent")))
    }

    @Test
    fun `a LaTeX session accepts LaTeX configuration and origin`() {
        val session =
            InspectionSession(
                target = TeXTarget.LaTeX(),
                documentClass = DocumentClass("article"),
                dependencies = listOf(PackageDependency("amsmath")),
                contexts = listOf(InspectionContext.Preamble),
            )

        session.validate(Query.Origin(ControlSequence("section")))
    }

    @Test
    fun `a plain session rejects LaTeX-only queries`() {
        val session = InspectionSession(target = TeXTarget.Plain())

        listOf(
            Query.PGFKey("/tikz/x"),
            Query.ComponentMetadata("article", org.islandoftex.cartouche.ComponentKind.CLASS),
        ).forEach { query ->
            val failure =
                assertFailsWith<InvalidRequestException> {
                    session.validate(query)
                }
            assertTrue(failure.message.orEmpty().contains(query.kindName))
        }
    }

    @Test
    fun `a plain session rejects a document class`() {
        assertFailsWith<InvalidRequestException> {
            InspectionSession(
                target = TeXTarget.Plain(),
                documentClass = DocumentClass("article"),
            )
        }
    }

    @Test
    fun `a plain session rejects a package`() {
        assertFailsWith<InvalidRequestException> {
            InspectionSession(
                target = TeXTarget.Plain(),
                dependencies = listOf(PackageDependency("amsmath")),
            )
        }
    }

    @Test
    fun `a plain session rejects a LaTeX-only context`() {
        assertFailsWith<InvalidRequestException> {
            InspectionSession(
                target = TeXTarget.Plain(),
                contexts = listOf(InspectionContext.BeforeClass),
            )
        }
    }

    @Test
    fun `a LaTeX session rejects a plain input file`() {
        assertFailsWith<InvalidRequestException> {
            InspectionSession(
                target = TeXTarget.LaTeX(),
                dependencies = listOf(InputDependency("answers.tex")),
            )
        }
    }

    @Test
    fun `a ConTeXt session accepts modules environment files and common queries`() {
        val session =
            InspectionSession(
                target = TeXTarget.Context(),
                dependencies =
                    listOf(
                        ModuleDependency("mymodule"),
                        EnvironmentFileDependency("myenv.tex"),
                        ProductDependency("myproduct"),
                        ComponentDependency("mycomponent.tex"),
                    ),
                contexts =
                    listOf(
                        InspectionContext.Environment("itemize"),
                        InspectionContext.Before("\\relax"),
                        InspectionContext.After("\\relax"),
                        InspectionContext.OtherCode("\\relax"),
                    ),
            )

        listOf(
            Query.Inspect(ControlSequence("section")),
            Query.Meaning(ControlSequence("section")),
            Query.Value(ControlSequence("textwidth")),
            Query.Origin(ControlSequence("section")),
            Query.Source(ControlSequence("section")),
            Query.EnvironmentEndpoints("itemize"),
            Query.DefinitionCatalog(),
            Query.ComponentMetadata("myproduct", ComponentKind.PRODUCT),
            Query.ComponentMetadata("mycomponent", ComponentKind.COMPONENT),
        ).forEach(session::validate)
    }

    @Test
    fun `a ConTeXt session rejects LaTeX-only configuration`() {
        assertFailsWith<InvalidRequestException> {
            InspectionSession(
                target = TeXTarget.Context(),
                documentClass = DocumentClass("article"),
            )
        }
        assertFailsWith<InvalidRequestException> {
            InspectionSession(
                target = TeXTarget.Context(),
                dependencies = listOf(PackageDependency("amsmath")),
            )
        }
        assertFailsWith<InvalidRequestException> {
            InspectionSession(
                target = TeXTarget.Context(),
                dependencies = listOf(InputDependency("answers.tex")),
            )
        }
        listOf<InspectionContext<*>>(
            InspectionContext.Preamble,
            InspectionContext.BeforeClass,
        ).forEach { context ->
            assertFailsWith<InvalidRequestException> {
                InspectionSession(
                    target = TeXTarget.Context(),
                    contexts = listOf(context),
                )
            }
        }
    }

    @Test
    fun `a ConTeXt session rejects LaTeX-only queries`() {
        val session = InspectionSession(target = TeXTarget.Context())

        listOf(
            Query.PGFKey("/tikz/x"),
            Query.ComponentMetadata("article", ComponentKind.CLASS),
            Query.ComponentMetadata("amsmath", ComponentKind.PACKAGE),
        ).forEach { query ->
            val failure =
                assertFailsWith<InvalidRequestException> {
                    session.validate(query)
                }
            assertTrue(failure.message.orEmpty().contains(query.kindName))
        }
    }

    @Test
    fun `a LaTeX session rejects ConTeXt component metadata`() {
        val session = InspectionSession(target = TeXTarget.LaTeX())

        listOf(
            Query.ComponentMetadata("myproduct", ComponentKind.PRODUCT),
            Query.ComponentMetadata("mycomponent", ComponentKind.COMPONENT),
        ).forEach { query ->
            val failure =
                assertFailsWith<InvalidRequestException> {
                    session.validate(query)
                }
            assertTrue(failure.message.orEmpty().contains(query.kindName))
        }
    }

    @Test
    fun `component metadata diagnostics name the required target`() {
        val plainFailure =
            assertFailsWith<InvalidRequestException> {
                InspectionSession(TeXTarget.Plain())
                    .validate(Query.ComponentMetadata("article", ComponentKind.CLASS))
            }
        assertEquals(
            "The component metadata query for 'CLASS' requires a LaTeX target.",
            plainFailure.message,
        )

        val contextFailure =
            assertFailsWith<InvalidRequestException> {
                InspectionSession(TeXTarget.Context())
                    .validate(Query.ComponentMetadata("amsmath", ComponentKind.PACKAGE))
            }
        assertEquals(
            "The component metadata query for 'PACKAGE' requires a LaTeX target.",
            contextFailure.message,
        )

        val latexFailure =
            assertFailsWith<InvalidRequestException> {
                InspectionSession(TeXTarget.LaTeX())
                    .validate(Query.ComponentMetadata("myproduct", ComponentKind.PRODUCT))
            }
        assertEquals(
            "The component metadata query for 'PRODUCT' requires a ConTeXt target.",
            latexFailure.message,
        )
    }

    @Test
    fun `plain and LaTeX sessions reject ConTeXt dependencies`() {
        listOf(TeXTarget.Plain(), TeXTarget.LaTeX()).forEach { target ->
            listOf<TeXDependency<*>>(
                ModuleDependency("mymodule"),
                EnvironmentFileDependency("myenv.tex"),
                ProductDependency("myproduct"),
                ComponentDependency("mycomponent.tex"),
            ).forEach { dependency ->
                assertFailsWith<InvalidRequestException> {
                    InspectionSession(
                        target = target,
                        dependencies = listOf(dependency),
                    )
                }
            }
        }
    }

    @Test
    fun `opaque TeX options remain ordered arguments`() {
        val options = listOf("-file-line-error", "job name=with space")
        val session =
            InspectionSession(
                target = TeXTarget.Plain(),
                texOptions = options,
            )

        assertEquals(options, session.texOptions)
    }

    @Test
    fun `a session rejects malformed invocation options and temporary directories`() {
        assertFailsWith<IllegalArgumentException> {
            InspectionSession(
                target = TeXTarget.Plain(),
                texOptions = listOf(" "),
            )
        }
        assertFailsWith<IllegalArgumentException> {
            InspectionSession(
                target = TeXTarget.Plain(),
                texOptions = listOf("bad\u0000option"),
            )
        }
        assertFailsWith<IllegalArgumentException> {
            InspectionSession(
                target = TeXTarget.Plain(),
                temporaryDirectory = " ",
            )
        }
    }
}
