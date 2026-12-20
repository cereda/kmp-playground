// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.cartouche.engine

import org.islandoftex.cartouche.DocumentClass
import org.islandoftex.cartouche.InputDependency
import org.islandoftex.cartouche.InspectionContext
import org.islandoftex.cartouche.PackageDependency
import org.islandoftex.cartouche.QueryKind
import org.islandoftex.cartouche.TeXDependency

/** One public lookup compared with texdef. */
internal data class LookupCase(
    val id: String,
    val capabilityIds: Set<String>,
    val name: String,
    val kind: QueryKind,
    val plain: Boolean = false,
    val development: Boolean = false,
    val documentClass: DocumentClass? = null,
    val dependencies: List<TeXDependency<*>> = emptyList(),
    val contexts: List<InspectionContext<*>> = emptyList(),
    val workingDirectory: String? = null,
    val texdefOptions: List<String> = emptyList(),
    val texdefArgument: String = name,
    val texdefAnswerName: String = name,
    val texdefEnvironment: Boolean = false,
) {
    val description: String
        get() = "$id: $name (${kind.name.lowercase()})"
}

/** The executable part of the texdef parity contract. */
@Suppress("LargeClass", "LongMethod", "TooManyFunctions", "LongParameterList", "MaxLineLength")
internal object ParityContract {
    /** The static public lookup matrix. */
    fun lookupCases(): List<LookupCase> =
        listOf(
            lookupCase(
                id = "LIVE-LOOKUP-001",
                capabilities = setOf("CAP-FORMAT-PLAIN", "CAP-MEANING"),
                name = "noindent",
                kind = QueryKind.MEANING,
                plain = true,
            ),
            lookupCase(
                id = "LIVE-LOOKUP-002",
                capabilities = setOf("CAP-FORMAT-PLAIN", "CAP-MEANING", "CAP-CONTROL-SYMBOL"),
                name = "%",
                kind = QueryKind.MEANING,
                plain = true,
            ),
            lookupCase(
                id = "LIVE-LOOKUP-003",
                capabilities = setOf("CAP-FORMAT-PLAIN", "CAP-MEANING", "CAP-CONTROL-SYMBOL"),
                name = ":",
                kind = QueryKind.MEANING,
                plain = true,
            ),
            lookupCase(
                id = "LIVE-LOOKUP-004",
                capabilities = setOf("CAP-FORMAT-PLAIN", "CAP-MEANING", "CAP-CONTROL-SYMBOL"),
                name = "!",
                kind = QueryKind.MEANING,
                plain = true,
            ),
            lookupCase(
                id = "LIVE-LOOKUP-005",
                capabilities = setOf("CAP-FORMAT-PLAIN", "CAP-VALUE"),
                name = "hsize",
                kind = QueryKind.VALUE,
                plain = true,
            ),
            lookupCase(
                id = "LIVE-LOOKUP-006",
                capabilities = setOf("CAP-FORMAT-LATEX", "CAP-MEANING"),
                name = "section",
                kind = QueryKind.MEANING,
            ),
            lookupCase(
                id = "LIVE-LOOKUP-007",
                capabilities = setOf("CAP-FORMAT-LATEX", "CAP-VALUE"),
                name = "textwidth",
                kind = QueryKind.VALUE,
            ),
            lookupCase(
                id = "LIVE-LOOKUP-008",
                capabilities = setOf("CAP-FORMAT-LATEX", "CAP-VALUE"),
                name = "lastskip",
                kind = QueryKind.VALUE,
            ),
            lookupCase(
                id = "LIVE-LOOKUP-009",
                capabilities = setOf("CAP-FORMAT-LATEX", "CAP-MEANING", "CAP-UNDEFINED"),
                name = "cartoucheundefinedcommand",
                kind = QueryKind.MEANING,
            ),
            lookupCase(
                id = "LIVE-LOOKUP-010",
                capabilities = setOf("CAP-FORMAT-LATEX", "CAP-MEANING", "CAP-PACKAGE"),
                name = "frac",
                kind = QueryKind.MEANING,
                dependencies = listOf(PackageDependency("amsmath")),
                texdefOptions = listOf("--package={amsmath}"),
            ),
            lookupCase(
                id = "LIVE-LOOKUP-011",
                capabilities = setOf("CAP-FORMAT-LATEX", "CAP-MEANING", "CAP-CLASS"),
                name = "chapter",
                kind = QueryKind.MEANING,
                documentClass = DocumentClass("book"),
                texdefOptions = listOf("--class={book}"),
            ),
            lookupCase(
                id = "LIVE-LOOKUP-012",
                capabilities = setOf("CAP-FORMAT-LATEX", "CAP-MEANING", "CAP-CLASS"),
                name = "chapter",
                kind = QueryKind.MEANING,
                documentClass = DocumentClass("article"),
                texdefOptions = listOf("--class={article}"),
            ),
            lookupCase(
                id = "LIVE-LOOKUP-013",
                capabilities = setOf("CAP-FORMAT-LATEX", "CAP-MEANING", "CAP-CONTEXT-PREAMBLE"),
                name = "section",
                kind = QueryKind.MEANING,
                contexts = listOf(InspectionContext.Preamble),
                texdefOptions = listOf("--preamble"),
            ),
            lookupCase(
                id = "LIVE-LOOKUP-014",
                capabilities = setOf("CAP-FORMAT-LATEX", "CAP-MEANING", "CAP-CONTEXT-BEFORE-CLASS"),
                name = "section",
                kind = QueryKind.MEANING,
                contexts = listOf(InspectionContext.BeforeClass),
                texdefOptions = listOf("--beforeclass"),
            ),
            lookupCase(
                id = "LIVE-LOOKUP-015",
                capabilities =
                    setOf(
                        "CAP-FORMAT-LATEX",
                        "CAP-VALUE",
                        "CAP-CONTEXT-ENVIRONMENT",
                    ),
                name = "linewidth",
                kind = QueryKind.VALUE,
                contexts = listOf(InspectionContext.Environment("quote")),
                texdefOptions = listOf("--environment=quote"),
            ),
            lookupCase(
                id = "LIVE-LOOKUP-016",
                capabilities = setOf("CAP-FORMAT-LATEX", "CAP-MEANING", "CAP-CONTEXT-BEFORE"),
                name = "cartoucheparitybefore",
                kind = QueryKind.MEANING,
                contexts =
                    listOf(
                        InspectionContext.Before("\\def\\cartoucheparitybefore{before}"),
                    ),
                texdefOptions = listOf("--before=\\def\\cartoucheparitybefore{before}"),
            ),
            lookupCase(
                id = "LIVE-LOOKUP-017",
                capabilities = setOf("CAP-FORMAT-LATEX", "CAP-MEANING", "CAP-CONTEXT-OTHER"),
                name = "cartoucheparityother",
                kind = QueryKind.MEANING,
                contexts =
                    listOf(
                        InspectionContext.OtherCode("\\def\\cartoucheparityother{other}"),
                    ),
                texdefOptions = listOf("--otherdefs=\\def\\cartoucheparityother{other}"),
            ),
            lookupCase(
                id = "LIVE-LOOKUP-018",
                capabilities =
                    setOf(
                        "CAP-FORMAT-LATEX",
                        "CAP-MEANING",
                        "CAP-CONTEXT-AFTER",
                        "CAP-CONTEXT-ORDER",
                    ),
                name = "cartoucheparityafter",
                kind = QueryKind.MEANING,
                contexts =
                    listOf(
                        InspectionContext.OtherCode(
                            "\\def\\cartoucheparityafter{other}" + ORDER_REFERENCE,
                        ),
                        InspectionContext.After(ORDER_CHECK),
                        InspectionContext.After(ORDER_DEFINITION),
                        InspectionContext.After("\\def\\cartoucheorderunused{unused}"),
                    ),
                texdefOptions =
                    listOf(
                        "--otherdefs=\\def\\cartoucheparityafter{other}" + ORDER_REFERENCE,
                        "--after=$ORDER_CHECK",
                        "--after=$ORDER_DEFINITION",
                        "--after=\\def\\cartoucheorderunused{unused}",
                    ),
            ),
            lookupCase(
                id = "LIVE-LOOKUP-019",
                capabilities =
                    setOf(
                        "CAP-FORMAT-LATEX",
                        "CAP-VALUE",
                        "CAP-CONTEXT-ENVIRONMENT",
                        "CAP-CONTEXT-NESTED",
                    ),
                name = "linewidth",
                kind = QueryKind.VALUE,
                contexts =
                    listOf(
                        InspectionContext.Environment("quote"),
                        InspectionContext.Environment("quote"),
                    ),
                texdefOptions = listOf("--environment=quote", "--environment=quote"),
            ),
            lookupCase(
                id = "LIVE-LOOKUP-020",
                capabilities =
                    setOf(
                        "CAP-FORMAT-LATEX",
                        "CAP-MEANING",
                        "CAP-CONTEXT-ENVIRONMENT",
                        "CAP-CONTEXT-BEFORE",
                        "CAP-CONTEXT-AFTER",
                        "CAP-CONTEXT-ORDER",
                    ),
                name = "cartouchemixedcontext",
                kind = QueryKind.MEANING,
                contexts =
                    listOf(
                        InspectionContext.Before("\\def\\cartouchemixedcontext{first}"),
                        InspectionContext.Before("\\def\\cartouchemixedcontext{second}"),
                        InspectionContext.Environment("quote"),
                        InspectionContext.After("\\let\\cartouchemixedcontext\\undefined"),
                    ),
                texdefOptions =
                    listOf(
                        "--before=\\def\\cartouchemixedcontext{first}",
                        "--before=\\def\\cartouchemixedcontext{second}",
                        "--environment=quote",
                        "--after=\\let\\cartouchemixedcontext\\undefined",
                    ),
            ),
            lookupCase(
                id = "LIVE-LOOKUP-021",
                capabilities =
                    setOf(
                        "CAP-FORMAT-LATEX",
                        "CAP-VALUE",
                        "CAP-CLASS-OPTIONS",
                    ),
                name = "textwidth",
                kind = QueryKind.VALUE,
                documentClass = DocumentClass("article", "11pt"),
                texdefOptions = listOf("--class=[11pt]{article}"),
            ),
            lookupCase(
                id = "LIVE-LOOKUP-022",
                capabilities =
                    setOf(
                        "CAP-FORMAT-LATEX",
                        "CAP-MEANING",
                        "CAP-CONTEXT-BEFORE",
                        "CAP-DEFINITION-FUTURELET",
                    ),
                name = "cartouchefuturelet",
                kind = QueryKind.MEANING,
                contexts =
                    listOf(
                        InspectionContext.Before(
                            "\\def\\cartouchedirect{direct}" +
                                "\\futurelet\\cartouchefuturelet=\\cartouchedirect",
                        ),
                    ),
                texdefOptions =
                    listOf(
                        "--before=\\def\\cartouchedirect{direct}" +
                            "\\futurelet\\cartouchefuturelet=\\cartouchedirect",
                    ),
            ),
            lookupCase(
                id = "LIVE-LOOKUP-026",
                capabilities = setOf("CAP-FORMAT-LATEX", "CAP-MEANING", "CAP-ENVIRONMENT-ENDPOINTS"),
                name = "quote",
                kind = QueryKind.MEANING,
                texdefArgument = "quote",
                texdefAnswerName = "quote",
                texdefEnvironment = true,
            ),
            lookupCase(
                id = "LIVE-LOOKUP-027",
                capabilities = setOf("CAP-FORMAT-LATEX", "CAP-MEANING", "CAP-ENVIRONMENT-ENDPOINTS"),
                name = "endquote",
                kind = QueryKind.MEANING,
                texdefArgument = "quote",
                texdefAnswerName = "endquote",
                texdefEnvironment = true,
            ),
        )

