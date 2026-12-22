// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine.internal

import org.islandoftex.cartouche.engine.FakeEngineFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

private val commonDefinitionForms =
    listOf(
        "\\def\\answer{body}",
        "\\gdef\\answer{body}",
        "\\edef\\answer{body}",
        "\\xdef\\answer{body}",
        "\\global\\def\\answer{body}",
        "\\long\\def\\answer{body}",
        "\\global\\long\\def\\answer{body}",
        "\\protected\\def\\answer{body}",
        "\\unexpanded\\def\\answer{body}",
        "\\permanent\\def\\answer{body}",
        "\\cdef\\answer{body}",
        "\\let\\answer=\\other",
        "\\futurelet\\answer\\other",
        "\\newcommand\\answer{body}",
        "\\newcommand{\\answer}{body}",
        "\\renewcommand\\answer{body}",
        "\\providecommand\\answer{body}",
        "\\DeclareRobustCommand\\answer{body}",
        "\\DeclareTextCommand{\\answer}{body}",
        "\\DeclareTextFontCommand{\\answer}{\\other}",
        "\\DeclareMathOperator\\answer",
        "\\DeclareSymbolFont\\answer",
        "\\DeclareMathAlphabet\\answer",
        "\\DeclareRobustFont\\answer",
        "\\NewDocumentCommand\\answer{body}",
        "\\RenewDocumentCommand\\answer{body}",
        "\\ProvideDocumentCommand\\answer{body}",
        "\\DeclareDocumentCommand\\answer{body}",
        "\\NewExpandableDocumentCommand\\answer{body}",
        "\\RenewExpandableDocumentCommand\\answer{body}",
        "\\ProvideExpandableDocumentCommand\\answer{body}",
        "\\DeclareExpandableDocumentCommand\\answer{body}",
        "\\DeclareDocumentEnvironment{answer}{}{}",
        "\\DeclareTextFontDefault\\answer",
        "\\newfont\\answer",
        "\\newfontfamily\\answer",
        "\\newcount\\answer",
        "\\countdef\\answer=1",
        "\\newdimen\\answer",
        "\\dimendef\\answer=1",
        "\\newskip\\answer",
        "\\skipdef\\answer=1",
        "\\newtoks\\answer",
        "\\toksdef\\answer=1",
        "\\newbox\\answer",
        "\\chardef\\answer=1",
        "\\mathchardef\\answer=1",
        "\\newread\\answer",
        "\\newwrite\\answer",
        "\\newinsert\\answer",
        "\\newmuskip\\answer",
        "\\cs_new:Npn \\answer",
        "\\cs_set:Npn \\answer",
        "\\cs_new:Nn \\answer",
        "\\cs_set_protected:Npn \\answer",
        "\\cs_define:Nnn \\answer",
        "\\cs_new_eq:NN \\answer \\other",
        "\\cs_set_eq:NN \\answer \\other",
        "\\cs_new_eq:NN\\answer\\other",
        "\\cs_set:Nn\\answer",
    )

class EngineSourceLocatorTest {
    @Test
    fun `an absolute origin file is scanned first`() {
        val fileSystem = FakeEngineFileSystem()
        fileSystem.files["/tex/article.cls"] = "\\newcommand\\section{body}\n"
        fileSystem.files["/tex/latex.ltx"] = "\\newcommand\\section{older}\n"
        fileSystem.files["/work/job.fls"] = "INPUT /tex/article.cls\n"

        val location =
            locate(
                fileSystem = fileSystem,
                controlSequenceName = "section",
                originFile = "/tex/article.cls",
            )

        assertEquals("/tex/article.cls", location?.path)
        assertEquals(1, location?.line)
        assertEquals("\\newcommand\\section{body}", location?.excerpt)
    }

    @Test
    fun `a relative origin file is matched against the recorder`() {
        val fileSystem = FakeEngineFileSystem()
        fileSystem.files["/tex/base/article.cls"] = "\\def\\section#1{body}\n"
        fileSystem.files["/work/job.fls"] =
            "PWD /\nINPUT ./tex/base/article.cls\n"

        val location =
            locate(
                fileSystem = fileSystem,
                controlSequenceName = "section",
                originFile = "article.cls",
            )

        assertEquals("/tex/base/article.cls", location?.path)
    }

