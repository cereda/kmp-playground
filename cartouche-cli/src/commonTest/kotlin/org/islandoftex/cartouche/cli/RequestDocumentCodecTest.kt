// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cli

import org.islandoftex.cartouche.ComponentDependency
import org.islandoftex.cartouche.ComponentKind
import org.islandoftex.cartouche.ControlSequence
import org.islandoftex.cartouche.DefinitionCatalogDetail
import org.islandoftex.cartouche.DefinitionCatalogScope
import org.islandoftex.cartouche.DefinitionVisibility
import org.islandoftex.cartouche.DocumentClass
import org.islandoftex.cartouche.EnvironmentFileDependency
import org.islandoftex.cartouche.InspectionContext
import org.islandoftex.cartouche.ModuleDependency
import org.islandoftex.cartouche.PGFKeyMode
import org.islandoftex.cartouche.PackageDependency
import org.islandoftex.cartouche.ProductDependency
import org.islandoftex.cartouche.Query
import org.islandoftex.cartouche.TeXEngine
import org.islandoftex.cartouche.TeXTarget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

private const val PLAIN_TARGET = """{"format":"plain","engine":"pdf"}"""
private const val LATEX_TARGET = """{"format":"latex","engine":"pdf"}"""
private const val CONTEXT_TARGET = """{"format":"context","engine":"luametatex"}"""
private const val MEANING_QUERY = """{"kind":"meaning","controlSequence":"x"}"""

class RequestDocumentCodecTest {
    @Test
    fun `a complete multi-plan document decodes all plan and query fields`() {
        val requests = RequestDocumentCodec.decode(COMPLETE_DOCUMENT)

        assertEquals(2, requests.size)
        assertEquals(listOf(BackendChoice.TEXDEF, BackendChoice.ENGINE), requests.map { it.backend })
        val session = requests[0].session
        assertEquals(TeXTarget.LaTeX(TeXEngine.LUA, development = true), session.target)
        assertEquals(DocumentClass("article", listOf("11pt")), session.documentClass)
        val dependency = assertIs<PackageDependency>(session.dependencies.single())
        assertEquals("amsmath", dependency.name)
        assertEquals(listOf("proof"), dependency.options)
        assertEquals(
            listOf(
                InspectionContext.Environment("itemize"),
                InspectionContext.Before("\\before"),
                InspectionContext.After("\\after"),
                InspectionContext.OtherCode("\\other"),
                InspectionContext.Preamble,
                InspectionContext.BeforeClass,
            ),
            session.contexts,
        )
        assertEquals(listOf("-file-line-error"), session.texOptions)
        assertEquals("/tmp/cartouche", session.temporaryDirectory)
        assertEquals(
            listOf(
                Query.Inspect(ControlSequence("section")),
                Query.Meaning(ControlSequence("meaning")),
                Query.Value(ControlSequence("value")),
                Query.Origin(ControlSequence("origin")),
                Query.Source(ControlSequence("source")),
                Query.EnvironmentEndpoints("quote"),
                Query.PGFKey("/tikz/draw", PGFKeyMode.EXACT),
                catalogQuery(),
                Query.ComponentMetadata("article", ComponentKind.CLASS),
            ),
            requests[0].queries,
        )
        assertEquals(TeXTarget.Plain(TeXEngine.XE), requests[1].session.target)
        assertEquals(
            "answers.tex",
            requests[1]
                .session.dependencies
                .single()
                .name,
        )
    }