    /** The package-option and ordered-dependency cases. */
    fun packageCases(
        workingDirectory: String,
        firstPackage: String,
        secondPackage: String,
    ): List<LookupCase> =
        listOf(
            lookupCase(
                id = "LIVE-LOOKUP-023",
                capabilities =
                    setOf(
                        "CAP-FORMAT-LATEX",
                        "CAP-MEANING",
                        "CAP-PACKAGE",
                        "CAP-PACKAGE-OPTIONS",
                    ),
                name = "cartoucheoptionvalue",
                kind = QueryKind.MEANING,
                dependencies = listOf(PackageDependency(firstPackage, "alpha", "beta")),
                workingDirectory = workingDirectory,
                texdefOptions = listOf("--package=[alpha,beta]{$firstPackage}"),
            ),
            lookupCase(
                id = "LIVE-LOOKUP-024",
                capabilities =
                    setOf(
                        "CAP-FORMAT-LATEX",
                        "CAP-MEANING",
                        "CAP-PACKAGE",
                        "CAP-PACKAGE-OPTIONS",
                    ),
                name = "cartouchesecondvalue",
                kind = QueryKind.MEANING,
                dependencies =
                    listOf(
                        PackageDependency(firstPackage, "alpha"),
                        PackageDependency(secondPackage, "beta"),
                    ),
                workingDirectory = workingDirectory,
                texdefOptions =
                    listOf(
                        "--package=[alpha]{$firstPackage}",
                        "--package=[beta]{$secondPackage}",
                    ),
            ),
        )

