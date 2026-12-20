// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine

import org.islandoftex.cartouche.InspectionContext
import org.islandoftex.cartouche.InspectionFailureKind
import org.islandoftex.cartouche.QueryKind
import org.islandoftex.cartouche.QueryResult
import org.islandoftex.cartouche.TeXEngine
import org.islandoftex.cartouche.engine.TeXEngineParitySupport.assumeLiveTools
import org.islandoftex.cartouche.engine.TeXEngineParitySupport.availableEngines
import org.islandoftex.cartouche.engine.TeXEngineParitySupport.engineAnswer
import org.islandoftex.cartouche.engine.TeXEngineParitySupport.inspect
import org.islandoftex.cartouche.engine.TeXEngineParitySupport.texdefAnswer
import org.islandoftex.cartouche.engine.TeXEngineParitySupport.texdefOrigin
import org.islandoftex.cartouche.engine.TeXEngineParitySupport.texdefProcess
import org.islandoftex.cartouche.engine.TeXEngineParitySupport.texdefSource
import org.junit.jupiter.api.Timeout
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.test.fail

/** Compares definition lookup with texdef through public black-box behavior. */
@Timeout(value = 10, unit = TimeUnit.MINUTES)
class TeXEngineDefinitionParityTest {
    /** Checks representative definition forms through every available engine. */
    @Test
    fun `live definition forms match texdef`() {
        assumeLiveTools()
        val fixture = definitionFixture()
        try {
            val cases = ParityContract.definitionCases(fixture.directory.toString(), fixture.packageName)
            availableEngines().forEach { engine ->
                cases.forEach { case ->
                    assertEquals(
                        texdefAnswer(case, engine),
                        engineAnswer(case, engine),
                        "${engine.name}: ${case.description}",
                    )
                }
                assertRobustSource(cases.first { case -> case.id == "LIVE-DEFINITION-007" }, engine)
                assertPreambleDefinition(cases.last(), engine)
            }
        } finally {
            fixture.delete()
        }
    }

    /** Checks exact origin paths and source excerpts against texdef. */
    @Test
    fun `live origins and sources match texdef exactly`() {
        assumeLiveTools()
        val fixture = definitionFixture()
        try {
            val cases = ParityContract.locationCases(fixture.directory.toString(), fixture.packageName)
            availableEngines().forEach { engine ->
                cases.forEach { case -> assertLocation(case, engine) }
            }
        } finally {
            fixture.delete()
        }
    }

    /** Checks that missing dependencies name the same unavailable file. */
    @Test
    fun `live missing dependencies report the same unavailable file`() {
        assumeLiveTools()
        val directory = Files.createTempDirectory("cartouche-missing-dependency-contract")
        val transitivePackage = "cartouchemissingparitydependency"
        val transitivePath = directory.resolve("$transitivePackage.sty")
        try {
            Files.writeString(
                transitivePath,
                "\\RequirePackage{$ABSENT_DEPENDENCY}\n",
                StandardCharsets.UTF_8,
            )
            val direct = ParityContract.failureCases(directory.toString(), ABSENT_DEPENDENCY)
            val transitive = ParityContract.failureCases(directory.toString(), transitivePackage)
            availableEngines().forEach { engine ->
                assertMissingAsset(direct.first(), engine)
                assertMissingAsset(transitive.last(), engine)
            }
        } finally {
            Files.deleteIfExists(transitivePath)
            Files.deleteIfExists(directory)
        }
    }

    /** Checks source discovery through explicitly enabled development formats. */
    @Test
    fun `live development formats match texdef source`() {
        assumeLiveTools()
        val case = ParityContract.developmentSourceCase()
        availableEngines().forEach { engine ->
            assertSource(case, engine)
        }
    }

    private fun assertRobustSource(
        case: LookupCase,
        engine: TeXEngine,
    ) {
        val result = inspect(case.copy(kind = QueryKind.SOURCE), engine)
        val source = assertIs<QueryResult.Source>(result, "${engine.name}: ${case.description}")
        val location = requireNotNull(source.excerpt.location)
        val packageName = case.dependencies.single().name
        assertTrue(
            location.file.endsWith("$packageName.sty"),
            "${engine.name}: ${location.file}",
        )
        assertContains(
            source.excerpt.text,
            "\\DeclareRobustCommand{\\cartoucherobust}",
            message = "${engine.name}: ${case.description}",
        )
    }

