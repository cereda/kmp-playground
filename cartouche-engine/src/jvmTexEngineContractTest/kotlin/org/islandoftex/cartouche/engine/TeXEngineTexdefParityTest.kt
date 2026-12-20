// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine

import org.islandoftex.cartouche.InspectionFailureKind
import org.islandoftex.cartouche.PackageDependency
import org.islandoftex.cartouche.QueryKind
import org.islandoftex.cartouche.QueryResult
import org.islandoftex.cartouche.TeXEngine
import org.islandoftex.cartouche.engine.TeXEngineParitySupport.assumeLiveTools
import org.islandoftex.cartouche.engine.TeXEngineParitySupport.availableEngines
import org.islandoftex.cartouche.engine.TeXEngineParitySupport.engineAnswer
import org.islandoftex.cartouche.engine.TeXEngineParitySupport.inspect
import org.islandoftex.cartouche.engine.TeXEngineParitySupport.texdefAnswer
import org.islandoftex.cartouche.engine.TeXEngineParitySupport.texdefProcess
import org.junit.jupiter.api.Timeout
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** Compares the first-party engine with texdef through public black-box behavior. */
@Timeout(value = 10, unit = TimeUnit.MINUTES)
class TeXEngineTexdefParityTest {
    /** Checks meanings and values over the public lookup configuration matrix. */
    @Test
    fun `live engines match texdef across the lookup matrix`() {
        assumeLiveTools()
        val cases = ParityContract.lookupCases()

        availableEngines().forEach { engine ->
            assertMatches(cases, engine)
            val mixedContext = cases.first { case -> case.id == "LIVE-LOOKUP-020" }
            assertContains(
                engineAnswer(mixedContext, engine),
                "second",
                message = "${engine.name}: ordered before-context actions",
            )
        }
    }

    /** Checks package options and ordered package dependencies. */
    @Test
    fun `live engines match texdef across package options`() {
        assumeLiveTools()
        val directory = Files.createTempDirectory("cartouche-package-option-contract")
        val firstPackage = "cartoucheoptionpackage"
        val secondPackage = "cartouchesecondpackage"
        val firstPath = directory.resolve("$firstPackage.sty")
        val secondPath = directory.resolve("$secondPackage.sty")
        try {
            Files.writeString(
                firstPath,
                "\\DeclareOption{alpha}{\\def\\cartoucheoptionvalue{alpha}}\n" +
                    "\\DeclareOption{beta}{\\def\\cartoucheoptionvalue{beta}}\n" +
                    "\\def\\cartouchesecondvalue{first}\n" +
                    "\\ProcessOptions*\\relax\n",
                StandardCharsets.UTF_8,
            )
            Files.writeString(
                secondPath,
                "\\DeclareOption{beta}{\\def\\cartouchesecondvalue{beta}}\n" +
                    "\\ProcessOptions*\\relax\n",
                StandardCharsets.UTF_8,
            )
            val cases =
                ParityContract.packageCases(
                    workingDirectory = directory.toString(),
                    firstPackage = firstPackage,
                    secondPackage = secondPackage,
                )
            availableEngines().forEach { engine ->
                assertMatches(cases, engine)
                assertContains(
                    engineAnswer(cases.first(), engine),
                    "beta",
                    message = "${engine.name}: ordered package options",
                )
                assertContains(
                    engineAnswer(cases.last(), engine),
                    "beta",
                    message = "${engine.name}: ordered package dependencies",
                )
            }
        } finally {
            Files.deleteIfExists(firstPath)
            Files.deleteIfExists(secondPath)
            Files.deleteIfExists(directory)
        }
    }

    /** Checks ordered class options against texdef. */
    @Test
    fun `live engines match texdef across class options`() {
        assumeLiveTools()
        val directory = Files.createTempDirectory("cartouche-class-option-contract")
        val className = "cartoucheoptionclass"
        val classPath = directory.resolve("$className.cls")
        try {
            Files.writeString(classPath, classOptionClass(), StandardCharsets.UTF_8)
            val cases = ParityContract.classOptionCases(directory.toString(), className)
            availableEngines().forEach { engine ->
                assertMatches(cases, engine)
                assertContains(
                    engineAnswer(cases.single(), engine),
                    "beta",
                    message = "${engine.name}: ordered class options",
                )
            }
        } finally {
            Files.deleteIfExists(classPath)
            Files.deleteIfExists(directory)
        }
    }