    /** The order-sensitive class-option case. */
    fun classOptionCases(
        workingDirectory: String,
        className: String,
    ): List<LookupCase> =
        listOf(
            lookupCase(
                id = "LIVE-CLASS-001",
                capabilities =
                    setOf(
                        "CAP-FORMAT-LATEX",
                        "CAP-MEANING",
                        "CAP-CLASS",
                        "CAP-CLASS-OPTIONS",
                    ),
                name = "cartoucheclassvalue",
                kind = QueryKind.MEANING,
                documentClass = DocumentClass(className, "alpha", "beta"),
                workingDirectory = workingDirectory,
                texdefOptions = listOf("--class=[alpha,beta]{$className}"),
            ),
        )

    /** The plain-TeX input case. */
    fun plainInputCases(
        workingDirectory: String,
        inputName: String,
    ): List<LookupCase> =
        listOf(
            lookupCase(
                id = "LIVE-LOOKUP-025",
                capabilities = setOf("CAP-FORMAT-PLAIN", "CAP-MEANING", "CAP-PLAIN-INPUT"),
                name = "cartouchedirect",
                kind = QueryKind.MEANING,
                plain = true,
                dependencies = listOf(InputDependency(inputName)),
                workingDirectory = workingDirectory,
                texdefOptions = listOf("--package={$inputName}"),
            ),
        )