    @Test
    fun `an earlier format definition takes precedence over a later redefinition`() {
        val fileSystem = FakeEngineFileSystem()
        fileSystem.files["/tex/article.cls"] = "\\cs_set_eq:NN\\section\\other\n"
        fileSystem.files["/tex/latex.ltx"] = "\\newcommand\\section{older}\n"
        fileSystem.files["/work/job.fls"] = "INPUT /tex/article.cls\nINPUT /tex/latex.ltx\n"

        val location =
            locate(
                fileSystem = fileSystem,
                controlSequenceName = "section",
                originFile = "/tex/article.cls",
                formatSourcePath = "/tex/latex.ltx",
            )

        assertEquals("/tex/latex.ltx", location?.path)
        assertEquals(1, location?.line)
        assertEquals("\\newcommand\\section{older}", location?.excerpt)
    }

    @Test
    fun `a preloaded definition is found in the format source`() {
        val fileSystem = FakeEngineFileSystem()
        fileSystem.files["/tex/latex.ltx"] =
            "\\DeclareTextFontCommand{\\emph}{\\em}\n"
        fileSystem.files["/work/job.fls"] = "INPUT /tex/latex.ltx\n"

        val location =
            locate(
                fileSystem = fileSystem,
                controlSequenceName = "emph",
                originFile = null,
                formatSourcePath = "/tex/latex.ltx",
            )

        assertEquals("/tex/latex.ltx", location?.path)
        assertEquals(1, location?.line)
    }

    @Test
    fun `the earliest definition in the format source is selected`() {
        val fileSystem = FakeEngineFileSystem()
        fileSystem.files["/tex/latex.ltx"] =
            "\\newcommand\\foo{one}\n\\renewcommand\\foo{two}\n"
        fileSystem.files["/work/job.fls"] = "INPUT /tex/latex.ltx\n"

        val location =
            locate(
                fileSystem = fileSystem,
                controlSequenceName = "foo",
                originFile = null,
                formatSourcePath = "/tex/latex.ltx",
            )

        assertEquals("/tex/latex.ltx", location?.path)
        assertEquals(1, location?.line)
        assertEquals("\\newcommand\\foo{one}", location?.excerpt)
    }

    @Test
    fun `a nested local definition does not shadow a top-level LaTeX alias`() {
        val fileSystem = FakeEngineFileSystem()
        fileSystem.files["/tex/latex.ltx"] =
            "\\protected\\long\\def\\typeout#1{\\begingroup\n" +
            "  \\def\\par{^^J^^J}%\n" +
            "  \\endgroup}\n" +
            "\\cs_set_eq:NN \\par \\para_end:\n"
        val location =
            locate(
                fileSystem = fileSystem,
                controlSequenceName = "par",
                originFile = null,
                formatSourcePath = "/tex/latex.ltx",
            )

        assertEquals("/tex/latex.ltx", location?.path)
        assertEquals(4, location?.line)
        assertEquals("\\cs_set_eq:NN \\par \\para_end:", location?.excerpt)
    }

    @Test
    fun `a unique recorder definition is the conservative fallback`() {
        val fileSystem = FakeEngineFileSystem()
        fileSystem.files["/tex/package.sty"] = "\\newcommand\\answer{42}\n"
        fileSystem.files["/work/job.fls"] =
            "PWD /\nINPUT ./tex/package.sty\nINPUT ./tex/package.sty\n"

        val location =
            locate(
                fileSystem = fileSystem,
                controlSequenceName = "answer",
                originFile = null,
            )

        assertEquals("/tex/package.sty", location?.path)
    }

    @Test
    fun `the earliest recorder definition is selected`() {
        val fileSystem = FakeEngineFileSystem()
        fileSystem.files["/tex/one.sty"] = "\\newcommand\\answer{one}\n"
        fileSystem.files["/tex/two.sty"] = "\\def\\answer{two}\n"
        fileSystem.files["/work/job.fls"] = "INPUT /tex/one.sty\nINPUT /tex/two.sty\n"

        val location =
            locate(
                fileSystem = fileSystem,
                controlSequenceName = "answer",
                originFile = null,
            )

        assertEquals("/tex/one.sty", location?.path)
        assertEquals(1, location?.line)
        assertEquals("\\newcommand\\answer{one}", location?.excerpt)
    }