    private fun assertPreambleDefinition(
        case: LookupCase,
        engine: TeXEngine,
    ) {
        val preamble =
            case.copy(
                contexts = listOf(InspectionContext.Preamble),
                texdefOptions = case.texdefOptions + "--preamble",
            )
        assertEquals(
            texdefAnswer(preamble, engine),
            engineAnswer(preamble, engine),
            "${engine.name}: ${preamble.description}",
        )
    }

    private fun assertLocation(
        case: LookupCase,
        engine: TeXEngine,
    ) {
        when (case.kind) {
            QueryKind.ORIGIN -> assertOrigin(case, engine)
            QueryKind.SOURCE -> assertSource(case, engine)
            else -> fail("Unexpected location kind: ${case.kind}")
        }
    }

    private fun assertOrigin(
        case: LookupCase,
        engine: TeXEngine,
    ) {
        val result = inspect(case, engine)
        val origin = assertIs<QueryResult.Origin>(result, "${engine.name}: ${case.description}")
        assertEquals(
            texdefOrigin(case, engine),
            origin.origin.path,
            "${engine.name}: ${case.description}",
        )
    }

    private fun assertSource(
        case: LookupCase,
        engine: TeXEngine,
    ) {
        val result = inspect(case, engine)
        val source = assertIs<QueryResult.Source>(result, "${engine.name}: ${case.description}")
        val location = requireNotNull(source.excerpt.location)
        val texdef = texdefSource(case, engine)
        assertEquals(
            texdef.file.substringAfterLast('/').substringAfterLast('\\'),
            location.file
                .substringAfterLast('/')
                .substringAfterLast('\\'),
            "${engine.name}: ${case.description}",
        )
        assertEquals(texdef.line, location.line, "${engine.name}: ${case.description}")
        assertEquals(texdef.text, source.excerpt.text, "${engine.name}: ${case.description}")
    }

    private fun assertMissingAsset(
        case: LookupCase,
        engine: TeXEngine,
    ) {
        val failure = assertIs<QueryResult.Failure>(inspect(case, engine))
        assertEquals(
            InspectionFailureKind.MISSING_ASSET,
            failure.diagnostic.kind,
            "${engine.name}: ${case.description}",
        )
        assertContains(
            failure.diagnostic.message,
            "$ABSENT_DEPENDENCY.sty",
            message = "${engine.name}: ${case.description}",
        )

        val texdef = texdefProcess(case, engine)
        assertContains(
            texdef.standardOutput + texdef.standardError,
            "$ABSENT_DEPENDENCY.sty",
            message = "${engine.name}: ${case.description}",
        )
    }
}

private data class DefinitionFixture(
    val directory: Path,
    val packageName: String,
    val packagePath: Path,
) {
    fun delete() {
        Files.deleteIfExists(packagePath)
        Files.deleteIfExists(directory)
    }
}

private fun definitionFixture(): DefinitionFixture {
    val directory = Files.createTempDirectory("cartouche-definition-contract")
    val packageName = "cartouchedefinitioncontract"
    val packagePath = directory.resolve("$packageName.sty")
    Files.writeString(packagePath, definitionPackage(), StandardCharsets.UTF_8)
    return DefinitionFixture(directory, packageName, packagePath)
}

private fun definitionPackage(): String {
    val longBody =
        (1..LONG_DEFINITION_LENGTH).joinToString("") { index ->
            ('a' + index % ALPHABET_SIZE).toString()
        }
    return "\\def\\cartouchedirect{direct}\n" +
        "\\let\\cartouchelet\\cartouchedirect\n" +
        "{\\global\\def\\cartoucheglobal{global}}\n" +
        "\\expandafter\\def\\csname cartouchecsname\\endcsname{csname}\n" +
        "\\newenvironment{cartoucheenvironment}{start}{end}\n" +
        "\\DeclareRobustCommand{\\cartoucherobust}{robust}\n" +
        "\\protected\\def\\cartoucheprotected{protected}\n" +
        "\\newcommand{\\cartouchelongmacro}{$longBody}\n" +
        "\\newcommand{\\cartouchepreambleonly}{preamble}\n" +
        "\\AtBeginDocument{\\let\\cartouchepreambleonly\\undefined}\n" +
        "\\newcommand{\\cartouchemultiline}{%\n" +
        "  first\n" +
        "  second}\n" +
        "\\newcommand{\\cartoucheredefined}{one}\n" +
        "\\renewcommand{\\cartoucheredefined}{two}\n"
}

private const val ABSENT_DEPENDENCY = "cartoucheabsentparitydependency"
private const val ALPHABET_SIZE = 26
private const val LONG_DEFINITION_LENGTH = 500