    /** The PGF handler cases. */
    fun pgfCases(
        workingDirectory: String,
        packageName: String,
    ): List<LookupCase> =
        listOf(
            lookupCase(
                id = "LIVE-LOOKUP-028",
                capabilities = setOf("CAP-FORMAT-LATEX", "CAP-MEANING", "CAP-PGF-KEYS"),
                name = "pgfk@/cartouche/cartouchekey/.@cmd",
                kind = QueryKind.MEANING,
                dependencies = listOf(PackageDependency(packageName)),
                workingDirectory = workingDirectory,
                texdefOptions = listOf("--package={$packageName}", "--pgf-keys"),
                texdefArgument = "/cartouche/cartouchekey",
                texdefAnswerName = "pgfk@/cartouche/cartouchekey/.@cmd",
            ),
            lookupCase(
                id = "LIVE-LOOKUP-029",
                capabilities = setOf("CAP-FORMAT-LATEX", "CAP-MEANING", "CAP-PGF-KEYS"),
                name = "pgfk@/cartouche/cartouchekey",
                kind = QueryKind.MEANING,
                dependencies = listOf(PackageDependency(packageName)),
                workingDirectory = workingDirectory,
                texdefOptions = listOf("--package={$packageName}", "--pgf-Keys"),
                texdefArgument = "/cartouche/cartouchekey",
                texdefAnswerName = "pgfk@/cartouche/cartouchekey",
            ),
        )