    @Test
    fun `the earliest definition in one recorder file is selected`() {
        val fileSystem = FakeEngineFileSystem()
        fileSystem.files["/tex/package.sty"] =
            "\\newcommand\\answer{one}\n\\renewcommand\\answer{two}\n"
        fileSystem.files["/work/job.fls"] = "INPUT /tex/package.sty\n"

        val location =
            locate(
                fileSystem = fileSystem,
                controlSequenceName = "answer",
                originFile = null,
            )

        assertEquals("/tex/package.sty", location?.path)
        assertEquals(1, location?.line)
        assertEquals("\\newcommand\\answer{one}", location?.excerpt)
    }

    @Test
    fun `common definition forms are recognized`() {
        commonDefinitionForms.forEachIndexed { index, definition ->
            val fileSystem = FakeEngineFileSystem()
            val path = "/tex/definition-$index.sty"
            fileSystem.files[path] = "$definition\n"
            fileSystem.files["/work/job.fls"] = "INPUT $path\n"

            val location =
                locate(
                    fileSystem = fileSystem,
                    controlSequenceName = "answer",
                    originFile = null,
                )

            assertNotNull(location, "Definition was not recognized: $definition")
            assertEquals(path, location.path)
        }
    }

    @Test
    fun `expandafter before a direct definition is not treated as a definition`() {
        val fileSystem = FakeEngineFileSystem()
        fileSystem.files["/tex/package.sty"] = "\\expandafter\\def\\answer{body}\n"
        fileSystem.files["/work/job.fls"] = "INPUT /tex/package.sty\n"

        assertNull(
            locate(
                fileSystem = fileSystem,
                controlSequenceName = "answer",
                originFile = null,
            ),
        )
    }

    @Test
    fun `declarations split across lines are recognized`() {
        val definitions =
            mapOf(
                "\\newcommand\n\\answer{body}" to 2,
                "\\def\n\\answer{body}" to 2,
                "\\cs_new:Npn\n\\answer" to 2,
            )

        definitions.forEach { (definition, expectedLines) ->
            val fileSystem = FakeEngineFileSystem()
            val path = "/tex/multiline.sty"
            fileSystem.files[path] = "$definition\n"
            fileSystem.files["/work/job.fls"] = "INPUT $path\n"

            val location =
                locate(
                    fileSystem = fileSystem,
                    controlSequenceName = "answer",
                    originFile = null,
                )

            assertNotNull(location, "Definition was not recognized: $definition")
            assertEquals(path, location.path)
            assertEquals(expectedLines, location.excerpt.lines().size)
        }
    }

    @Test
    fun `verbatim text is not treated as executable source`() {
        val fileSystem = FakeEngineFileSystem()
        val path = "/tex/verbatim.sty"
        fileSystem.files[path] =
            "\\begin{verbatim}\n" +
            "\\newcommand\\answer{body}\n" +
            "\\end{verbatim}\n" +
            "\\newcommand\\answer{real}\n"
        fileSystem.files["/work/job.fls"] = "INPUT $path\n"

        val location =
            locate(
                fileSystem = fileSystem,
                controlSequenceName = "answer",
                originFile = null,
            )

        assertEquals(4, location?.line)
        assertEquals("\\newcommand\\answer{real}", location?.excerpt)
    }

    @Test
    fun `inline verbatim text is not treated as executable source`() {
        val fileSystem = FakeEngineFileSystem()
        val path = "/tex/inline-verbatim.sty"
        fileSystem.files[path] =
            "\\verb|\\newcommand\\answer{body}|\n" +
            "\\newcommand\\answer{real}\n"
        fileSystem.files["/work/job.fls"] = "INPUT $path\n"

        val location =
            locate(
                fileSystem = fileSystem,
                controlSequenceName = "answer",
                originFile = null,
            )

        assertEquals(2, location?.line)
        assertEquals("\\newcommand\\answer{real}", location?.excerpt)
    }