    /** Checks plain-TeX input loading against texdef. */
    @Test
    fun `live plain engines match texdef across input dependencies`() {
        assumeLiveTools()
        val directory = Files.createTempDirectory("cartouche-input-contract")
        val inputName = "cartoucheplaininput.tex"
        val inputPath = directory.resolve(inputName)
        try {
            Files.writeString(
                inputPath,
                "\\def\\cartouchedirect{direct}\n",
                StandardCharsets.UTF_8,
            )
            val cases = ParityContract.plainInputCases(directory.toString(), inputName)
            availableEngines().forEach { engine ->
                assertMatches(cases, engine)
            }
        } finally {
            Files.deleteIfExists(inputPath)
            Files.deleteIfExists(directory)
        }
    }

    /** Checks the internal PGF handler spellings used by texdef. */
    @Test
    fun `live engines match texdef across PGF handlers`() {
        assumeLiveTools()
        val directory = Files.createTempDirectory("cartouche-pgf-contract")
        val packageName = "cartouchepgfpackage"
        val packagePath = directory.resolve("$packageName.sty")
        try {
            Files.writeString(packagePath, pgfPackage(), StandardCharsets.UTF_8)
            val cases = ParityContract.pgfCases(directory.toString(), packageName)
            availableEngines().forEach { engine ->
                assertMatches(cases, engine)
            }
        } finally {
            Files.deleteIfExists(packagePath)
            Files.deleteIfExists(directory)
        }
    }

    /** Checks the observed reversal of post-probe and environment-closing actions. */
    @Test
    fun `live engines match texdef across context ordering`() {
        assumeLiveTools()
        val directory = Files.createTempDirectory("cartouche-context-order-contract")
        val packageName = "cartouchecontextorderpackage"
        val packagePath = directory.resolve("$packageName.sty")
        try {
            Files.writeString(packagePath, contextOrderPackage(), StandardCharsets.UTF_8)
            val cases = ParityContract.contextOrderCases(directory.toString(), packageName)
            availableEngines().forEach { engine ->
                assertMatches(cases, engine)
            }
        } finally {
            Files.deleteIfExists(packagePath)
            Files.deleteIfExists(directory)
        }
    }

    /** Checks values of control sequences allocated from TeX registers. */
    @Test
    fun `live allocated register values match texdef`() {
        assumeLiveTools()
        val directory = Files.createTempDirectory("cartouche-register-contract")
        val packageName = "cartouchelivealiases"
        val packagePath = directory.resolve("$packageName.sty")
        try {
            Files.writeString(packagePath, allocatedRegisterPackage(), StandardCharsets.UTF_8)
            val dependency = PackageDependency(packageName)
            val texdefOptions = listOf("--package={$packageName}")
            val base = ParityContract.allocatedRegisterCase()

            availableEngines().forEach { engine ->
                allocatedRegisterNames.forEach { name ->
                    val case =
                        base.copy(
                            name = name,
                            texdefArgument = name,
                            texdefAnswerName = name,
                            dependencies = listOf(dependency),
                            workingDirectory = directory.toString(),
                            texdefOptions = texdefOptions,
                        )
                    assertEquals(
                        texdefAnswer(case, engine),
                        engineAnswer(case, engine),
                        "${engine.name}: ${case.description}",
                    )
                }
            }
        } finally {
            Files.deleteIfExists(packagePath)
            Files.deleteIfExists(directory)
        }
    }

    /** Checks values of direct numeric register operands unavailable to texdef. */
    @Test
    fun `live engines expose direct numeric register values`() {
        assumeLiveTools()
        val base = ParityContract.directRegisterCase()
        availableEngines().forEach { engine ->
            directRegisterExpectations.forEach { expectation ->
                assertDirectNumericRegister(
                    base.copy(
                        name = expectation.name,
                        texdefArgument = expectation.name,
                        texdefAnswerName = expectation.name,
                    ),
                    expectation,
                    engine,
                )
            }
        }
    }

    /** Checks that out-of-range register spellings remain ordinary names. */
    @Test
    fun `live register operands outside TeX's range remain undefined names`() {
        assumeLiveTools()
        val case = ParityContract.outOfRangeRegisterCase()
        availableEngines().forEach { engine ->
            val meaning = assertIs<QueryResult.Meaning>(inspect(case, engine))
            assertEquals("undefined", meaning.text)

            val value = inspect(case.copy(kind = QueryKind.VALUE), engine)
            val failure = assertIs<QueryResult.Failure>(value)
            assertEquals(InspectionFailureKind.NOT_FOUND, failure.diagnostic.kind)
        }
    }