    @Test
    fun `minimal documents use defaults and allow explicit nulls`() {
        val text =
            """
            {
              "schemaVersion": 1,
              "plans": [{
                "backend": "texdef",
                "session": {
                  "target": {"format": "latex", "engine": "pdf"},
                  "documentClass": null,
                  "temporaryDirectory": null
                },
                "queries": [
                  {"kind": "pgf-key", "path": "/key"},
                  {"kind": "definition-catalog"},
                  {"kind": "component-metadata", "componentKind": "package", "name": "x"}
                ]
              }]
            }
            """.trimIndent()

        val request = RequestDocumentCodec.decode(text).single()
        assertEquals(null, request.session.documentClass)
        assertEquals(null, request.session.temporaryDirectory)
        assertTrue(request.session.dependencies.isEmpty())
        assertTrue(request.session.contexts.isEmpty())
        assertTrue(request.session.texOptions.isEmpty())
        assertEquals(PGFKeyMode.COMMON, assertIs<Query.PGFKey>(request.queries[0]).mode)
        val catalog = assertIs<Query.DefinitionCatalog>(request.queries[1])
        assertEquals(DefinitionCatalogScope.SELECTED_COMPONENTS, catalog.scope)
        assertEquals(DefinitionVisibility.USER_LEVEL, catalog.visibility)
        assertEquals(DefinitionCatalogDetail.MEANINGS, catalog.detail)
    }