    @Test
    fun `literal csname definitions are mapped to their declaration`() {
        val definitions =
            mapOf(
                "dynamic" to "\\def\\csname dynamic\\endcsname{body}",
                "expanded" to "\\expandafter\\def\\csname expanded\\endcsname{body}",
                "globalDynamic" to "\\global\\gdef\\csname globalDynamic\\endcsname{body}",
            )

        definitions.forEach { (name, definition) ->
            val fileSystem = FakeEngineFileSystem()
            val path = "/tex/dynamic.sty"
            fileSystem.files[path] = "$definition\n"
            fileSystem.files["/work/job.fls"] = "INPUT $path\n"

            val location =
                locate(
                    fileSystem = fileSystem,
                    controlSequenceName = name,
                    originFile = null,
                )

            assertNotNull(location, "Definition was not recognized: $definition")
            assertEquals(path, location.path)
        }
    }

    @Test
    fun `generated definitions are mapped to their declaration`() {
        val definitions =
            mapOf(
                "ifflag" to "\\newif\\ifflag",
                "flagtrue" to "\\newif\\ifflag",
                "flagfalse" to "\\newif\\ifflag",
                "environment" to "\\newenvironment{environment}{}{}",
                "endenvironment" to "\\newenvironment{environment}{}{}",
                "renewenvironment" to "\\renewenvironment{renewenvironment}{}{}",
                "provideenvironment" to "\\provideenvironment{provideenvironment}{}{}",
                "documentenvironment" to "\\NewDocumentEnvironment{documentenvironment}{}{}",
                "enddocumentenvironment" to "\\NewDocumentEnvironment{documentenvironment}{}{}",
                "renewdocumentenvironment" to
                    "\\RenewDocumentEnvironment{renewdocumentenvironment}{}{}",
                "providedocumentenvironment" to
                    "\\ProvideDocumentEnvironment{providedocumentenvironment}{}{}",
                "theorem" to "\\newtheorem{theorem}{Theorem}",
                "endtheorem" to "\\newtheorem{theorem}{Theorem}",
                "thetheorem" to "\\newtheorem{theorem}{Theorem}",
                "c@theorem" to "\\newtheorem{theorem}{Theorem}",
                "length" to "\\newlength{\\length}",
                "thecounter" to "\\newcounter{counter}",
                "c@counter" to "\\newcounter{counter}",
                "ifboolean" to "\\newbool{boolean}",
                "booleantrue" to "\\newbool{boolean}",
                "booleanfalse" to "\\newbool{boolean}",
                "bothtrue" to "\\newbool{both}",
                "ifrenewifflag" to "\\renewif\\ifrenewifflag",
                "ifprovideifflag" to "\\provideif\\ifprovideifflag",
                "ifrenewboolflag" to "\\renewbool{renewboolflag}",
                "ifprovideboolflag" to "\\providebool{provideboolflag}",
            )

        definitions.forEach { (name, definition) ->
            val fileSystem = FakeEngineFileSystem()
            val path = "/tex/generated.sty"
            fileSystem.files[path] = "$definition\n"
            fileSystem.files["/work/job.fls"] = "INPUT $path\n"

            val location =
                locate(
                    fileSystem = fileSystem,
                    controlSequenceName = name,
                    originFile = null,
                )

            assertNotNull(location, "Definition was not recognized: $definition")
            assertEquals(path, location.path)
        }
    }

    @Test
    fun `invalid newlength forms are not recognized`() {
        val fileSystem = FakeEngineFileSystem()
        val path = "/tex/generated.sty"
        fileSystem.files[path] =
            "\\newlength*{\\length}\n" +
            "\\newlength{length}\n" +
            "\\newlength{\\length}{12pt}\n"
        fileSystem.files["/work/job.fls"] = "INPUT $path\n"

        assertNull(
            locate(
                fileSystem = fileSystem,
                controlSequenceName = "length",
                originFile = null,
            ),
        )
        assertNull(
            locate(
                fileSystem = fileSystem,
                controlSequenceName = "c@length",
                originFile = null,
            ),
        )
    }