    /** The order-sensitive environment-closing case. */
    fun contextOrderCases(
        workingDirectory: String,
        packageName: String,
    ): List<LookupCase> =
        listOf(
            lookupCase(
                id = "LIVE-CONTEXT-001",
                capabilities =
                    setOf(
                        "CAP-FORMAT-LATEX",
                        "CAP-MEANING",
                        "CAP-CONTEXT-ENVIRONMENT",
                        "CAP-CONTEXT-NESTED",
                        "CAP-CONTEXT-ORDER",
                    ),
                name = "cartoucheinnerstate",
                kind = QueryKind.MEANING,
                dependencies = listOf(PackageDependency(packageName)),
                contexts =
                    listOf(
                        InspectionContext.Environment("cartoucheouterenvironment"),
                        InspectionContext.Environment("cartoucheinnerenvironment"),
                    ),
                workingDirectory = workingDirectory,
                texdefOptions =
                    listOf(
                        "--package={$packageName}",
                        "--environment=cartoucheouterenvironment",
                        "--environment=cartoucheinnerenvironment",
                    ),
            ),
        )

    /** The definition-form cases. */
    fun definitionCases(
        workingDirectory: String,
        packageName: String,
    ): List<LookupCase> =
        listOf(
            definitionCase("LIVE-DEFINITION-001", "cartouchedirect", "CAP-DEFINITION-DIRECT", workingDirectory, packageName),
            definitionCase("LIVE-DEFINITION-002", "cartouchelet", "CAP-DEFINITION-LET", workingDirectory, packageName),
            definitionCase("LIVE-DEFINITION-003", "cartoucheglobal", "CAP-DEFINITION-GLOBAL", workingDirectory, packageName),
            definitionCase("LIVE-DEFINITION-004", "cartouchecsname", "CAP-DEFINITION-CSNAME", workingDirectory, packageName),
            definitionCase("LIVE-DEFINITION-005", "cartoucheenvironment", "CAP-DEFINITION-ENVIRONMENT", workingDirectory, packageName),
            definitionCase("LIVE-DEFINITION-006", "endcartoucheenvironment", "CAP-DEFINITION-ENVIRONMENT", workingDirectory, packageName),
            definitionCase("LIVE-DEFINITION-007", "cartoucherobust", "CAP-DEFINITION-ROBUST", workingDirectory, packageName),
            definitionCase("LIVE-DEFINITION-008", "cartoucheprotected", "CAP-DEFINITION-PROTECTED", workingDirectory, packageName),
            definitionCase("LIVE-DEFINITION-009", "cartouchelongmacro", "CAP-DEFINITION-LONG", workingDirectory, packageName),
            lookupCase(
                id = "LIVE-DEFINITION-010",
                capabilities =
                    setOf(
                        "CAP-FORMAT-LATEX",
                        "CAP-MEANING",
                        "CAP-DEFINITION-PREAMBLE-ONLY",
                        "CAP-CONTEXT-PREAMBLE",
                    ),
                name = "cartouchepreambleonly",
                kind = QueryKind.MEANING,
                dependencies = listOf(PackageDependency(packageName)),
                workingDirectory = workingDirectory,
                texdefOptions = listOf("--package={$packageName}"),
            ),
        )