    @Test
    fun `ConTeXt request documents decode modules environment files and contexts`() {
        val request = RequestDocumentCodec.decode(CONTEXT_DOCUMENT).single()

        assertEquals(BackendChoice.ENGINE, request.backend)
        assertEquals(TeXTarget.Context(TeXEngine.LUAMETATEX), request.session.target)
        assertEquals(
            listOf(
                ModuleDependency("mymodule"),
                EnvironmentFileDependency("myenv.tex"),
                ProductDependency("myproduct.tex"),
                ComponentDependency("mycomponent.tex"),
            ),
            request.session.dependencies,
        )
        assertEquals(
            listOf(
                InspectionContext.Environment("itemize"),
                InspectionContext.Before("\\before"),
                InspectionContext.After("\\after"),
                InspectionContext.OtherCode("\\other"),
            ),
            request.session.contexts,
        )
        assertEquals(listOf("--compact"), request.session.texOptions)
        assertEquals("/tmp/cartouche", request.session.temporaryDirectory)
        assertEquals(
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
            ),
            request.queries,
        )
    }

    @Test
    fun `invalid JSON duplicate members and excessive nesting are rejected`() {
        assertMalformed("{not json")
        assertMalformed("[]")
        assertMalformed("""{"schemaVersion":1,"schemaVersion":1,"plans":[]}""")
        assertMalformed(
            """{"schemaVersion":1,"plans":[{"backend":"texdef","backend":"engine","session":{},"queries":[]}]}""",
        )
        assertMalformed("[".repeat(70) + "]".repeat(70))
    }

    @Test
    fun `strict JSON scanning accepts benign shapes and rejects structural duplicates`() {
        listOf(
            "",
            " \n\t ",
            "true",
            "null",
            "123",
            "\"text\"",
            "{}",
            "[]",
            """{"a":1,"b":[true,null,"x\"y",{"c":{}}]}""",
        ).forEach { StrictJsonMemberValidator.validate(it) }

        listOf(
            "{",
            "{\"a\"",
            "{\"a\":",
            "{\"a\":1",
            "{\"a\":1,",
            "{\"a\":1,\"b\":2",
            "[",
            "[1",
            "[1,",
            "{\"a\" 1}",
            "{\"a\":1]",
            "{\"a\":1,\"a\":2}",
            "{\"a\":1,\"\\u0061\":2}",
        ).forEach { assertMalformed(it) }
    }

    @Test
    fun `schema version and top-level fields are validated`() {
        assertMalformed("""{"schemaVersion":2,"plans":[]}""")
        assertMalformed("""{"schemaVersion":"1","plans":[]}""")
        assertMalformed("""{"schemaVersion":1.5,"plans":[]}""")
        assertMalformed("""{"plans":[]}""")
        assertMalformed("""{"schemaVersion":1,"plans":[]}""")
        assertMalformed("""{"schemaVersion":1,"plans":{}}""")
        assertMalformed("""{"schemaVersion":1,"plans":[],"extra":true}""")
        assertMalformed("""{"schemaVersion":{},"plans":[]}""")
    }

    @Test
    fun `plan structure is validated`() {
        assertMalformed(document(plan("nope", PLAIN_TARGET, MEANING_QUERY)))
        assertMalformed(document("""{"session":{"target":$PLAIN_TARGET},"queries":[$MEANING_QUERY]}"""))
        assertMalformed(document("""{"backend":"texdef","session":{"target":$PLAIN_TARGET}}"""))
        assertMalformed(document("""{"backend":"texdef","session":{"target":$PLAIN_TARGET},"queries":[]}"""))
        assertMalformed(document(plan("texdef", PLAIN_TARGET, MEANING_QUERY, ""","queries":{} """)))
        assertMalformed(
            document(plan("texdef", PLAIN_TARGET, """{"kind":"meaning","controlSequence":"bad name"}""")),
        )
    }

    @Test
    fun `plain request documents accept origin and source queries`() {
        val origin =
            RequestDocumentCodec
                .decode(
                    queryDocument("""{"kind":"origin","controlSequence":"x"}""", target = PLAIN_TARGET),
                ).single()
        val source =
            RequestDocumentCodec
                .decode(
                    queryDocument("""{"kind":"source","controlSequence":"x"}""", target = PLAIN_TARGET),
                ).single()

        assertEquals(listOf(Query.Origin(ControlSequence("x"))), origin.queries)
        assertEquals(listOf(Query.Source(ControlSequence("x"))), source.queries)
    }

    @Test
    fun `target fields are validated`() {
        assertMalformed(sessionDocument("""{"format":"plain"}"""))
        assertMalformed(sessionDocument("""{"format":"context","engine":"pdf"}"""))
        assertMalformed(sessionDocument("""{"format":"context","engine":"lua"}"""))
        assertMalformed(sessionDocument("""{"format":"context","engine":"xe"}"""))
        assertMalformed(sessionDocument("""{"format":"context"}"""))
        assertMalformed(
            sessionDocument("""{"format":"context","engine":"luametatex","development":true}"""),
        )
        assertMalformed(sessionDocument("""{"format":"plain","engine":"luametatex"}"""))
        assertMalformed(sessionDocument("""{"format":"latex","engine":"luametatex"}"""))
        assertMalformed(sessionDocument("""{"format":"plain","engine":"yamtex"}"""))
        assertMalformed(sessionDocument("""{"format":"plain","engine":"pdf","development":true}"""))
        assertMalformed(sessionDocument("""{"format":"plain","engine":"pdf","development":"false"}"""))
        assertMalformed(sessionDocument("""{"format":"plain","engine":"pdf","extra":1}"""))
        assertMalformed(sessionDocument("""{"format":"plain","engine":"pdf","development":[]}"""))
        assertMalformed(sessionDocument("""[]"""))
    }

    @Test
    fun `session fields are validated`() {
        val target = PLAIN_TARGET
        assertMalformed(sessionDocument(target, ""","documentClass":"article" """))
        assertMalformed(sessionDocument(target, ""","documentClass":{"name":"a","options":"x"}"""))
        assertMalformed(sessionDocument(target, ""","dependencies":{}"""))
        assertMalformed(
            sessionDocument(
                target,
                ""","dependencies":[{"kind":"package","name":"x"},{"kind":"package","name":"x"}]""",
            ),
        )
        assertMalformed(sessionDocument(target, ""","dependencies":[{"kind":"nope"}]"""))
        assertMalformed(sessionDocument(target, ""","dependencies":[{"kind":"package","name":"a b"}]"""))
        assertMalformed(sessionDocument(target, ""","dependencies":[{"kind":"input","path":"a b"}]"""))
        assertMalformed(sessionDocument(target, ""","contexts":{}"""))
        assertMalformed(sessionDocument(target, ""","contexts":[{"kind":"nope"}]"""))
        assertMalformed(sessionDocument(target, ""","contexts":[{"kind":"environment"}]"""))
        assertMalformed(sessionDocument(target, ""","contexts":[{"kind":"before","code":""}]"""))
        assertMalformed(sessionDocument(target, ""","contexts":[{"kind":"preamble","name":"x"}]"""))
        assertMalformed(sessionDocument(target, ""","texOptions":{}}"""))
        assertMalformed(sessionDocument(target, ""","texOptions":[1]}"""))
        assertMalformed(sessionDocument(target, ""","texOptions":[{}]}"""))
        assertMalformed(sessionDocument(target, ""","temporaryDirectory":1"""))
        assertMalformed(sessionDocument(target, ""","temporaryDirectory":[]"""))
        assertMalformed(sessionDocument(target, ""","contexts":[{"kind":"preamble"}]"""))
        assertMalformed(
            sessionDocument(
                LATEX_TARGET,
                ""","dependencies":[{"kind":"input","path":"answers.tex"}]""",
            ),
        )
    }

    @Test
    @Suppress("LongMethod")
    fun `ConTeXt session fields are validated`() {
        assertMalformed(
            sessionDocument(
                CONTEXT_TARGET,
                ""","documentClass":{"name":"article"}""",
            ),
        )
        assertMalformed(
            sessionDocument(
                CONTEXT_TARGET,
                ""","dependencies":[{"kind":"package","name":"amsmath"}]""",
            ),
        )
        assertMalformed(
            sessionDocument(
                CONTEXT_TARGET,
                ""","dependencies":[{"kind":"input","path":"answers.tex"}]""",
            ),
        )
        listOf(PLAIN_TARGET, LATEX_TARGET).forEach { target ->
            assertMalformed(
                sessionDocument(
                    target,
                    ""","dependencies":[{"kind":"module","name":"mymodule"}]""",
                ),
            )
            assertMalformed(
                sessionDocument(
                    target,
                    ""","dependencies":[{"kind":"environment-file","name":"myenv.tex"}]""",
                ),
            )
            assertMalformed(
                sessionDocument(
                    target,
                    ""","dependencies":[{"kind":"product","name":"myproduct.tex"}]""",
                ),
            )
            assertMalformed(
                sessionDocument(
                    target,
                    ""","dependencies":[{"kind":"component","name":"mycomponent.tex"}]""",
                ),
            )
        }
        listOf(
            ""","dependencies":[{"kind":"module"}]""",
            ""","dependencies":[{"kind":"module","name":"a b"}]""",
            ""","dependencies":[{"kind":"module","name":"x","path":"y"}]""",
            ""","dependencies":[{"kind":"environment-file"}]""",
            ""","dependencies":[{"kind":"environment-file","name":"two files"}]""",
            ""","dependencies":[{"kind":"environment-file","name":"x","path":"y"}]""",
            ""","dependencies":[{"kind":"product"}]""",
            ""","dependencies":[{"kind":"product","name":"two files"}]""",
            ""","dependencies":[{"kind":"product","name":"x","path":"y"}]""",
            ""","dependencies":[{"kind":"component"}]""",
            ""","dependencies":[{"kind":"component","name":"two files"}]""",
            ""","dependencies":[{"kind":"component","name":"x","path":"y"}]""",
        ).forEach { extra -> assertMalformed(sessionDocument(CONTEXT_TARGET, extra)) }
        assertMalformed(
            sessionDocument(CONTEXT_TARGET, ""","contexts":[{"kind":"preamble"}]"""),
        )
        assertMalformed(
            sessionDocument(CONTEXT_TARGET, ""","contexts":[{"kind":"before-class"}]"""),
        )
    }

    @Test
    fun `query fields are validated`() {
        assertMalformed(queryDocument("""{}"""))
        assertMalformed(queryDocument("""{"kind":"nope"}"""))
        assertMalformed(queryDocument("""{"kind":"inspect"}"""))
        assertMalformed(queryDocument("""{"kind":"meaning","controlSequence":1}"""))
        assertMalformed(queryDocument("""{"kind":"meaning","controlSequence":{}}"""))
        assertMalformed(queryDocument("""{"kind":"pgf-key","path":"/x","mode":[]}"""))
        assertMalformed(queryDocument("""{"kind":"value","controlSequence":"x","extra":1}"""))
        assertMalformed(queryDocument("""{"kind":"environment-endpoints"}"""))
        assertMalformed(queryDocument("""{"kind":"pgf-key","path":"/x","mode":"nope"}"""))
        assertMalformed(queryDocument("""{"kind":"pgf-key","path":""}"""))
        assertMalformed(queryDocument("""{"kind":"definition-catalog","scope":"nope"}"""))
        assertMalformed(queryDocument("""{"kind":"definition-catalog","visibility":"nope"}"""))
        assertMalformed(queryDocument("""{"kind":"definition-catalog","detail":"nope"}"""))
        assertMalformed(queryDocument("""{"kind":"definition-catalog","ignoredCommands":[1]}"""))
        assertMalformed(queryDocument("""{"kind":"definition-catalog","ignoredPatterns":["["]}"""))
        assertMalformed(queryDocument("""{"kind":"component-metadata","componentKind":"nope","name":"x"}"""))
        assertMalformed(
            queryDocument(
                """{"kind":"component-metadata","componentKind":"product","name":"x"}""",
                target = LATEX_TARGET,
            ),
        )
        assertMalformed(
            queryDocument(
                """{"kind":"component-metadata","componentKind":"component","name":"x"}""",
                target = PLAIN_TARGET,
            ),
        )
        assertMalformed(queryDocument("""{"kind":"component-metadata","componentKind":"package","name":"a b"}"""))
        assertMalformed(
            queryDocument("""{"kind":"pgf-key","path":"/x"}""", target = PLAIN_TARGET),
        )
        assertMalformed(
            queryDocument(
                """{"kind":"component-metadata","componentKind":"class","name":"article"}""",
                target = PLAIN_TARGET,
            ),
        )
        assertMalformed(
            queryDocument(
                MEANING_QUERY,
                target = PLAIN_TARGET,
                extra = ""","documentClass":{"name":"article"}""",
            ),
        )
        val namesCatalog =
            Query.DefinitionCatalog(
                scope = DefinitionCatalogScope.SELECTED_COMPONENTS,
                visibility = DefinitionVisibility.USER_LEVEL,
                detail = DefinitionCatalogDetail.NAMES,
            )
        val decoded =
            RequestDocumentCodec
                .decode(
                    queryDocument("""{"kind":"definition-catalog","detail":"names"}"""),
                ).single()
        assertEquals(namesCatalog, decoded.queries.single())
    }

    @Test
    fun `LaTeX-only queries are rejected for ConTeXt request documents`() {
        listOf(
            """{"kind":"pgf-key","path":"/x"}""",
            """{"kind":"component-metadata","componentKind":"package","name":"x"}""",
            """{"kind":"component-metadata","componentKind":"class","name":"x"}""",
        ).forEach { query ->
            assertMalformed(queryDocument(query, target = CONTEXT_TARGET))
        }
        val product =
            RequestDocumentCodec
                .decode(
                    queryDocument(
                        """{"kind":"component-metadata","componentKind":"product","name":"x"}""",
                        target = CONTEXT_TARGET,
                    ),
                ).single()
        val component =
            RequestDocumentCodec
                .decode(
                    queryDocument(
                        """{"kind":"component-metadata","componentKind":"component","name":"x"}""",
                        target = CONTEXT_TARGET,
                    ),
                ).single()
        assertEquals(
            listOf(Query.ComponentMetadata("x", ComponentKind.PRODUCT)),
            product.queries,
        )
        assertEquals(
            listOf(Query.ComponentMetadata("x", ComponentKind.COMPONENT)),
            component.queries,
        )
    }

    private fun document(plan: String): String = """{"schemaVersion":1,"plans":[$plan]}"""

    private fun plan(
        backend: String,
        target: String,
        query: String,
        extra: String = "",
    ): String = """{"backend":"$backend","session":{"target":$target$extra},"queries":[$query]}"""

    private fun sessionDocument(
        target: String,
        extra: String = "",
    ): String = document(plan("texdef", target, MEANING_QUERY, extra))

    private fun queryDocument(
        query: String,
        target: String = LATEX_TARGET,
        extra: String = "",
    ): String = document(plan("texdef", target, query, extra))

    private fun catalogQuery(): Query.DefinitionCatalog =
        Query.DefinitionCatalog(
            scope = DefinitionCatalogScope.SESSION,
            visibility = DefinitionVisibility.COMPLETE,
            detail = DefinitionCatalogDetail.FULL,
            ignoredCommands = setOf(ControlSequence("ignored"), ControlSequence("otherIgnored")),
            ignoredPatterns = listOf("private.*"),
        )

    private fun assertMalformed(text: String) {
        val failure = assertFailsWith<MalformedRequestException> { RequestDocumentCodec.decode(text) }
        assertTrue(failure.message.isNotBlank())
    }
}