    private fun assertMatches(
        cases: List<LookupCase>,
        engine: TeXEngine,
    ) {
        cases.forEach { case ->
            assertEquals(
                texdefAnswer(case, engine),
                engineAnswer(case, engine),
                "${engine.name}: ${case.description}",
            )
        }
    }

    private fun assertDirectNumericRegister(
        case: LookupCase,
        expectation: DirectRegisterExpectation,
        engine: TeXEngine,
    ) {
        val meaningCase = case.copy(kind = QueryKind.MEANING)
        val meaning = inspect(meaningCase, engine)
        val meaningFailure = (meaning as? QueryResult.Failure)?.diagnostic
        assertEquals(
            expectation.meaning,
            assertIs<QueryResult.Meaning>(meaning, "${engine.name}: ${case.description}: $meaningFailure").text,
        )

        val value = inspect(case, engine)
        val valueFailure = (value as? QueryResult.Failure)?.diagnostic
        assertEquals(
            expectation.value,
            assertIs<QueryResult.Value>(value, "${engine.name}: ${case.description}: $valueFailure").text,
        )

        val texdef = texdefProcess(case, engine)
        assertContains(
            texdef.standardOutput + texdef.standardError,
            "does not contain a value",
            message = "${engine.name}: ${case.description}",
        )
    }
}

private data class DirectRegisterExpectation(
    val name: String,
    val meaning: String,
    val value: String,
)

private val directRegisterExpectations =
    listOf(
        DirectRegisterExpectation("count0", "\\count0", "1"),
        DirectRegisterExpectation("count0007", "\\count0007", "0"),
        DirectRegisterExpectation("count32767", "\\count32767", "0"),
        DirectRegisterExpectation("dimen0", "\\dimen0", "0.0pt"),
        DirectRegisterExpectation("dimen32767", "\\dimen32767", "0.0pt"),
        DirectRegisterExpectation("skip0", "\\skip0", "0.0pt"),
        DirectRegisterExpectation("skip32767", "\\skip32767", "0.0pt"),
        DirectRegisterExpectation("muskip0", "\\muskip0", "0.0mu"),
        DirectRegisterExpectation("muskip32767", "\\muskip32767", "0.0mu"),
    )

private val allocatedRegisterNames =
    listOf(
        "cartouchecountalias",
        "cartouchedimenalias",
        "cartoucheskipalias",
        "cartouchemuskipalias",
        "cartouchecharalias",
    )

private fun allocatedRegisterPackage(): String =
    "\\countdef\\cartouchecountalias=42\n" +
        "\\dimendef\\cartouchedimenalias=42\n" +
        "\\skipdef\\cartoucheskipalias=42\n" +
        "\\newmuskip\\cartouchemuskipalias\n" +
        "\\chardef\\cartouchecharalias=65\n"

private fun pgfPackage(): String =
    "\\RequirePackage{pgfkeys}\n" +
        "\\pgfkeys{/cartouche/.cd, cartouchekey/.code={\n" +
        "  \\def\\cartouchepgfvalue{value}\n" +
        "}}\n"

private fun classOptionClass(): String =
    "\\DeclareOption{alpha}{\\def\\cartoucheclassvalue{alpha}}\n" +
        "\\DeclareOption{beta}{\\def\\cartoucheclassvalue{beta}}\n" +
        "\\ProcessOptions*\\relax\n" +
        "\\LoadClass{article}\n"

private fun contextOrderPackage(): String =
    "\\def\\cartoucheclosedstate{closed}\n" +
        "\\newenvironment{cartoucheouterenvironment}{%\n" +
        "  \\global\\def\\cartoucheouterstate{open}%\n" +
        "}{%\n" +
        "  \\ifx\\cartoucheinnerstate\\cartoucheclosedstate\\else\n" +
        "    \\PackageError{cartouche}{cartouche environment order mismatch}%\n" +
        "      {cartouche environment order mismatch}%\n" +
        "  \\fi\n" +
        "  \\global\\def\\cartoucheouterstate{closed}%\n" +
        "}\n" +
        "\\newenvironment{cartoucheinnerenvironment}{%\n" +
        "  \\global\\def\\cartoucheinnerstate{open}%\n" +
        "}{%\n" +
        "  \\global\\def\\cartoucheinnerstate{closed}%\n" +
        "}\n"