    /** The exact origin and source cases. */
    fun locationCases(
        workingDirectory: String,
        packageName: String,
    ): List<LookupCase> =
        listOf(
            locationCase("LIVE-LOCATION-001", "cartouchedirect", QueryKind.ORIGIN, workingDirectory, packageName),
            locationCase("LIVE-LOCATION-002", "cartouchedirect", QueryKind.SOURCE, workingDirectory, packageName),
            lookupCase(
                id = "LIVE-LOCATION-003",
                capabilities =
                    setOf(
                        "CAP-FORMAT-LATEX",
                        "CAP-SOURCE",
                        "CAP-DEFINITION-LONG",
                    ),
                name = "cartouchemultiline",
                kind = QueryKind.SOURCE,
                dependencies = listOf(PackageDependency(packageName)),
                workingDirectory = workingDirectory,
                texdefOptions = listOf("--package={$packageName}"),
            ),
            lookupCase(
                id = "LIVE-LOCATION-004",
                capabilities =
                    setOf(
                        "CAP-FORMAT-LATEX",
                        "CAP-SOURCE",
                        "CAP-DEFINITION-REDEFINITION",
                    ),
                name = "cartoucheredefined",
                kind = QueryKind.SOURCE,
                dependencies = listOf(PackageDependency(packageName)),
                workingDirectory = workingDirectory,
                texdefOptions = listOf("--package={$packageName}"),
            ),
        )

    /** The failure cases. */
    fun failureCases(
        workingDirectory: String,
        packageName: String,
    ): List<LookupCase> =
        listOf(
            lookupCase(
                id = "LIVE-FAILURE-001",
                capabilities = setOf("CAP-FORMAT-LATEX", "CAP-MEANING", "CAP-MISSING-ASSET"),
                name = "section",
                kind = QueryKind.MEANING,
                dependencies = listOf(PackageDependency(packageName)),
                workingDirectory = workingDirectory,
                texdefOptions = listOf("--package={$packageName}"),
            ),
            lookupCase(
                id = "LIVE-FAILURE-002",
                capabilities = setOf("CAP-FORMAT-LATEX", "CAP-MEANING", "CAP-MISSING-ASSET"),
                name = "section",
                kind = QueryKind.MEANING,
                dependencies = listOf(PackageDependency(packageName)),
                workingDirectory = workingDirectory,
                texdefOptions = listOf("--package={$packageName}"),
            ),
        )

    /** The direct numeric-register extension case. */
    fun directRegisterCase(): LookupCase =
        lookupCase(
            id = "LIVE-EXTENSION-001",
            capabilities =
                setOf(
                    "CAP-FORMAT-PLAIN",
                    "CAP-MEANING",
                    "CAP-VALUE",
                    "CAP-EXTENSION-DIRECT-REGISTER",
                ),
            name = "count0",
            kind = QueryKind.VALUE,
            plain = true,
        )

    /** The out-of-range register case. */
    fun outOfRangeRegisterCase(): LookupCase =
        lookupCase(
            id = "LIVE-EXTENSION-002",
            capabilities = setOf("CAP-FORMAT-PLAIN", "CAP-MEANING", "CAP-EXTENSION-DIRECT-REGISTER"),
            name = "count$OUTSIDE_REGISTER_NUMBER",
            kind = QueryKind.MEANING,
            plain = true,
        )

    /** The allocated-register-alias case. */
    fun allocatedRegisterCase(): LookupCase =
        lookupCase(
            id = "LIVE-REGISTER-001",
            capabilities = setOf("CAP-FORMAT-LATEX", "CAP-VALUE", "CAP-REGISTER-ALIASES"),
            name = "cartouchecountalias",
            kind = QueryKind.VALUE,
        )

    /** The development-format source case. */
    fun developmentSourceCase(): LookupCase =
        lookupCase(
            id = DEVELOPMENT_CASE_ID,
            capabilities = setOf("CAP-FORMAT-DEVELOPMENT", "CAP-SOURCE"),
            name = "emph",
            kind = QueryKind.SOURCE,
            development = true,
        )