private val CONTEXT_DOCUMENT =
    """
    {
      "schemaVersion": 1,
      "plans": [{
        "backend": "engine",
        "session": {
          "target": {"format": "context", "engine": "luametatex", "development": false},
          "dependencies": [
            {"kind": "module", "name": "mymodule"},
            {"kind": "environment-file", "name": "myenv.tex"},
            {"kind": "product", "name": "myproduct.tex"},
            {"kind": "component", "name": "mycomponent.tex"}
          ],
          "contexts": [
            {"kind": "environment", "name": "itemize"},
            {"kind": "before", "code": "\\before"},
            {"kind": "after", "code": "\\after"},
            {"kind": "other", "code": "\\other"}
          ],
          "texOptions": ["--compact"],
          "temporaryDirectory": "/tmp/cartouche"
        },
        "queries": [
          {"kind": "inspect", "controlSequence": "section"},
          {"kind": "meaning", "controlSequence": "section"},
          {"kind": "value", "controlSequence": "textwidth"},
          {"kind": "origin", "controlSequence": "section"},
          {"kind": "source", "controlSequence": "section"},
          {"kind": "environment-endpoints", "environmentName": "itemize"},
          {"kind": "definition-catalog"},
          {"kind": "component-metadata", "componentKind": "product", "name": "myproduct"},
          {"kind": "component-metadata", "componentKind": "component", "name": "mycomponent"}
        ]
      }]
    }
    """.trimIndent()