    @Test
    fun `boolean declarations map only the names they generate`() {
        val fileSystem = FakeEngineFileSystem()
        val path = "/tex/generated.sty"
        fileSystem.files[path] =
            "\\newbool{flag}\n" +
            "\\newbool{flagtrue}\n" +
            "\\newcounter{counter}\n"
        fileSystem.files["/work/job.fls"] = "INPUT $path\n"

        assertNull(
            locate(
                fileSystem = fileSystem,
                controlSequenceName = "flag",
                originFile = null,
            ),
        )
        assertNull(
            locate(
                fileSystem = fileSystem,
                controlSequenceName = "counter",
                originFile = null,
            ),
        )
        val flag =
            locate(
                fileSystem = fileSystem,
                controlSequenceName = "flagtrue",
                originFile = null,
            )
        assertNotNull(flag)
        assertEquals(1, flag.line)
    }

    @Test
    fun `comments and longer command names are handled conservatively`() {
        val fileSystem = FakeEngineFileSystem()
        fileSystem.files["/tex/package.sty"] =
            "% \\newcommand\\answer{commented}\n" +
            "\\newcommand\\answerExtra{other}\n" +
            "\\newcommand\\answer{body}\n"
        fileSystem.files["/work/job.fls"] = "INPUT /tex/package.sty\n"

        val location =
            locate(
                fileSystem = fileSystem,
                controlSequenceName = "answer",
                originFile = null,
            )

        assertEquals(3, location?.line)
    }

    @Test
    fun `an escaped percent does not start a comment`() {
        val fileSystem = FakeEngineFileSystem()
        fileSystem.files["/tex/package.sty"] = "\\% \\newcommand\\answer{body}\n"
        fileSystem.files["/work/job.fls"] = "INPUT /tex/package.sty\n"

        val location =
            locate(
                fileSystem = fileSystem,
                controlSequenceName = "answer",
                originFile = null,
            )

        assertEquals(1, location?.line)
    }

    @Test
    fun `an excerpt follows balanced braces and is bounded`() {
        val fileSystem = FakeEngineFileSystem()
        val longBody = (1..250).joinToString("\n") { "line $it" }
        fileSystem.files["/tex/package.sty"] =
            "\\newcommand\\answer{%\n$longBody\n}\n"
        fileSystem.files["/work/job.fls"] = "INPUT /tex/package.sty\n"

        val location =
            locate(
                fileSystem = fileSystem,
                controlSequenceName = "answer",
                originFile = null,
            )

        assertEquals(200, location?.excerpt?.lines()?.size)
    }

    @Test
    fun `a Windows absolute origin is not joined to the working directory`() {
        val fileSystem = FakeEngineFileSystem()
        fileSystem.files["C:\\tex\\article.cls"] = "\\newcommand\\section{body}\n"

        val location =
            locate(
                fileSystem = fileSystem,
                controlSequenceName = "section",
                originFile = "C:\\tex\\article.cls",
            )

        assertEquals("C:\\tex\\article.cls", location?.path)
    }

    @Test
    fun `a relative origin without a recorder match uses the working directory`() {
        val fileSystem = FakeEngineFileSystem()
        fileSystem.files["/work/article.cls"] = "\\newcommand\\section{body}\n"
        fileSystem.files["/work/job.fls"] = "INPUT /tex/other.cls\n"

        val location =
            locate(
                fileSystem = fileSystem,
                controlSequenceName = "section",
                originFile = "article.cls",
            )

        assertEquals("/work/article.cls", location?.path)
    }

    @Test
    fun `an ambiguous relative origin is not resolved to the first recorder match`() {
        val fileSystem = FakeEngineFileSystem()
        fileSystem.files["/one/config.sty"] = "\\newcommand\\answer{one}\n"
        fileSystem.files["/two/config.sty"] = "\\newcommand\\answer{two}\n"
        fileSystem.files["/work/job.fls"] =
            "INPUT /one/config.sty\n" +
            "INPUT /two/config.sty\n"
        val locator = EngineSourceLocator(fileSystem, fileSystem.currentDirectory())

        assertNull(locator.resolveOriginFile("config.sty", "/work/job.fls"))
        assertNull(
            locate(
                fileSystem = fileSystem,
                controlSequenceName = "answer",
                originFile = "config.sty",
            ),
        )
    }