    /** The development-format case identifier. */
    const val DEVELOPMENT_CASE_ID: String = "LIVE-FORMAT-001"

    /** Every case represented by the executable parity contract. */
    fun documentedCases(): List<LookupCase> =
        lookupCases() +
            packageCases(".", "first", "second") +
            classOptionCases(".", "class") +
            plainInputCases(".", "input.tex") +
            pgfCases(".", "pgf") +
            contextOrderCases(".", "context") +
            definitionCases(".", "definitions") +
            locationCases(".", "definitions") +
            failureCases(".", "failure") +
            listOf(
                directRegisterCase(),
                outOfRangeRegisterCase(),
                allocatedRegisterCase(),
                developmentSourceCase(),
            )

    /** Every case identifier used by the executable parity contract. */
    fun allCaseIds(): Set<String> = documentedCases().map { it.id }.toSet()

    private fun lookupCase(
        id: String,
        capabilities: Set<String>,
        name: String,
        kind: QueryKind,
        plain: Boolean = false,
        development: Boolean = false,
        documentClass: DocumentClass? = null,
        dependencies: List<TeXDependency<*>> = emptyList(),
        contexts: List<InspectionContext<*>> = emptyList(),
        workingDirectory: String? = null,
        texdefOptions: List<String> = emptyList(),
        texdefArgument: String = name,
        texdefAnswerName: String = name,
        texdefEnvironment: Boolean = false,
    ): LookupCase =
        LookupCase(
            id = id,
            capabilityIds = capabilities,
            name = name,
            kind = kind,
            plain = plain,
            development = development,
            documentClass = documentClass,
            dependencies = dependencies,
            contexts = contexts,
            workingDirectory = workingDirectory,
            texdefOptions = texdefOptions,
            texdefArgument = texdefArgument,
            texdefAnswerName = texdefAnswerName,
            texdefEnvironment = texdefEnvironment,
        )

    private fun definitionCase(
        id: String,
        name: String,
        capability: String,
        workingDirectory: String,
        packageName: String,
    ): LookupCase =
        lookupCase(
            id = id,
            capabilities = setOf("CAP-FORMAT-LATEX", "CAP-MEANING", capability),
            name = name,
            kind = QueryKind.MEANING,
            dependencies = listOf(PackageDependency(packageName)),
            workingDirectory = workingDirectory,
            texdefOptions = listOf("--package={$packageName}"),
        )

    private fun locationCase(
        id: String,
        name: String,
        kind: QueryKind,
        workingDirectory: String,
        packageName: String,
    ): LookupCase =
        lookupCase(
            id = id,
            capabilities = setOf("CAP-FORMAT-LATEX", capabilityFor(kind)),
            name = name,
            kind = kind,
            dependencies = listOf(PackageDependency(packageName)),
            workingDirectory = workingDirectory,
            texdefOptions = listOf("--package={$packageName}"),
        )

    private fun capabilityFor(kind: QueryKind): String =
        when (kind) {
            QueryKind.ORIGIN -> "CAP-ORIGIN"
            QueryKind.SOURCE -> "CAP-SOURCE"
            QueryKind.MEANING -> "CAP-MEANING"
            QueryKind.VALUE -> "CAP-VALUE"
            else -> error("No parity capability is defined for query kind ${kind.name}.")
        }
}

private const val OUTSIDE_REGISTER_NUMBER = 32768
private const val ORDER_REFERENCE = "\\def\\cartoucheorderdefined{defined}"
private const val ORDER_DEFINITION = "\\def\\cartoucheorderstate{defined}"
private const val ORDER_CHECK =
    "\\ifx\\cartoucheorderstate\\cartoucheorderdefined\\else" +
        "\\PackageError{cartouche}{cartouche post-probe order mismatch}" +
        "{cartouche post-probe order mismatch}\\fi"
