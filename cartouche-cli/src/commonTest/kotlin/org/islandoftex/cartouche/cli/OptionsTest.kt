// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.cli

import com.github.ajalt.clikt.core.UsageError
import org.islandoftex.cartouche.TeXEngine
import org.islandoftex.cartouche.TeXFormat
import org.islandoftex.cartouche.TeXTarget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class OptionsTest {
    @Test
    fun `package preprocessing preserves interleaving and end-of-options`() {
        val state = PreParsedPackageOptions()
        val remaining =
            preprocessArguments(
                listOf(
                    "--package=amsmath",
                    "--package-option",
                    "proof",
                    "--package",
                    "x",
                    "--package-option=quiet",
                    "--",
                    "--package",
                    "ignored",
                ),
                state,
            )
        assertEquals(listOf("--", "--package", "ignored"), remaining)
        assertEquals(
            listOf(
                PackageEvent.Package("amsmath"),
                PackageEvent.Option("proof"),
                PackageEvent.Package("x"),
                PackageEvent.Option("quiet"),
            ),
            state.events,
        )
    }

    @Test
    fun `ConTeXt dependency preprocessing preserves interleaving`() {
        val state = PreParsedPackageOptions()
        val remaining =
            preprocessArguments(
                listOf(
                    "--module=mymodule",
                    "--environment-file",
                    "myenv.tex",
                    "--product",
                    "myproduct.tex",
                    "--environment-file=myenv-inline.tex",
                    "--product=myproduct-inline.tex",
                    "--component=mycomponent.tex",
                    "--module",
                    "other",
                    "--",
                    "--product",
                    "ignored",
                ),
                state,
            )
        assertEquals(listOf("--", "--product", "ignored"), remaining)
        assertEquals(
            listOf(
                PackageEvent.Module("mymodule"),
                PackageEvent.EnvironmentFile("myenv.tex"),
                PackageEvent.Product("myproduct.tex"),
                PackageEvent.EnvironmentFile("myenv-inline.tex"),
                PackageEvent.Product("myproduct-inline.tex"),
                PackageEvent.Component("mycomponent.tex"),
                PackageEvent.Module("other"),
            ),
            state.events,
        )
    }

    @Test
    fun `package preprocessing leaves incomplete options for the parser`() {
        val packageState = PreParsedPackageOptions()
        val packageRemaining = preprocessArguments(listOf("--package"), packageState)
        assertEquals(listOf("--package"), packageRemaining)
        assertEquals(emptyList(), packageState.events)

        val optionState = PreParsedPackageOptions()
        val optionRemaining = preprocessArguments(listOf("--package-option"), optionState)
        assertEquals(listOf("--package-option"), optionRemaining)
        assertEquals(emptyList(), optionState.events)

        val moduleState = PreParsedPackageOptions()
        assertEquals(listOf("--module"), preprocessArguments(listOf("--module"), moduleState))
        assertTrue(moduleState.events.isEmpty())

        val environmentState = PreParsedPackageOptions()
        assertEquals(
            listOf("--environment-file"),
            preprocessArguments(listOf("--environment-file"), environmentState),
        )
        assertTrue(environmentState.events.isEmpty())

        val productState = PreParsedPackageOptions()
        assertEquals(listOf("--product"), preprocessArguments(listOf("--product"), productState))
        assertTrue(productState.events.isEmpty())

        val componentState = PreParsedPackageOptions()
        assertEquals(listOf("--component"), preprocessArguments(listOf("--component"), componentState))
        assertTrue(componentState.events.isEmpty())
    }

    @Test
    fun `package-like values of separated options stay verbatim`() {
        val state = PreParsedPackageOptions()
        val remaining =
            preprocessArguments(
                listOf(
                    "meaning",
                    "--tex-option",
                    "--package=x",
                    "--tex-option",
                    "--module=y",
                    "--class",
                    "--environment-file=z",
                    "\\foo",
                ),
                state,
            )
        assertEquals(
            listOf(
                "meaning",
                "--tex-option",
                "--package=x",
                "--tex-option",
                "--module=y",
                "--class",
                "--environment-file=z",
                "\\foo",
            ),
            remaining,
        )
        assertTrue(state.events.isEmpty())
    }

    @Test
    fun `editor arguments and other valued options keep package-like values`() {
        val state = PreParsedPackageOptions()
        val arguments =
            listOf(
                "edit",
                "--editor",
                "vim",
                "--editor-argument",
                "--package=x",
                "--editor-argument",
                "--product=doc",
                "--tex-option",
                "--component=part",
                "\\foo",
            )
        assertEquals(arguments, preprocessArguments(arguments, state))
        assertTrue(state.events.isEmpty())
    }

    @Test
    fun `choice helpers reject missing repeated and unknown values`() {
        assertEquals(null, emptyList<String>().singleOptionOrNull("--option"))
        assertEquals("x", listOf("x").singleOptionOrNull("--option"))
        assertEquals(TeXFormat.LATEX, listOf("latex").singleTargetFormat())
        assertEquals(TeXFormat.CONTEXT, listOf("context").singleTargetFormat())
        assertEquals(TeXEngine.XE, listOf("xe").singleEngine())
        assertEquals(TeXEngine.LUAMETATEX, listOf("luametatex").singleEngine())
        assertEquals(1, listOf("a").singleChoice("--option", mapOf("a" to 1)))
        assertEquals(
            TeXTarget.Context(),
            buildTeXTarget(TeXFormat.CONTEXT, TeXEngine.LUAMETATEX, false),
        )
        listOf(
            Triple(TeXFormat.CONTEXT, TeXEngine.PDF, false),
            Triple(TeXFormat.CONTEXT, TeXEngine.LUA, false),
            Triple(TeXFormat.CONTEXT, TeXEngine.XE, false),
            Triple(TeXFormat.PLAIN, TeXEngine.LUAMETATEX, false),
            Triple(TeXFormat.LATEX, TeXEngine.LUAMETATEX, false),
        ).forEach { (format, engine, development) ->
            assertFailsWith<UsageError> {
                buildTeXTarget(format, engine, development)
            }
        }
        assertFailsWith<UsageError> {
            emptyList<String>().singleChoice("--option", mapOf("a" to 1))
        }
        assertFailsWith<UsageError> {
            listOf("a", "b").singleChoice("--option", mapOf("a" to 1))
        }
        assertFailsWith<UsageError> {
            listOf("b").singleChoice("--option", mapOf("a" to 1))
        }
        assertEquals("texdef", BackendChoice.fromCliName("texdef")?.cliName)
        assertEquals("json", OutputFormat.fromCliName("JSON")?.name?.lowercase())
        assertEquals("never", ColorPolicy.fromCliName("NEVER")?.name?.lowercase())
        assertEquals("always", ProgressPolicy.fromCliName("ALWAYS")?.name?.lowercase())
        assertEquals("auto", AnimationPolicy.fromCliName("auto")?.name?.lowercase())
        assertEquals("never", UnicodePolicy.fromCliName("NEVER")?.name?.lowercase())
        assertEquals("always", WrapPolicy.fromCliName("ALWAYS")?.name?.lowercase())
        assertEquals(null, BackendChoice.fromCliName("missing"))
        assertEquals(null, OutputFormat.fromCliName("missing"))
        assertEquals(null, ColorPolicy.fromCliName("missing"))
        assertEquals(null, ProgressPolicy.fromCliName("missing"))
        assertEquals(null, AnimationPolicy.fromCliName("missing"))
        assertEquals(null, UnicodePolicy.fromCliName("missing"))
        assertEquals(null, WrapPolicy.fromCliName("missing"))
    }
}
