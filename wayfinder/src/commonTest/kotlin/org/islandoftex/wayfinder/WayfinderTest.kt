// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.wayfinder

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WayfinderTest {
    private class FakeRunner(
        private val responses: Map<List<String>, List<String>>,
    ) : ProcessRunner {
        override fun getCommandOutput(command: List<String>): List<String> =
            responses[command]
                ?: throw ProcessException("unexpected command: $command")
    }

    private fun wayfinder(vararg responses: Pair<List<String>, List<String>>) = Wayfinder(FakeRunner(responses.toMap()))

    @Test
    fun `the availability probe rides the version call`() {
        val present =
            wayfinder(
                listOf("kpsewhich", "--version") to listOf("kpsewhich version 2026"),
            )
        assertTrue(present.isAvailable)

        val absent =
            Wayfinder(
                FakeRunner(emptyMap()),
            )
        assertFalse(absent.isAvailable)
    }

    @Test
    fun `the version is the first line`() {
        val finder =
            wayfinder(
                listOf("kpsewhich", "--version") to
                    listOf("kpsewhich version 2026", "kpathsea version 6.4.0"),
            )
        assertEquals("kpsewhich version 2026", finder.version)
    }

    @Test
    fun `a curated variable resolves by its name`() {
        val finder =
            wayfinder(
                listOf("kpsewhich", "--var-value=TEXMFDIST") to
                    listOf("/tl/2026/texmf-dist"),
            )
        assertEquals("/tl/2026/texmf-dist", finder.variable(Variable.TEXMFDIST))
    }

    @Test
    fun `an unset variable answers null instead of an empty string`() {
        val finder =
            wayfinder(
                listOf("kpsewhich", "--var-value=TEXMFLOCAL") to listOf(""),
            )
        assertNull(finder.variable(Variable.TEXMFLOCAL))
        assertNull(finder.variable("TEXMFLOCAL"))
    }

    @Test
    fun `the trees resolve through their variables`() {
        val finder =
            wayfinder(
                listOf("kpsewhich", "--var-value=TEXMFDIST") to
                    listOf("/tl/2026/texmf-dist"),
                listOf("kpsewhich", "--var-value=TEXMFLOCAL") to
                    listOf("/tl/texmf-local"),
            )
        assertEquals("/tl/2026/texmf-dist", finder.variable(Variable.TEXMFDIST))
        assertEquals("/tl/texmf-local", finder.variable(Variable.TEXMFLOCAL))
    }

    @Test
    fun `file lookups answer with the first hit`() {
        val finder =
            wayfinder(
                listOf("kpsewhich", "article.cls") to
                    listOf("/tl/2026/texmf-dist/tex/latex/base/article.cls"),
            )
        assertEquals(
            "/tl/2026/texmf-dist/tex/latex/base/article.cls",
            finder.lookup("article.cls"),
        )
    }

    @Test
    fun `file lookups yield null on a miss`() {
        val finder =
            wayfinder(
                listOf("kpsewhich", "missing.cls") to listOf(""),
            )
        assertNull(finder.lookup("missing.cls"))
    }

    @Test
    fun `the batch lookup maps the answers by the query`() {
        val finder =
            wayfinder(
                listOf("kpsewhich", "a.cls", "missing.cls", "b.cls") to
                    listOf("/tl/a.cls", "", "/tl/b.cls"),
            )
        assertEquals(
            mapOf(
                "a.cls" to "/tl/a.cls",
                "missing.cls" to null,
                "b.cls" to "/tl/b.cls",
            ),
            finder.lookup(listOf("a.cls", "missing.cls", "b.cls")),
        )
    }

    @Test
    fun `the empty batch answers the empty map`() {
        assertEquals(emptyMap(), Wayfinder(FakeRunner(emptyMap())).lookup(emptyList()))
    }

    @Test
    fun `lookupAll speaks the all flag and keeps the hits`() {
        val finder =
            wayfinder(
                listOf("kpsewhich", "--all", "article.cls") to
                    listOf(
                        "/tl/texmf-local/tex/latex/base/article.cls",
                        "/tl/2026/texmf-dist/tex/latex/base/article.cls",
                        "",
                    ),
            )
        assertEquals(
            listOf(
                "/tl/texmf-local/tex/latex/base/article.cls",
                "/tl/2026/texmf-dist/tex/latex/base/article.cls",
            ),
            finder.lookupAll("article.cls"),
        )
    }

    @Test
    fun `the lookup options wear their flags in a fixed order`() {
        val options =
            LookupOptions(
                format = "TeX System Documentation",
                subdir = "kpathsea",
                mustExist = true,
                casefold = true,
                dpi = 600,
                engine = "luatex",
                progname = "latex",
                noMktex = setOf("pk", "tfm"),
            )
        val finder =
            wayfinder(
                listOf(
                    "kpsewhich",
                    "--format=TeX System Documentation",
                    "--subdir=kpathsea",
                    "--must-exist",
                    "--casefold-search",
                    "--dpi=600",
                    "--engine=luatex",
                    "--progname=latex",
                    "--no-mktex=pk",
                    "--no-mktex=tfm",
                    "--all",
                    "t1cmr.tfm",
                ) to listOf("/tl/2026/texmf-dist/fonts/tfm/t1cmr.tfm"),
            )
        assertEquals(
            listOf("/tl/2026/texmf-dist/fonts/tfm/t1cmr.tfm"),
            finder.lookupAll("t1cmr.tfm", options),
        )
    }

    @Test
    fun `the expansions ride their own options`() {
        val finder =
            wayfinder(
                listOf("kpsewhich", "--expand-path=\$TEXMFHOME") to
                    listOf("/home/duck/texmf"),
                listOf("kpsewhich", "--show-path=TeX System Documentation") to
                    listOf("/tl/2026/texmf-dist/doc"),
            )
        assertEquals("/home/duck/texmf", finder.expandPath("\$TEXMFHOME"))
        assertEquals(
            "/tl/2026/texmf-dist/doc",
            finder.showPath("TeX System Documentation"),
        )
    }

    @Test
    fun `an unknown path type answers null and the empty expansion echoes`() {
        val finder =
            wayfinder(
                listOf("kpsewhich", "--show-path=Bogus Type") to listOf(""),
                listOf("kpsewhich", "--expand-path=nothing-to-expand") to
                    listOf("nothing-to-expand"),
            )
        assertNull(finder.showPath("Bogus Type"))
        assertEquals("nothing-to-expand", finder.expandPath("nothing-to-expand"))
    }

    @Test
    fun `a silent tool answers an empty version and stays unavailable`() {
        val finder =
            wayfinder(
                listOf("kpsewhich", "--version") to emptyList(),
            )
        assertEquals("", finder.version)
        assertFalse(finder.isAvailable)
    }
}