    @Test
    fun `a resolved origin path is normalized`() {
        val fileSystem = FakeEngineFileSystem()
        val locator = EngineSourceLocator(fileSystem, fileSystem.currentDirectory())

        assertEquals(
            "/tex/article.cls",
            locator.resolveOriginFile("/tex/base/../article.cls", "/work/job.fls"),
        )
        assertEquals(
            "/work/article.cls",
            locator.resolveOriginFile("sub/../article.cls", "/work/job.fls"),
        )
    }

    @Test
    fun `an empty format source falls back to the recorder`() {
        val fileSystem = FakeEngineFileSystem()
        fileSystem.files["/tex/latex.ltx"] = "no definition here\n"
        fileSystem.files["/tex/package.sty"] = "\\newcommand\\answer{body}\n"
        fileSystem.files["/work/job.fls"] = "INPUT /tex/latex.ltx\nINPUT /tex/package.sty\n"

        val location =
            locate(
                fileSystem = fileSystem,
                controlSequenceName = "answer",
                originFile = null,
                formatSourcePath = "/tex/latex.ltx",
            )

        assertEquals("/tex/package.sty", location?.path)
    }

    @Test
    fun `a punctuation-ending control sequence has an exact boundary`() {
        val fileSystem = FakeEngineFileSystem()
        fileSystem.files["/tex/package.sty"] = "\\newcommand{\\foo?}{body}\n"
        fileSystem.files["/work/job.fls"] = "INPUT /tex/package.sty\n"

        val location =
            locate(
                fileSystem = fileSystem,
                controlSequenceName = "foo?",
                originFile = null,
            )

        assertEquals(1, location?.line)
    }

    @Test
    fun `a numeric control sequence has an exact boundary`() {
        val fileSystem = FakeEngineFileSystem()
        fileSystem.files["/tex/package.sty"] = "\\newcommand\\foo12{body}\n"
        fileSystem.files["/work/job.fls"] = "INPUT /tex/package.sty\n"

        val location =
            locate(
                fileSystem = fileSystem,
                controlSequenceName = "foo1",
                originFile = null,
            )

        assertNull(location)
    }

    @Test
    fun `a LaTeX3 control sequence does not match a longer internal name`() {
        val fileSystem = FakeEngineFileSystem()
        fileSystem.files["/tex/package.sty"] = "\\cs_new:Npn \\answer:other\n"
        fileSystem.files["/work/job.fls"] = "INPUT /tex/package.sty\n"

        assertNull(
            locate(
                fileSystem = fileSystem,
                controlSequenceName = "answer",
                originFile = null,
            ),
        )
    }

    @Test
    fun `a rooted Windows path is not joined to the working directory`() {
        val fileSystem = FakeEngineFileSystem()
        fileSystem.files["\\tex\\article.cls"] = "\\newcommand\\section{body}\n"

        val location =
            locate(
                fileSystem = fileSystem,
                controlSequenceName = "section",
                originFile = "\\tex\\article.cls",
            )

        assertEquals("\\tex\\article.cls", location?.path)
    }

    @Test
    fun `a recorder without a working-directory record uses the configured directory`() {
        val fileSystem = FakeEngineFileSystem()
        fileSystem.files["/work/package.sty"] = "\\newcommand\\answer{body}\n"
        fileSystem.files["/work/job.fls"] = "INPUT package.sty\nINPUT \n"

        val location =
            locate(
                fileSystem = fileSystem,
                controlSequenceName = "answer",
                originFile = null,
            )

        assertEquals("/work/package.sty", location?.path)
    }

    @Test
    fun `an unreadable or absent recorder yields no fallback`() {
        val fileSystem = FakeEngineFileSystem()
        fileSystem.files["/tex/package.sty"] = "\\newcommand\\answer{body}\n"

        val location =
            locate(
                fileSystem = fileSystem,
                controlSequenceName = "answer",
                originFile = null,
            )

        assertNull(location)
    }

    private fun locate(
        fileSystem: FakeEngineFileSystem,
        controlSequenceName: String,
        originFile: String?,
        formatSourcePath: String? = null,
    ): EngineDefinitionLocation? =
        EngineSourceLocator(fileSystem, fileSystem.currentDirectory()).locate(
            controlSequenceName = controlSequenceName,
            originFile = originFile,
            recorderPath = "/work/job.fls",
            formatSourcePath = formatSourcePath,
        )
}