private val COMPLETE_DOCUMENT =
    """
    {
      "schemaVersion": 1,
      "plans": [
        {
          "backend": "texdef",
          "session": {
            "target": {"format": "latex", "engine": "lua", "development": true},
            "documentClass": {"name": "article", "options": ["11pt"]},
            "dependencies": [
              {"kind": "package", "name": "amsmath", "options": ["proof"]}
            ],
            "contexts": [
              {"kind": "environment", "name": "itemize"},
              {"kind": "before", "code": "\\before"},
              {"kind": "after", "code": "\\after"},
              {"kind": "other", "code": "\\other"},
              {"kind": "preamble"},
              {"kind": "before-class"}
            ],
            "texOptions": ["-file-line-error"],
            "temporaryDirectory": "/tmp/cartouche"
          },
          "queries": [
            {"kind": "inspect", "controlSequence": "section"},
            {"kind": "meaning", "controlSequence": "meaning"},
            {"kind": "value", "controlSequence": "value"},
            {"kind": "origin", "controlSequence": "origin"},
            {"kind": "source", "controlSequence": "source"},
            {"kind": "environment-endpoints", "environmentName": "quote"},
            {"kind": "pgf-key", "path": "/tikz/draw", "mode": "exact"},
            {
              "kind": "definition-catalog",
              "scope": "session",
              "visibility": "complete",
              "detail": "full",
              "ignoredCommands": ["ignored", "\\otherIgnored"],
              "ignoredPatterns": ["private.*"]
            },
            {"kind": "component-metadata", "componentKind": "class", "name": "article"}
          ]
        },
        {
          "backend": "engine",
          "session": {
            "target": {"format": "plain", "engine": "xe"},
            "dependencies": [{"kind": "input", "path": "answers.tex"}]
          },
          "queries": [{"kind": "meaning", "controlSequence": "foo"}]
        }
      ]
    }
    """.trimIndent()
