# Cartouche

_A typed Kotlin API for inspecting TeX control sequences._

## Overview

Cartouche asks TeX about control sequences and returns structured facts:
meanings, values, definition origins, source excerpts, environment endpoints,
PGF keys, definition catalogs, and component metadata.

Cartouche provides a unified query API:

```text
InspectionSession -> Query -> QueryResult
```

```mermaid
flowchart LR
    Session[InspectionSession] --> Query[Query]
    Query --> Backend[InspectionBackend]
    Backend --> Result[QueryResult]
```

The API has target-scoped immutable fluent scopes (`PlainTeXInspectionScope`,
`LaTeXInspectionScope`, and `ContextInspectionScope`) and one unified
`CartoucheDslScope` with target-scoped blocks. Plain TeX, LaTeX, and ConTeXt
are the supported target modes; all three are source-capable for origin and
source lookups, with plain-TeX lookup implemented by the first-party engine
backend (the transitional `texdef` backend reports plain origin/source as
unsupported).
The façade's default backend remains the transitional external
[`texdef`](https://ctan.org/pkg/texdef) backend. Cartouche's first-party
pdfTeX/LuaTeX/XeTeX/ConTeXt backend is selected explicitly. ConTeXt requires
the first-party engine backend and the LuaMetaTeX engine; the transitional
`texdef` backend rejects ConTeXt targets without switching backends.

This documentation describes the current unified API and command-line
interface contract. See [`docs/`](docs) for the normative design, CLI, and
backend contracts.

## Installation

Gradle (Kotlin DSL):

```kotlin
repositories {
    mavenCentral()
    maven {
        url = uri("https://gitlab.com/api/v4/groups/6123324/-/packages/maven")
    }
}

dependencies {
    implementation("org.islandoftex:cartouche:<version>")
}
```

To use the optional cache face, add `org.islandoftex:cartouche-cache:<version>`.

## Modules

Cartouche is organized as a small family of Kotlin Multiplatform modules:

| Module | Role |
|---|---|
| `cartouche` | The user-facing façade and default backend selection |
| `cartouche-api` | Sessions, queries, results, scopes, and backend contracts |
| `cartouche-cache` | Optional backend-neutral inspection and probe cache ports, memory/file/TreasureMap storage, and backend decorator |
| `cartouche-texdef` | The transitional `texdef` backend and its process runner |
| `cartouche-engine` | The first-party pdfTeX, LuaTeX, XeTeX, and ConTeXt backend |
| `cartouche-cli` | The Kotlin Multiplatform `cartouche` command-line interface |
| `cartouche-benchmarks` | Opt-in JMH microbenchmarks (not published) |

Most applications depend only on `cartouche`. It exposes `cartouche-engine`
transitively while retaining `texdef` as the default backend. The optional
`cartouche-cache` module is published separately and can wrap any backend.
The `cartouche-cli` module is not published to Maven.

```mermaid
flowchart TD
    facade[cartouche] --> api[cartouche-api]
    facade --> engine[cartouche-engine]
    facade --> texdef[cartouche-texdef]
    engine --> api
    texdef --> api
    cache[cartouche-cache] --> api
    cache --> engine
    cli[cartouche-cli] --> api
    cli --> facade
    cli --> cache
```

The library targets the JVM, Linux x64, Linux ARM64, macOS ARM64, and Windows
x64.

## API at a glance

| Surface | Public API |
|---|---|
| Targets and sessions | `TeXTarget`, `TeXFormat`, `TeXEngine`, `InspectionSession`, `DocumentClass`, `TeXDependency<T>`, `InputDependency`, `PackageDependency`, `ModuleDependency`, `EnvironmentFileDependency`, `ProductDependency`, `ComponentDependency`, `InspectionContext<T>` |
| Queries and results | `ControlSequence`, `Query<T>`, `QueryKind`, `PGFKeyMode`, `DefinitionCatalogScope`, `DefinitionVisibility`, `DefinitionCatalogDetail`, `ComponentKind`, `QueryResult`, `QueryReport`, `FactResult`, `DefinitionOrigin`, `SourceLocation`, `SourceExcerpt`, `InspectionDiagnostic`, `InspectionFailureKind` |
| Façade and DSL | `Cartouche`, `InspectionScope<T>`, `PlainTeXInspectionScope`, `LaTeXInspectionScope`, `ContextInspectionScope`, `CartoucheDslScope`, `PlainTeXScope`, `LaTeXScope`, `ContextScope`, `cartouche`, `cartoucheWithBackend` |
| Backend SPI | `InspectionBackend`, `BackendCapabilities`, `BackendFeature`, `ProcessRunner`, `ProcessCommand`, `ProcessResult`, `RheaProcessRunner`, `TexdefBackend`, `TeXEngineBackend`, `TeXEngineConfiguration`, `TeXEngineExecutables` |
| Caching | `InspectionCacheKey`, `InspectionCache`, `CachedInspectionBackend`, `InMemoryInspectionCache`, `FileInspectionCache`, `TreasureMapInspectionCache`, `EngineProbeCache`, `TreasureMapProbeCache` |
| Observability | `InspectionEventSink`, `InspectionEvent` (`Process`, `Asset`, `Protocol`, `Cleanup`) |

## Quick start

### The default transitional backend

`Cartouche()` and `cartouche { ... }` select the transitional `texdef`
backend.

```kotlin
val scope =
    Cartouche()
        .forLaTeX(TeXEngine.LUA)
        .withClass(DocumentClass("article", "11pt"))
        .withDependency(PackageDependency("amsmath"))
        .withDependency(PackageDependency("xparse", "log-declarations=false"))

val result = scope.execute(Query.Meaning(ControlSequence("section")))
```

Plain TeX uses the same scope type:

```kotlin
val scope =
    Cartouche()
        .forPlainTeX(TeXEngine.PDF)
        .withDependency(InputDependency("answers.tex"))
        .withContext(InspectionContext.Environment("itemize"))

val result = scope.execute(Query.Meaning(ControlSequence("noindent")))
```

### The first-party TeX-engine backend

Select the first-party backend explicitly. Its process boundary is injected,
so applications control how TeX and Kpathsea tools are launched. ConTeXt uses
this backend with the LuaMetaTeX engine.

```kotlin
val engineBackend =
    TeXEngineBackend(
        runner = RheaProcessRunner(),
        executables =
            TeXEngineExecutables(
                pdfTeX = "pdftex",
                luaTeX = "luatex",
                xeTeX = "xetex",
                context = "context",
            ),
        workingDirectory = null,
        timeout = 30.seconds,
    )

val result =
    Cartouche.withBackend(engineBackend)
        .forLaTeX(TeXEngine.LUA)
        .execute(Query.Inspect(ControlSequence("section")))
```

ConTeXt uses the same backend and facade:

```kotlin
val report =
    Cartouche.withBackend(engineBackend)
        .forConTeXt()
        .withDependency(ModuleDependency("mymodule"))
        .withDependency(EnvironmentFileDependency("myenv.tex"))
        .withDependency(ProductDependency("myproduct.tex"))
        .withDependency(ComponentDependency("mycomponent.tex"))
        .withContext(InspectionContext.Environment("itemize"))
        .executeAll(
            listOf(
                Query.Meaning(ControlSequence("section")),
                Query.Value(ControlSequence("textwidth")),
                Query.Origin(ControlSequence("section")),
                Query.Source(ControlSequence("section")),
            ),
        )
```

The DSL equivalent is:

```kotlin
val report =
    cartoucheWithBackend(engineBackend) {
        latex(engine = TeXEngine.LUA) {
            inspect("section")
        }
    }
```

The first-party backend inventories required assets before running TeX and
checks direct file dependencies again from TeX. ConTeXt modules, environment
files, products, and components are inventoried through Kpathsea without
requiring a format.
Missing required assets are reported as `InspectionFailureKind.MISSING_ASSET`.
A command that cannot be launched raises `ProcessUnavailableException`, a
subtype of `ProcessException`; other process-boundary failures remain a plain
`ProcessException`.

## The unified query model

### Sessions and scopes

`InspectionSession` is the complete, immutable description of one
inspection:

| Field | Type | Default | Meaning |
|---|---|---|---|
| `target` | `TeXTarget` | required | Selected format and engine |
| `documentClass` | `DocumentClass?` | `null` | Optional LaTeX document class |
| `dependencies` | `List<TeXDependency<*>>` | empty | Ordered plain inputs, LaTeX packages, or ConTeXt modules, environment files, products, and components |
| `contexts` | `List<InspectionContext<*>>` | empty | Ordered probe contexts |
| `texOptions` | `List<String>` | empty | Exact ordered TeX invocation arguments |
| `temporaryDirectory` | `String?` | `null` | Directory for generated inspection files |

`temporaryDirectory` does not replace the backend's configured TeX working
directory. The first-party engine writes its generated inspection document
there while TeX itself continues to run in the configured working directory.

`InspectionScope<T>` is the shared target-parameterized fluent contract.
`Cartouche.forPlainTeX()` returns `PlainTeXInspectionScope`,
`Cartouche.forLaTeX()` returns `LaTeXInspectionScope`, and
`Cartouche.forConTeXt()` returns `ContextInspectionScope`. Every configuration
method returns a new scope with the same concrete target type and leaves the
original unchanged:

| Member | Purpose |
|---|---|
| `session` | The complete immutable `InspectionSession` |
| `target` | The selected target, typed as `TeXTarget.Plain`, `TeXTarget.LaTeX`, or `TeXTarget.Context` |
| `withDependency(dependency: TeXDependency<T>)` | Adds one ordered target-compatible dependency |
| `withClass(documentClass: DocumentClass)` | Selects a LaTeX document class; only on `LaTeXInspectionScope` |
| `withContext(context: InspectionContext<T>)` | Adds one ordered target-compatible probe context |
| `withTexOption(option: String)` | Appends one exact TeX argv element |
| `withTexOptions(options: Iterable<String>)` | Appends ordered exact TeX argv elements |
| `withTemporaryDirectory(directory: String)` | Selects the inspection-artifact directory |
| `execute(query: Query<T>)` | Validates and executes one target-compatible query |
| `executeAll(queries: Iterable<Query<T>>)` | Validates the batch, then executes in order and returns `QueryReport` |

```kotlin
val scope =
    Cartouche()
        .forLaTeX(TeXEngine.LUA)
        .withClass(DocumentClass("article", "11pt"))
        .withDependency(PackageDependency("amsmath"))
        .withContext(InspectionContext.Preamble)
        .withTexOption("-file-line-error")
        .withTemporaryDirectory("/tmp/cartouche")
```

A direct session is useful for backend-SPI integrations or callers that need
to capture immutable configuration explicitly:

```kotlin
val session =
    InspectionSession(
        target = TeXTarget.LaTeX(TeXEngine.LUA),
        documentClass = DocumentClass("article", "11pt"),
        dependencies = listOf(PackageDependency("amsmath", "fleqn")),
        contexts = listOf(InspectionContext.Environment("itemize")),
        texOptions = listOf("-file-line-error"),
        temporaryDirectory = "/tmp/cartouche",
    )
```

`InspectionSession` validates target/configuration combinations on
construction. `session.validate(query)` remains the runtime defense for direct
backend and SPI callers: it rejects a LaTeX-only query for a plain or ConTeXt
target, and validates component metadata kinds against the target. Origin and
source queries are valid for all three source-capable targets; the first-party
engine implements plain TeX and the transitional `texdef` backend reports
plain origin/source as unsupported. A ConTeXt session rejects classes,
packages, plain inputs, and the LaTeX-only `Preamble` and `BeforeClass`
contexts.

A scope executes one query with `execute` or an ordered batch with
`executeAll`:

```kotlin
val report =
    scope.executeAll(
        listOf(
            Query.Meaning(ControlSequence("section")),
            Query.Value(ControlSequence("textwidth")),
        ),
    )
```

`QueryReport.results` contains one result per query in query order.
`QueryReport.failures` lists top-level failed queries, while
`QueryReport.diagnostics` also includes diagnostics from composite results.

### Targets, formats, and engines

Cartouche's official product capitalization is **TeX**, **LaTeX**, and
**PGF**. Kotlin identifiers follow that convention: `TeXTarget`,
`TeXFormat`, `TeXEngine`, `forPlainTeX`, `forLaTeX`, `plainTeX`, `latex`,
`pgfKey`, `PGFKeyMode`, and `Query.PGFKey`.

| Type | Values |
|---|---|
| `TeXTarget` | `TeXTarget.Plain`, `TeXTarget.LaTeX`, `TeXTarget.Context` |
| `TeXFormat` | `TeXFormat.PLAIN`, `TeXFormat.LATEX`, `TeXFormat.CONTEXT` |
| `TeXEngine` | `TeXEngine.PDF`, `TeXEngine.LUA`, `TeXEngine.XE`, `TeXEngine.LUAMETATEX` |

LaTeX can select a development format:

```kotlin
val scope = Cartouche().forLaTeX(TeXEngine.LUA, development = true)
```

Plain TeX has no development-format option. `TeXTarget.Context` defaults to
`TeXEngine.LUAMETATEX` and rejects every other engine; plain and LaTeX targets
reject `LUAMETATEX`. The engine names map to the backend executables as
follows:

| `TeXEngine` | Plain TeX executable | LaTeX executable | ConTeXt executable |
|---|---|---|---|
| `PDF` | `pdftex` | `pdflatex` | — |
| `LUA` | `luatex` | `lualatex` / `dvilualatex` format variant | — |
| `XE` | `xetex` | `xelatex` | — |
| `LUAMETATEX` | — | — | `context` |

## Dependencies, document classes, and contexts

| Type | Constructor | Target requirement | Notes |
|---|---|---|---|
| `DocumentClass` | `DocumentClass(name, vararg options)` | LaTeX | Option order is preserved |
| `InputDependency` | `InputDependency(name)` | `TeXTarget.Plain` | Paths are validated |
| `PackageDependency` | `PackageDependency(name, vararg options)` | `TeXTarget.LaTeX` | Option order is preserved |
| `ModuleDependency` | `ModuleDependency(name)` | `TeXTarget.Context` | Loaded with `\usemodule` |
| `EnvironmentFileDependency` | `EnvironmentFileDependency(name)` | `TeXTarget.Context` | Loaded with `\environment` |
| `ProductDependency` | `ProductDependency(name)` | `TeXTarget.Context` | Loaded with `\product` |
| `ComponentDependency` | `ComponentDependency(name)` | `TeXTarget.Context` | Loaded with `\component` |
| `InspectionContext.Environment` | `Environment(name)` | `TeXTarget` | Surrounds the probe |
| `InspectionContext.Before` | `Before(code)` | `TeXTarget` | Code before the probe |
| `InspectionContext.After` | `After(code)` | `TeXTarget` | Code after the probe |
| `InspectionContext.OtherCode` | `OtherCode(code)` | `TeXTarget` | Preamble code |
| `InspectionContext.Preamble` | `Preamble` | `TeXTarget.LaTeX` | LaTeX only |
| `InspectionContext.BeforeClass` | `BeforeClass` | `TeXTarget.LaTeX` | Runs before `\documentclass` |

Environment, before, and after contexts are composed around the probe in
caller order; post-probe actions are emitted in reverse order. For ConTeXt,
environment contexts become `\start<name>` and `\stop<name>` control
sequences, module, environment-file, product, and component dependencies are
emitted in caller order before `\starttext`, and `OtherCode` is placed before
the document body. With `BeforeClass`, the first-party engine loads caller
package dependencies in caller order before the probe and before
`\documentclass`. Common contexts are valid in every target scope; `Preamble`,
`BeforeClass`, and LaTeX dependencies are accepted only by LaTeX scopes at
compile time. `ModuleDependency`, `EnvironmentFileDependency`,
`ProductDependency`, and `ComponentDependency` are accepted only by ConTeXt
scopes.

```kotlin
val scope =
    Cartouche()
        .forLaTeX(TeXEngine.PDF)
        .withClass(DocumentClass("article", "11pt"))
        .withDependency(PackageDependency("amsmath", "fleqn"))
        .withContext(InspectionContext.Environment("itemize"))
        .withContext(InspectionContext.Before("\\message{before}"))
        .withContext(InspectionContext.After("\\message{after}"))
        .withContext(InspectionContext.Preamble)
```

## Queries

`Query<in T>` is the sealed request type. Its `kind` property returns the
stable `QueryKind`, `requiresLaTeX` remains runtime metadata, and the target
requirement `T` controls which scopes accept the query at compile time. Common
queries use `Query<TeXTarget>`; origin and source queries use
`Query<TeXTarget.SourceCapable>`; LaTeX-only queries use
`Query<TeXTarget.LaTeX>`. The public `TeXTarget.SourceCapable` marker is
implemented by `TeXTarget.Plain`, `TeXTarget.LaTeX`, and `TeXTarget.Context`.
All three scopes and sessions accept `Query.Origin` and `Query.Source`; the
first-party engine provides plain-TeX discovery and the transitional `texdef`
backend reports plain origin/source as unsupported. ConTeXt supports the common
queries plus `Origin` and `Source`.

| Query | `QueryKind` | Target requirement | Result | Purpose |
|---|---|---|---|---|
| `Query.Inspect` | `INSPECT` | `Query<TeXTarget>` | `QueryResult.Inspect` | All applicable facts about a control sequence |
| `Query.Meaning` | `MEANING` | `Query<TeXTarget>` | `QueryResult.Meaning` | A control sequence's TeX meaning |
| `Query.Value` | `VALUE` | `Query<TeXTarget>` | `QueryResult.Value` | A control sequence's current TeX value |
| `Query.Origin` | `ORIGIN` | `Query<TeXTarget.SourceCapable>` | `QueryResult.Origin` | File where a control sequence was first defined |
| `Query.Source` | `SOURCE` | `Query<TeXTarget.SourceCapable>` | `QueryResult.Source` | Source excerpt defining a control sequence |
| `Query.EnvironmentEndpoints` | `ENVIRONMENT_ENDPOINTS` | `Query<TeXTarget>` | `QueryResult.EnvironmentEndpoints` | A begin/end environment endpoint pair |
| `Query.PGFKey` | `PGF_KEY` | `Query<TeXTarget.LaTeX>` | `QueryResult.PGFKey` | Handler implementing a PGF key path |
| `Query.DefinitionCatalog` | `DEFINITION_CATALOG` | `Query<TeXTarget>` | `QueryResult.DefinitionCatalog` | A catalog of definitions |
| `Query.ComponentMetadata` | `COMPONENT_METADATA` | `Query<TeXTarget>` | `QueryResult.ComponentMetadata` | Package, class, product, or component metadata |

For ConTeXt targets, environment-endpoint lookup addresses `\start<name>` and
`\stop<name>`. ConTeXt origin and source discovery covers selected modules,
environment files, products, and components, caller-provided context code,
dynamically loaded source files reported by LMTX in load order, and preloaded
base-format definitions whose exact declaration can be located in the loaded
format sources. Preloaded resolution follows the running format's build log and
is a strict fallback after dynamic and caller-context sources; primitives and
generated commands without a locatable declaration return `NOT_FOUND`.
Composite facts retain their meaning and value alongside those failures.
`Query.ComponentMetadata` is accepted by LaTeX scopes for `PACKAGE`/`CLASS`
and by ConTeXt scopes for `PRODUCT`/`COMPONENT`; a target/kind mismatch is
rejected before backend execution.

For plain TeX targets, the first-party engine backend resolves origin and
source from preloaded plain-format sources (`plain.tex` plus an optional engine
format source), selected inputs, recorder/load-order files, and caller context
code in the generated inspection document. Primitives and generated definitions
without a locatable declaration return `NOT_FOUND`, and the transitional
`texdef` backend reports plain origin/source as unsupported.

### Control sequences

`ControlSequence` accepts a name with or without one leading backslash and
canonicalizes it: `ControlSequence("\\section")` and
`ControlSequence("section")` compare equal and have canonical `name ==
"section"`. `toString()` returns the conventional leading-backslash spelling.
Names reject blank values, whitespace, control characters, embedded
backslashes, and multi-character `#` or `^` prefixes reserved as query
modifiers; single-character control symbols remain valid.

```kotlin
val section = ControlSequence("\\section")
check(section.name == "section")
check(section == ControlSequence("section"))
```

Every query can be executed alone or in an ordered batch:

```kotlin
val report =
    scope.executeAll(
        listOf(
            Query.EnvironmentEndpoints("itemize"),
            Query.PGFKey("/tikz/draw", PGFKeyMode.EXACT),
            Query.DefinitionCatalog(
                scope = DefinitionCatalogScope.SESSION,
                detail = DefinitionCatalogDetail.FULL,
            ),
            Query.ComponentMetadata("amsmath", ComponentKind.PACKAGE),
        ),
    )
```

`Query.PGFKey` uses `PGFKeyMode.COMMON` by default or
`PGFKeyMode.EXACT` for an exact handler suffix.

```kotlin
val key =
    Query.PGFKey(
        path = "/tikz/draw",
        mode = PGFKeyMode.EXACT,
    )
```

The corresponding unified DSL helper is `pgfKey`:

```kotlin
val report =
    cartouche {
        latex {
            pgfKey(
                path = "/tikz/draw",
                mode = PGFKeyMode.EXACT,
            )
        }
    }
```

The first-party engine loads the `pgfkeys` machinery for a PGF-key query. If
the session already depends on `pgfkeys`, its options and caller order are
preserved and no duplicate package is introduced. A dependency named `pgf`
remains an ordinary caller dependency.

### Definition catalogs

`Query.DefinitionCatalog` has three independent axes:

| Axis | Values | Meaning |
|---|---|---|
| `DefinitionCatalogScope` | `SELECTED_COMPONENTS`, `SESSION` | Restrict definitions to the selected class/packages, or collect them throughout the session |
| `DefinitionVisibility` | `USER_LEVEL`, `COMPLETE` | Include conventional user-level names, or every discovered name |
| `DefinitionCatalogDetail` | `NAMES`, `MEANINGS`, `FULL` | Return names only, names and meanings, or names, meanings, and available source excerpts |

The axes are independent. For example, a complete catalog over the whole
session with names only is a valid combination. `USER_LEVEL` excludes names
containing `@`; `COMPLETE` does not.

`SELECTED_COMPONENTS` restricts the first-party catalog to the selected LaTeX
class and packages, the selected plain-TeX inputs, or the selected ConTeXt
modules, environment files, products, and components. `SESSION` additionally
includes definitions from loaded recorder inputs and caller-provided context
code. Cartouche's own generated protocol helpers are not reported as session
definitions.

```kotlin
val catalog =
    Query.DefinitionCatalog(
        scope = DefinitionCatalogScope.SESSION,
        visibility = DefinitionVisibility.COMPLETE,
        detail = DefinitionCatalogDetail.NAMES,
    )
```

A catalog can also carry `ignoredCommands` and `ignoredPatterns`.

### Component metadata

`Query.ComponentMetadata` reports a package's, class's, product's, or
component's version, date, description, and defining file. Every metadata fact
is independently optional. A valid declaration without optional information is
a successful result with absent facts, not a failure. For LaTeX
`PACKAGE`/`CLASS`, the first-party engine reads the declaration positionally:
an optional date, then an optional version, then the description. For ConTeXt
`PRODUCT`/`COMPONENT`, the declaring file must contain `\startproduct` or
`\startcomponent` for the requested name in bracketed or space-delimited form;
the optional version, date, and description remain absent. A missing file is
`NOT_FOUND`; a present file without a matching declaration is
`MALFORMED_OUTPUT`. A target/kind mismatch is rejected by session validation.

```kotlin
val result = scope.execute(Query.ComponentMetadata("amsmath", ComponentKind.PACKAGE))
if (result is QueryResult.ComponentMetadata) {
    val version = result.version
    val date = result.date
    val description = result.description
    val file = result.file
}
```

## Inspect results and partial facts

`Query.Inspect` requests all applicable facts in this order:

1. meaning;
2. value;
3. origin;
4. source.

`QueryResult.Inspect` exposes those facts as `meaning`, `value`, `origin`, and
`source`. Each fact is a `FactResult`:

- `FactResult.Success` contains the obtained value;
- `FactResult.Unsupported` says that the selected backend deliberately does
  not provide that fact;
- `FactResult.NotApplicable` says that the fact does not apply to the
  inspected definition, such as a defined control sequence without a value;
- `FactResult.Failure` contains an `InspectionDiagnostic` for an actual
  failure.

Partial results are retained. One failed fact does not discard the facts that
were obtained successfully. Neither an unsupported nor a not-applicable fact is
an actual failure, so neither makes `hasFailure` true. An actual
`FactResult.Failure` does make the composite result, and therefore a containing
`QueryReport`, report `hasFailure == true`. A direct `Query.Value` for a
defined control sequence without a value remains a `NOT_FOUND` failure; only
`Query.Inspect` classifies that value fact as not applicable.

A whole query that the selected backend cannot represent is returned as
`QueryResult.Failure` with an `UNSUPPORTED` diagnostic. Unlike an unsupported
fact inside a composite result, the requested query did not complete, so this
top-level failure does make `hasFailure` true.

```kotlin
val result = scope.execute(Query.Inspect(ControlSequence("section")))

if (result is QueryResult.Inspect) {
    val meaning = result.meaning
    val value = result.value
    val origin = result.origin
    val source = result.source
}
```

`SourceExcerpt.location` is an optional `SourceLocation`, so a source answer
may contain source text without a recoverable file and line. Origin and source
queries are available for plain TeX, LaTeX, and ConTeXt targets; plain-TeX
lookup requires the first-party engine backend, while the transitional
`texdef` backend reports plain origin/source as unsupported. For ConTeXt and
plain-TeX caller context code, the recovered location points at the temporary
generated inspection document.

### Result types and reports

Every `QueryResult` exposes the answered `query` (`Query<*>`) and a
`hasFailure` flag:

| `QueryResult` variant | Additional fields |
|---|---|
| `Meaning` | `text: String` |
| `Value` | `text: String` |
| `Origin` | `origin: DefinitionOrigin` (`fileName`, `path`) |
| `Source` | `excerpt: SourceExcerpt` (`text`, optional `location: SourceLocation`) |
| `Inspect` | `meaning`, `value`, `origin`, `source`: `FactResult` values |
| `EnvironmentEndpoints` | `begin`, `end`: `EnvironmentEndpoint` values |
| `PGFKey` | `handler: ControlSequence`; `meaning`, `origin`, `source`: `FactResult` values |
| `DefinitionCatalog` | `files: List<DefinitionFile>`; each file has `origin` and ordered `definitions: List<DefinitionEntry>` |
| `ComponentMetadata` | nullable `version`, `date`, `description`, `file` |
| `Failure` | `diagnostic: InspectionDiagnostic`; `hasFailure == true` |

`FactResult` distinguishes deliberate backend gaps from actual failures:

| `FactResult` variant | Payload | Meaning |
|---|---|---|
| `Success(value)` | obtained value | The fact was established |
| `Unsupported(message)` | explanation | The backend deliberately does not provide the fact |
| `NotApplicable(message)` | explanation | The fact does not apply to the inspected definition |
| `Failure(diagnostic)` | `InspectionDiagnostic` | The backend attempted the fact and failed |

`QueryReport` wraps an ordered batch:

| Property | Type | Meaning |
|---|---|---|
| `session` | `InspectionSession` | Session used for the batch |
| `results` | `List<QueryResult>` | One result per query in query order |
| `failures` | `List<QueryResult.Failure>` | Top-level failed queries only |
| `diagnostics` | `List<InspectionDiagnostic>` | Diagnostics from top-level and composite failures |
| `hasFailure` | `Boolean` | True when any result contains an actual failure |

```kotlin
val report = scope.executeAll(listOf(Query.Meaning(ControlSequence("section"))))
if (report.hasFailure) {
    report.failures.forEach { failure -> println(failure.diagnostic.message) }
    report.diagnostics.forEach { diagnostic -> println(diagnostic.message) }
}
```

`InspectionDiagnostic` carries `kind`, `message`, and an optional backend
`exitCode`. Failure kinds are:

| `InspectionFailureKind` | Meaning |
|---|---|
| `COMPILE_ERROR` | The generated TeX document did not compile |
| `TOOL_ERROR` | The backend failed or rejected its arguments |
| `NOT_FOUND` | The requested information was absent from the answer |
| `MALFORMED_OUTPUT` | The answer did not match Cartouche's expected shape |
| `MISSING_ASSET` | A required package, class, input, engine, or tool was unavailable |
| `UNSUPPORTED` | The selected backend does not support the requested capability |

## Target-scoped DSL

The outer `CartoucheDslScope` selects exactly one target. Each target has its
own receiver, so a LaTeX-only operation cannot be called on a plain-TeX block.
Configuration and queries are collected in the block, and the queries run
after the outer block returns.

```kotlin
val report =
    cartouche {
        latex(engine = TeXEngine.LUA) {
            documentClass("article", "11pt")
            usePackage("amsmath")
            environment("itemize")
            inspect("section")
            meaning("textwidth")
            origin("section")
            source("section")
        }
    }
```

`ContextScope` exposes `module`, `environmentFile`, `product`, `component`,
`environment`, `before`, `after`, `otherCode`, `texOption`,
`temporaryDirectory`, and the query helpers `inspect`, `meaning`, `value`,
`origin`, `source`, `environmentEndpoints`, `definitions`, and
`componentMetadata`.

`LaTeXScope` exposes `documentClass`, `usePackage`, `environment`, `before`,
`after`, `otherCode`, `preamble`, `beforeClass`, `texOption`,
`temporaryDirectory`, and the query helpers `inspect`, `meaning`, `value`,
`origin`, `source`, `environmentEndpoints`, `pgfKey`, `definitions`, and
`componentMetadata`.

`PlainTeXScope` exposes only operations valid on plain TeX. `LaTeXScope` adds
LaTeX-only configuration and query helpers:

| Operation | `PlainTeXScope` | `LaTeXScope` | `ContextScope` |
|---|---|---|---|
| `input(name)` | yes | — | — |
| `documentClass(name, vararg options)` | — | yes | — |
| `usePackage(name, vararg options)` | — | yes | — |
| `module(name)` | — | — | yes |
| `environmentFile(name)` | — | — | yes |
| `product(name)` | — | — | yes |
| `component(name)` | — | — | yes |
| `environment(name)` | yes | yes | yes |
| `before(code)`, `after(code)`, `otherCode(code)` | yes | yes | yes |
| `preamble()`, `beforeClass()` | — | yes | — |
| `texOption(option)` | yes | yes | yes |
| `temporaryDirectory(directory)` | yes | yes | yes |
| `inspect`, `meaning`, `value` | yes | yes | yes |
| `origin`, `source` | yes | yes | yes |
| `environmentEndpoints(name)` | yes | yes | yes |
| `pgfKey(path, mode)` | — | yes | — |
| `definitions(...)` | yes | yes | yes |
| `componentMetadata(...)` | — | yes | yes |

Plain-TeX example:

```kotlin
val report =
    cartouche {
        plainTeX(engine = TeXEngine.PDF) {
            input("answers.tex")
            before("\\message{probe}")
            meaning("noindent")
            value("hsize")
        }
    }
```

ConTeXt example with the first-party backend:

```kotlin
val report =
    cartoucheWithBackend(engineBackend) {
        context {
            module("mymodule")
            environmentFile("myenv.tex")
            product("myproduct.tex")
            component("mycomponent.tex")
            environment("itemize")
            meaning("section")
            value("textwidth")
            origin("section")
            source("section")
        }
    }
```

There is no flat generic `query(Query)` helper that can bypass target
validation.

## TeX options and temporary files

TeX options are opaque argv elements. Cartouche preserves their order and
does not invoke a shell, split whitespace, or reinterpret an option string.

```kotlin
val scope =
    Cartouche()
        .forPlainTeX()
        .withTexOptions(listOf("-file-line-error", "job name=with space"))
```

Each list element remains exactly one argument. The first-party engine can
preserve these arguments. The transitional backend reports the query as
unsupported when its external `texdef` grammar cannot preserve them; it does
not silently split or rewrite them.

The session's `temporaryDirectory` is separate from the TeX working
directory. It receives the generated inspection document, while the engine
continues to run in its configured working directory. Caller-supplied job-name
and output-directory arguments are preserved exactly; the first-party engine
also follows their effective values when locating and cleaning recorder
output.

## Backend selection and the SPI

`InspectionBackend` is the backend-neutral SPI. A backend receives the
complete `InspectionSession` and one `Query`, and returns one `QueryResult`.
It also reports its name, version, availability, and machine-readable
`BackendCapabilities`.

| `InspectionBackend` member | Type | Purpose |
|---|---|---|
| `name` | `String` | Stable backend name |
| `execute(session, query)` | `QueryResult` | Execute one query (`Query<*>`) for one session |
| `version()` | `String` | Report the backend's version |
| `isAvailable()` | `Boolean` | Report whether the backend can currently be reached |
| `capabilities()` | `BackendCapabilities` | Report formats, engines, queries, and optional features |

| `BackendCapabilities` field | Type | Meaning |
|---|---|---|
| `backendName`, `backendVersion` | `String` | Backend identity and version (the engine backend reports the first reachable TeX engine version) |
| `available` | `Boolean` | Whether the backend is reachable |
| `formats` | `Set<TeXFormat>` | Supported target formats |
| `engines` | `Set<TeXEngine>` | Supported TeX engines |
| `queries` | `Set<QueryKind>` | Supported query kinds |
| `features` | `Set<BackendFeature>` | Optional capabilities beyond core queries |

`BackendFeature` values are `SESSION_CATALOG` (session-wide definition
catalogs), `EXACT_TEX_OPTIONS` (each `texOptions` element preserved exactly),
`TEMPORARY_DIRECTORY` (a separate inspection-artifact directory), and
`SHELL_ESCAPE` (TeX shell escape). Origin and source are core source-capable
target queries, not optional features.

Select a custom implementation through the existing factories:

```kotlin
val scope = Cartouche.withBackend(MyBackend()).forLaTeX()
val result = scope.execute(Query.Meaning(ControlSequence("section")))

val report =
    cartoucheWithBackend(MyBackend()) {
        latex {
            meaning("section")
        }
    }
```

Custom backends implement the unified backend SPI directly; the
[`cartouche-examples`](cartouche-examples) project contains a compiled
`ExampleBackend`. The façade also exposes its selected backend's status:

| `Cartouche` member | Type | Meaning |
|---|---|---|
| `backendVersion` | `String` | Selected backend's reported version |
| `isAvailable` | `Boolean` | Whether the selected backend can currently be reached |
| `capabilities` | `BackendCapabilities` | Selected backend's full capability report |

### First-party engine configuration

`TeXEngineBackend` accepts a `ProcessRunner` and either individual host
settings or a `TeXEngineConfiguration`:

| `TeXEngineConfiguration` field | Default | Meaning |
|---|---|---|
| `executables` | `TeXEngineExecutables()` | Physical engine executables |
| `kpseWhich` | `"kpsewhich"` | Asset-inventory tool |
| `workingDirectory` | `null` | Directory in which TeX runs and writes |
| `timeout` | `null` | Maximum duration of each host-side process |

| `TeXEngineExecutables` field | Default |
|---|---|
| `pdfTeX` | `"pdftex"` |
| `luaTeX` | `"luatex"` |
| `xeTeX` | `"xetex"` |
| `context` | `"context"` |

```kotlin
val backend =
    TeXEngineBackend(
        runner = RheaProcessRunner(),
        configuration =
            TeXEngineConfiguration(
                executables = TeXEngineExecutables(luaTeX = "/opt/texbin/luatex"),
                workingDirectory = "/work/project",
                timeout = 30.seconds,
            ),
    )
```

The other public constructor forms are `TeXEngineBackend(runner)`,
`TeXEngineBackend(runner, executables)`,
`TeXEngineBackend(runner, executables, workingDirectory, timeout)`, and the
event-sink variants.

### Optional caching face

The published `cartouche-cache` module wraps any `InspectionBackend` without
changing the API or result model:

```kotlin
val backend =
    CachedInspectionBackend(
        delegate = TeXEngineBackend(RheaProcessRunner()),
        cache = FileInspectionCache(
            directory = "/tmp/cartouche-cache",
            timeToLive = 24.hours,
            maxBytes = 64L * 1024 * 1024,
        ),
    )
val cartouche = Cartouche.withBackend(backend)
```

`InspectionCache` is the backend-neutral port. `InMemoryInspectionCache`
keeps answers in process memory with TTL and byte-budget eviction;
`FileInspectionCache` persists checksummed entries with atomic replacement,
bounded storage, TTL expiry, and explicit invalidation; both existing APIs
remain intact. `TreasureMapInspectionCache` is the stamp-validated persistent
store used by the CLI:

```kotlin
val cache =
    TreasureMapInspectionCache(
        directory = "/path/to/cartouche-cache",
    )
val backend = CachedInspectionBackend(delegate, cache)
```

It stores entries in a TreasureMap database, marks them with cache schema and
backend version, and validates file stamps for session dependencies and
recorded source/origin files without a TTL. Relative session candidates are
anchored to the invocation working directory and stored as normalized absolute
stamp paths, so validation is independent of the reading process's working
directory. Lookups are read-only and degrade
to misses when missing, stale, corrupt, or locked; writes use the
single-writer claim, self-heal a corrupt directory once, and otherwise continue
uncached. Cache keys are derived deterministically from backend identity, the
complete session, and the query. Cache failures degrade to misses.
`invalidate(controlSequence)` and `invalidateAll()` provide explicit
invalidation; successful answers and deterministic `NOT_FOUND` failures are
cached, while process exceptions and compile/tool/missing-asset/malformed
failures are not.

The first-party engine can additionally reuse positive host probe facts across
invocations through `EngineProbeCache`:

```kotlin
val probeCache = TreasureMapProbeCache(
    directory = "/path/to/cartouche-cache",
)
val backend = TeXEngineBackend(RheaProcessRunner(), probeCache)
```

`TreasureMapProbeCache` stores only positive executable resolution-and-version
probes, individual Kpathsea lookups, complete ConTeXt source-lookup batches,
and parsed source-definition indexes in a separate `probes` collection under
the same root. Entries carry
deterministic keys, schema marker `cartouche-engine-probe/1`, observed file
stamps, and an allowlisted environment snapshot. Read-only lookups treat
missing, stale, corrupt, or mismatched entries as misses, cached paths are
revalidated for executable/tool identity and readability, and writes use the
single-writer claim with self-healing and graceful fallback. `prepare()` opens
the database read-write once to create or verify it without writing entries,
clearing, pruning, deleting, or self-healing; it returns `false` on locked,
corrupt, or I/O failure. Persisted source-definition indexes are capped at
256 KiB and malformed, out-of-range, or oversized values are rebuilt by
scanning. Negative probe outcomes are never persisted.

The default `RheaProcessRunner` delegates process execution to
[Rhea](https://gitlab.com/islandoftex/libraries/rhea). It preserves standard
output, standard error, and the exit code, and closes child standard input by
default.

```kotlin
val cartouche = Cartouche(RheaProcessRunner("/opt/texbin/texdef"))
```

### Process boundary

| Type | Fields | Meaning |
|---|---|---|
| `ProcessCommand` | `arguments`, optional `executable`, `standardInput`, `workingDirectory`, `timeout` | One shell-free process invocation |
| `ProcessResult` | `exitCode`, `standardOutput`, `standardError` | Captured command result |
| `ProcessRunner` | `run(command): ProcessResult` | Injectable process boundary |

```kotlin
// Command arguments are already separate argv elements; no shell runs.
val runner = ProcessRunner { ProcessResult(exitCode = 0, standardOutput = "", standardError = "") }
val scope = Cartouche(runner).forPlainTeX()
```

`ProcessCommand` and `ProcessRunner` are public so applications and tests can
replace the process boundary. The first-party engine uses the same port for
`kpsewhich`, version probes, and the selected TeX engine.

## Process failures and lifecycle events

| Exception | Meaning |
|---|---|
| `ProcessUnavailableException` | The external command could not be launched; subtype of `ProcessException` |
| `ProcessException` | Timeout, interruption, destruction, or host-side capture failure after launch |
| `InvalidRequestException` | Session or query validation failed before backend execution |

A command that cannot be launched raises `ProcessUnavailableException`, which
is a subtype of `ProcessException`. Timeouts, interruptions, destruction, and
host-side capture failures remain ordinary `ProcessException` values:

```kotlin
try {
    scope.execute(query)
} catch (failure: ProcessUnavailableException) {
    reportUnavailableCommand(failure)
} catch (failure: ProcessException) {
    reportProcessBoundaryFailure(failure)
}
```

For structured observability, inject an `InspectionEventSink`. It receives
typed process, asset, protocol, and cleanup events in backend-operation order;
the default sink is a no-op. Events never contain command lines, arguments,
paths, or TeX output, and the API adds no logging dependency:

```kotlin
val events = mutableListOf<InspectionEvent>()
val backend =
    TeXEngineBackend(
        runner = RheaProcessRunner(),
        eventSink = InspectionEventSink { event -> events += event },
    )
```

The transitional backend accepts a sink in the same way with
`TexdefBackend(runner, eventSink)`.

| `InspectionEvent` | Payload | Phases / kinds |
|---|---|---|
| `Process` | `phase`, optional `exitCode` | `STARTED`, `COMPLETED`, `FAILED` |
| `Asset` | `kind`, `phase` | Kinds: `ENGINE`, `KPATHSEA`, `DOCUMENT_CLASS`, `PACKAGE`, `INPUT`, `WORKING_DIRECTORY`, `TEMPORARY_DIRECTORY`, `FORMAT_SOURCE`; phases: `RESOLVED`, `MISSING` |
| `Protocol` | `phase` | `PARSED`, `FAILED` |
| `Cleanup` | `phase` | `COMPLETED`, `FAILED` |

## Transitional `texdef` boundaries

The default backend is transitional by design. The public API remains
backend-neutral, but the external tool's grammar remains the authority.

| Capability | `TexdefBackend` | `TeXEngineBackend` |
|---|---|---|
| Target formats | Plain TeX, LaTeX | Plain TeX, LaTeX, ConTeXt |
| Engines | pdf, lua, xe | pdf, lua, xe, luametatex (ConTeXt only) |
| Core query kinds | All public query kinds | All public query kinds |
| `SESSION_CATALOG` | no | yes |
| `EXACT_TEX_OPTIONS` | no | yes |
| `TEMPORARY_DIRECTORY` | no | yes |
| `SHELL_ESCAPE` | no | no |

`TexdefBackend` can be constructed directly too:

```kotlin
val backend = TexdefBackend(RheaProcessRunner("/opt/texbin/texdef"))
val scope = Cartouche.withBackend(backend).forLaTeX()
```

In particular:

- external origin and source modes are available only for LaTeX with the
  transitional backend; plain-TeX origin and source are implemented by the
  first-party engine and reported as unsupported by `texdef` without running
  the external tool. The transitional backend rejects ConTeXt targets
  completely. Plain `Query.Inspect` and `Query.EnvironmentEndpoints` results
  report origin and source as unsupported facts under `texdef`;
- the external PGF modes expose handler names and meanings, but do not provide
  structured PGF origin and source facts;
- environment endpoint lookup is typed as a begin/end pair, while optional
  origin and source facts depend on what the backend can establish;
- external listing and version modes are represented by typed catalog and
  metadata queries, without treating human-readable output as a stable
  serialization;
- exact opaque TeX options are unsupported when the external grammar cannot
  preserve them;
- ConTeXt targets are rejected with `InvalidRequestException` and no process is
  started; use the first-party engine backend for ConTeXt, without silent
  backend switching.

Unsupported is not silently replaced by a guessed answer. See the normative
[`texdef` parity ledger](docs/texdef-parity.md) for the capability-by-
capability contract and its clean-room boundary.

## Command-line interface

The `cartouche-cli` module provides the `cartouche` executable over the same
public API. It uses Cartouche's own semantic vocabulary and is script-first:
every inspection command supports stable plain-text and versioned JSON output.

Example commands:

```shell
cartouche meaning section --target latex
cartouche --output json inspect section
cartouche definitions --target latex --package amsmath --detail full
cartouche definitions --target latex --search section --search-mode literal
cartouche components --target latex --class article --package amsmath
cartouche --backend engine meaning --target context --engine luametatex \
  --module mymodule --environment-file myenv.tex section
cartouche --jobs 4 meaning section chapter part
cartouche cache status
cartouche request plan.json
cartouche capabilities --output json
cartouche repl
cartouche completion bash
```

### Defaults and targets

| Setting | Default | Notes |
|---|---|---|
| Backend | `texdef` | Select `--backend engine` for the first-party TeX-engine backend. |
| Target | `plain` | `--target latex` or `--target context` select other targets. |
| Engine | `pdf` | `lua` and `xe` are available for plain TeX and LaTeX; ConTeXt requires `--engine luametatex`. |
| Output | `text` | `--output json` emits versioned JSON payloads. |

ConTeXt requires `--backend engine --target context --engine luametatex` and
accepts `--module NAME`, `--environment-file FILE`, `--product FILE`, and
`--component FILE`.

### Concurrency and caching

- `--jobs N` enables bounded parallel inspections (default `1`) on the IO
  dispatcher; reports and diagnostics stay in request order.
- Persistent caching is enabled by default in a dedicated cache directory.
  Entries are invalidated by file stamps plus backend and schema markers,
  including resolved dependency, format, and source paths supplied by the
  backend; relative candidates are anchored to the invocation working directory
  and stored as absolute paths. Lookups are read-only, writes use the
  single-writer claim with graceful uncached fallback, and corrupt caches
  self-heal on write.
- The cache holds two collections:

| Collection | Contents |
|---|---|
| Inspection answers | Deterministic successful answers and deterministic `NOT_FOUND` failures |
| Probes | Positive executable resolution and version probes, `kpsewhich` lookups, complete ConTeXt source-lookup batches, and parsed source-definition indexes |

- Probe entries carry file stamps and relevant environment snapshots, revalidate
  cached paths before reuse, and never store negative outcomes; cache failures
  degrade to uncached execution.
- `cache status`, `cache clear`, and `cache prune` inspect and maintain both
  collections.
- Within one invocation, the CLI reuses one backend instance, memoizes
  executable/asset probes and Kpathsea lookups, and deduplicates exact duplicate
  query results while keeping distinct sessions and queries isolated. For the
  engine backend, cold probe-cache preparation and queued probe writes run in
  the background, are flushed before each operation returns, and have their
  background scope closed when the invocation ends; late stores are written
  synchronously instead of being dropped.

### Presentation

| Flag | Values | Default | Behavior |
|---|---|---|---|
| `--color` | `auto`, `always`, `never` | `auto` | Controls ANSI styling of interactive text; JSON is never styled. |
| `--progress` | `auto`, `always`, `never` | `auto` | Writes progress only to `stderr`; automatic progress follows interactive text mode. |
| `--animation` | `auto`, `always`, `never` | `auto` | Controls animated progress frames; non-animated progress is one static line on `stderr`. |
| `--unicode` | `auto`, `always`, `never` | `auto` | Selects Unicode glyphs or ASCII fallbacks from terminal encoding capability. |
| `--wrap` | `auto`, `always`, `never` | `auto` | Wraps long simple `meaning`, `value`, and `origin` results with hanging indentation; `always` also wraps piped text, `never` keeps one logical line, and JSON is never wrapped. |
| `--no-wrap-marker` | flag | off | Hides the `↵` or `...` continuation marker on display-wrapped simple results without disabling wrapping. |

`auto` policies degrade cleanly in pipes, redirected streams, and non-interactive
output. Interactive terminal text uses rounded key/value and source panels,
ruled definition tables, status glyphs, clickable paths, a braille spinner with
ASCII fallback, Unicode arrows, and continuation markers on wrapped simple
results. Paths prefer `/` and `\` break points and keep `file:line` together.
Interactive source excerpts add two lines before and three lines after the
defining line, mark the defining line with `▸` (`>` in ASCII mode), and show
`...` when surrounding lines are truncated; unavailable, mismatched, or
oversized files fall back to
the exact backend excerpt. This context is presentation-only and never changes
API excerpts, JSON, non-interactive text, or `definitions --detail full`.
Non-interactive text and JSON retain their stable forms.

`completion bash|zsh|fish` prints a shell completion script generated from the
CLI declarations.

### Commands

- `definitions` supports literal case-insensitive and explicit regular-expression
  name search.
- `components` reports declared, validated component selections without backend
  execution or path resolution.
- `repl` reads commands line by line from standard input and executes each
  through the existing command semantics. When both standard input and standard
  output are terminals it shows a banner and `cartouche> ` prompt, supports
  Unicode grapheme-aware in-memory arrow-key line editing and a bounded
  draft-preserving history (the last 100 non-empty submitted lines,
  consecutive duplicates suppressed, never persisted, with no completion),
  saves and restores native terminal input/output modes (including POSIX
  `termios` and Windows virtual-terminal modes, falling back to the plain line
  reader when raw mode is unavailable), supports `help`, `?`, and `help COMMAND`,
  and shortens error output; piped, redirected, or scripted sessions remain
  silent with the plain line-oriented behavior.
- `origin`, `source`, and `edit` work for plain TeX, LaTeX, and ConTeXt, with
  plain-TeX lookup requiring `--backend engine`; component metadata works for
  LaTeX and ConTeXt, with metadata kinds matched to the target; PGF commands
  remain LaTeX-only.
- Request documents, exit codes, output schemas, and every command and flag are
  specified in [`docs/cli.md`](docs/cli.md).

## Compile-tested examples

The [`cartouche-examples`](cartouche-examples) project contains compiled
versions of the target-scoped fluent, DSL, first-party engine, direct-session,
contexts, batch-report, process-runner, ConTeXt, and backend-SPI examples. It
is not published.

## License

This library is licensed under the
[New BSD License](https://opensource.org/licenses/BSD-3-Clause).
