# Cartouche design

This document is the normative design contract for Cartouche, a typed Kotlin
API for inspecting TeX control sequences. It provides one unified query API
with target-scoped fluent scopes, a target-scoped DSL, and one backend-neutral
SPI. Plain TeX, LaTeX, and ConTeXt are supported target modes, and all three
are source-capable for origin and source queries. The default backend is the
transitional `texdef` backend; the first-party TeX-engine backend is selected
explicitly and implements plain-TeX source discovery and ConTeXt support. The
query contract is:

```text
InspectionSession -> Query<*> -> QueryResult
```

```mermaid
flowchart LR
    Session[InspectionSession] --> Query["Query<*>"]
    Query --> Backend[InspectionBackend]
    Backend --> Result[QueryResult]
```

The API has target-parameterized domain types, target-specific immutable
fluent scopes (`PlainTeXInspectionScope`, `LaTeXInspectionScope`, and
`ContextInspectionScope`), one outer `CartoucheDslScope` with target-scoped
blocks, and one backend-neutral `InspectionBackend` SPI. The transitional
backend reports plain-TeX origin and source as unsupported and rejects
ConTeXt without silently switching backends.

The published library modules are:

| Module | Responsibility |
|---|---|
| `cartouche-api` | Public sessions, queries, results, scopes, and backend contracts |
| `cartouche-cache` | Optional inspection probe cache ports, in-memory/file/TreasureMap storage, and caching backend decorator |
| `cartouche-texdef` | Transitional `texdef` implementation and parser |
| `cartouche-engine` | First-party TeX-engine implementation and asset inventory |
| `cartouche` | User-facing façade and default backend selection |

The non-published `cartouche-cli` module provides the `cartouche` executable
documented in [`cli.md`](cli.md). The public result model contains no
backend-specific types.

## Goals

1. Hide backend command-line details behind a typed Kotlin API.
2. Use one query and result vocabulary for the fluent and DSL façades.
3. Keep platform-independent decisions in `commonMain`.
4. Make the process boundary injectable so automated tests use mock output
   and never depend on a TeX installation.
5. Preserve useful distinctions among meanings, values, origins, sources,
   unsupported facts, and actual failures.
6. Represent partial inspection results without discarding facts that were
   obtained successfully.
7. Keep backend capabilities explicit and machine-readable.
8. Fit the Island of TeX's existing build, quality, documentation, and
   publishing conventions.

## Non-goals

1. Reimplementing TeX expansion tracing. The backend reports a control
   sequence's meaning and, for supported scalar values, its current value.
2. Parsing arbitrary TeX. Cartouche asks focused questions and parses the
   focused answer.
3. Editing source files. Source editing is intentionally not exposed.
4. Treating TeX package options as a closed vocabulary. They remain ordered,
   format-specific strings at the API boundary.
5. Shipping a platform-specific process implementation. Rhea owns that layer.
6. Providing compatibility adapters for earlier public APIs. Consumers use the
   current API directly.

## Public API

### Official capitalization

Cartouche's official product names are **TeX**, **LaTeX**, and **PGF**. The
public identifiers preserve that convention: `TeXTarget`, `TeXFormat`,
`TeXEngine`, `forPlainTeX`, `forLaTeX`, `plainTeX`, `latex`, `pgfKey`,
`PGFKeyMode`, and `Query.PGFKey`. The DSL method `pgfKey` deliberately uses
a lowercase `p` followed by uppercase `GF`.

### Inspection session

`InspectionSession` is the complete, immutable description of one
inspection:

```kotlin
public data class InspectionSession(
    public val target: TeXTarget,
    public val documentClass: DocumentClass? = null,
    public val dependencies: List<TeXDependency<*>> = emptyList(),
    public val contexts: List<InspectionContext<*>> = emptyList(),
    public val texOptions: List<String> = emptyList(),
    public val temporaryDirectory: String? = null,
)
```

The session owns all configuration that affects a query. It is passed to the
backend unchanged. Validation rejects impossible combinations before
execution, including a plain session with a document class or package, a
LaTeX session with a plain input, and a plain or ConTeXt session with a
LaTeX-only context. A ConTeXt session rejects document classes, LaTeX
packages, and plain inputs, while ConTeXt dependencies are rejected on plain
and LaTeX sessions. Contexts and queries incompatible with the selected target
are rejected before backend execution.

### Target-scoped fluent scopes

Plain TeX, LaTeX, and ConTeXt expose target-specific immutable scopes over a
shared target-parameterized contract:

```kotlin
public interface InspectionScope<T : TeXTarget> {
    public val session: InspectionSession
    public val target: T

    public fun withDependency(dependency: TeXDependency<T>): InspectionScope<T>

    public fun withContext(context: InspectionContext<T>): InspectionScope<T>

    public fun withTexOption(option: String): InspectionScope<T>

    public fun withTexOptions(options: Iterable<String>): InspectionScope<T>

    public fun withTemporaryDirectory(directory: String): InspectionScope<T>

    public fun execute(query: Query<T>): QueryResult

    public fun executeAll(queries: Iterable<Query<T>>): QueryReport
}

public interface PlainTeXInspectionScope : InspectionScope<TeXTarget.Plain> {
    override val target: TeXTarget.Plain
    // covariant with* return types
}

public interface LaTeXInspectionScope : InspectionScope<TeXTarget.LaTeX> {
    override val target: TeXTarget.LaTeX
    public fun withClass(documentClass: DocumentClass): LaTeXInspectionScope
    // covariant with* return types
}

public interface ContextInspectionScope : InspectionScope<TeXTarget.Context> {
    override val target: TeXTarget.Context
    // covariant with* return types
}
```

Target-incompatible configuration and queries are rejected by the compiler.
`withClass` exists only on `LaTeXInspectionScope`, and `Query<in T>`,
`InspectionContext<in T>`, and `TeXDependency<in T>` encode their target
requirements with contravariance: common values use `TeXTarget`, origin and
source queries use `TeXTarget.SourceCapable`, LaTeX-only values use
`TeXTarget.LaTeX`, and ConTeXt dependencies use `TeXTarget.Context`.

Every configuration method returns a new scope and leaves the original
unchanged. `InspectionSession` remains runtime-validated for direct backend
and SPI callers. The façade validates every query before execution; a batch
is validated completely before its first backend call.

The façade entry points are:

```kotlin
public fun forPlainTeX(
    engine: TeXEngine = TeXEngine.PDF,
): PlainTeXInspectionScope

public fun forLaTeX(
    engine: TeXEngine = TeXEngine.PDF,
    development: Boolean = false,
): LaTeXInspectionScope

public fun forConTeXt(
    engine: TeXEngine = TeXEngine.LUAMETATEX,
): ContextInspectionScope
```

### Targets, formats, and engines

The target model is:

```kotlin
public enum class TeXFormat {
    PLAIN,
    LATEX,
    CONTEXT,
}

public enum class TeXEngine {
    PDF,
    LUA,
    XE,
    LUAMETATEX,
}

public sealed interface TeXTarget {
    public val format: TeXFormat
    public val engine: TeXEngine

    public sealed interface SourceCapable : TeXTarget

    public data class Plain(
        override val engine: TeXEngine = TeXEngine.PDF,
    ) : SourceCapable

    public data class LaTeX(
        override val engine: TeXEngine = TeXEngine.PDF,
        public val development: Boolean = false,
    ) : SourceCapable

    public data class Context(
        override val engine: TeXEngine = TeXEngine.LUAMETATEX,
    ) : SourceCapable
}
```

The hierarchy keeps impossible combinations out of the public API: each
format has an engine, while only LaTeX exposes a development-format flag.
`TeXTarget.Context` accepts only `TeXEngine.LUAMETATEX`; plain and LaTeX
targets reject `LUAMETATEX`. The engine mapping is explicit:

| `TeXEngine` | Plain TeX executable | LaTeX executable | ConTeXt executable |
|---|---|---|---|
| `PDF` | `pdftex` | `pdflatex` | — |
| `LUA` | `luatex` | `lualatex` / `dvilualatex` format variant | — |
| `XE` | `xetex` | `xelatex` | — |
| `LUAMETATEX` | — | — | `context` |

Plain TeX, LaTeX, and ConTeXt are supported target modes. `TeXTarget` exposes
the public `SourceCapable` marker, implemented by `Plain`, `LaTeX`, and
`Context`. `Query.Origin` and `Query.Source` require a source-capable target.
The first-party engine backend resolves plain-TeX definitions from preloaded
plain-format sources (`plain.tex` plus the optional engine format source),
selected `--input` files, recorder/load-order sources, and caller context code
in the generated inspection document, with strict textual provenance.
Primitives and generated definitions without a locatable declaration return
`NOT_FOUND`; missing required format sources remain `MISSING_ASSET`. The
transitional `texdef` backend reports plain-TeX origin and source as
unsupported and continues to support them only for LaTeX. ConTeXt supports
origin and source inspection in addition to the common queries and
ConTeXt-scoped component metadata; LaTeX-only PGF-key and LaTeX-only metadata
kinds are rejected before backend execution. ConTeXt source discovery covers
selected modules, environment files, products, and components, caller-provided
context code, dynamically loaded source files reported by LMTX in load order,
and preloaded base-format definitions whose exact declaration can be located in
the loaded format sources. Preloaded resolution reads the
format build log from the running LMTX format, follows its open-source load
order, and resolves relative format source names through Kpathsea. It is a
strict fallback after selected, dynamic, and caller-context sources. Direct
origin or source queries for primitives and generated commands whose
declaration cannot be located remain `NOT_FOUND`, and composite results keep
useful meaning and value facts alongside those fact failures. The system-`TEXMF`
live test covers dynamically loaded system source files, and the preloaded live
tests cover representative literal, allocator, and generated declarations.

### Queries

`Query<in T : TeXTarget>` is the sealed request type. Each subtype has a stable
`QueryKind`, a target requirement `T`, a `requiresLaTeX` property, and a
diagnostic `kindName`. Common queries require `TeXTarget`; origin and source
queries require `TeXTarget.SourceCapable`; LaTeX-only queries require
`TeXTarget.LaTeX`.

| Query | `QueryKind` | Requirement | `requiresLaTeX` | Purpose |
|---|---|---|---:|---|
| `Query.Inspect` | `INSPECT` | `Query<TeXTarget>` | `false` | Request all applicable facts about a control sequence |
| `Query.Meaning` | `MEANING` | `Query<TeXTarget>` | `false` | Request a control sequence's meaning |
| `Query.Value` | `VALUE` | `Query<TeXTarget>` | `false` | Request a control sequence's value |
| `Query.Origin` | `ORIGIN` | `Query<TeXTarget.SourceCapable>` | `false` | Request the first definition's file |
| `Query.Source` | `SOURCE` | `Query<TeXTarget.SourceCapable>` | `false` | Request the defining source excerpt |
| `Query.EnvironmentEndpoints` | `ENVIRONMENT_ENDPOINTS` | `Query<TeXTarget>` | `false` | Request an environment's begin and end endpoints |
| `Query.PGFKey` | `PGF_KEY` | `Query<TeXTarget.LaTeX>` | `true` | Request the handler implementing a PGF key path |
| `Query.DefinitionCatalog` | `DEFINITION_CATALOG` | `Query<TeXTarget>` | `false` | Request a catalog of definitions |
| `Query.ComponentMetadata` | `COMPONENT_METADATA` | `Query<TeXTarget>` | `false` | Request package, document-class, product, or component metadata |

`requiresLaTeX` remains runtime metadata for the backend SPI and direct session
validation. PGF-key queries require a LaTeX target; target-scoped scopes and
session validation reject them for plain TeX and ConTeXt before a backend is
called. Component-metadata queries are accepted by LaTeX scopes for
`PACKAGE`/`CLASS` and by ConTeXt scopes for `PRODUCT`/`COMPONENT`; plain TeX
rejects them, and session validation rejects a mismatched kind before a backend
is called. Origin and source queries require a source-capable target; plain
TeX, LaTeX, and ConTeXt scopes and sessions all accept origin and source
queries.

#### Control-sequence queries

```kotlin
public data class Inspect(
    public val controlSequence: ControlSequence,
) : Query<TeXTarget>

public data class Meaning(
    public val controlSequence: ControlSequence,
) : Query<TeXTarget>

public data class Value(
    public val controlSequence: ControlSequence,
) : Query<TeXTarget>

public data class Origin(
    public val controlSequence: ControlSequence,
) : Query<TeXTarget.SourceCapable>

public data class Source(
    public val controlSequence: ControlSequence,
) : Query<TeXTarget.SourceCapable>
```

`ControlSequence` canonicalizes one leading backslash, so `section` and
`\section` are equal. It rejects blank names, whitespace, control characters,
embedded backslashes, and the multi-character `#` and `^` prefixes reserved
as query modifiers. Single-character control symbols remain valid.

#### Environment endpoints

```kotlin
public data class EnvironmentEndpoints(
    public val environmentName: String,
) : Query<TeXTarget>
```

The result contains separate begin and end endpoint objects. Each endpoint
has its control sequence and independently typed meaning, origin, and source
facts. Environment-endpoint lookup is distinct from
`InspectionContext.Environment`, which places a probe inside an environment.
For ConTeXt targets, the endpoints are `\start<name>` and `\stop<name>`; origin
and source facts use the same ConTeXt source discovery as direct origin and
source queries, including preloaded base-format definitions when an exact
declaration is locatable.

#### PGF keys

```kotlin
public enum class PGFKeyMode {
    COMMON,
    EXACT,
}

public data class PGFKey(
    public val path: String,
    public val mode: PGFKeyMode = PGFKeyMode.COMMON,
) : Query<TeXTarget.LaTeX>
```

`COMMON` applies PGF's conventional common-handler prefix. `EXACT` treats the
path as the complete handler suffix after PGF's `pgfk@` prefix. The result
contains the resolved handler and typed meaning, origin, and source facts.
The transitional backend does not pretend that external PGF modes provide
structured origin and source facts.

The first-party engine loads the `pgfkeys` machinery. An explicit session
dependency on `pgfkeys` keeps its options and caller order and is not
duplicated; otherwise the engine adds the machinery to its internal session.
A dependency named `pgf` remains an ordinary caller dependency.

#### Definition catalogs

```kotlin
public enum class DefinitionCatalogScope {
    SELECTED_COMPONENTS,
    SESSION,
}

public enum class DefinitionVisibility {
    USER_LEVEL,
    COMPLETE,
}

public enum class DefinitionCatalogDetail {
    NAMES,
    MEANINGS,
    FULL,
}

public data class DefinitionCatalog(
    public val scope: DefinitionCatalogScope = DefinitionCatalogScope.SELECTED_COMPONENTS,
    public val visibility: DefinitionVisibility = DefinitionVisibility.USER_LEVEL,
    public val detail: DefinitionCatalogDetail = DefinitionCatalogDetail.MEANINGS,
    public val ignoredCommands: Set<ControlSequence> = emptySet(),
    public val ignoredPatterns: List<String> = emptyList(),
) : Query<TeXTarget>
```

The three axes are independent:

- `SELECTED_COMPONENTS` restricts definitions to the selected class and
  packages; `SESSION` collects definitions observed throughout the session;
- `USER_LEVEL` excludes every name containing `@`; `COMPLETE` includes every
  discovered name;
- `NAMES` returns names only, `MEANINGS` adds meanings, and `FULL` adds source
  excerpts when available.

For example, `SESSION`, `COMPLETE`, and `NAMES` is a valid combination. A
scope is never implied by a visibility or detail setting. Ignore commands and
ignore patterns are separate filters.

For the first-party engine, `SELECTED_COMPONENTS` means the selected LaTeX
class and packages, the selected plain-TeX inputs, or the selected ConTeXt
modules, environment files, products, and components. `SESSION` additionally
covers loaded recorder inputs, dynamically loaded ConTeXt source files, and
definitions introduced by caller-provided context code. The generated protocol
helpers are excluded from the latter scope.

#### Component metadata

```kotlin
public enum class ComponentKind {
    PACKAGE,
    CLASS,
    PRODUCT,
    COMPONENT,
}

public data class ComponentMetadata(
    public val name: String,
    public val componentKind: ComponentKind,
) : Query<TeXTarget>
```

The result carries optional version, date, description, and file facts. A
backend leaves a field absent when it cannot establish it. A valid component
declaration without optional information is successful. For LaTeX
`PACKAGE`/`CLASS`, the first-party engine uses the positional declaration
grammar: optional date, optional version, then description. For ConTeXt
`PRODUCT`/`COMPONENT`, the declaring file must contain `\startproduct` or
`\startcomponent` for the requested name in either bracketed or
space-delimited form; declaration matching masks comments and supports other
content around the declaration, while the optional version, date, and
description fields remain absent. A missing file is `NOT_FOUND`; a present
file without a matching declaration is `MALFORMED_OUTPUT`.

### Results and partial facts

`QueryResult` is the closed answer hierarchy. Simple queries have a direct
result type. Composite queries carry independent `FactResult` values:

```kotlin
public sealed interface FactResult<out T> {
    public data class Success<out T>(
        public val value: T,
    ) : FactResult<T>

    public data class Unsupported(
        public val message: String,
    ) : FactResult<Nothing>

    public data class NotApplicable(
        public val message: String,
    ) : FactResult<Nothing>

    public data class Failure(
        public val diagnostic: InspectionDiagnostic,
    ) : FactResult<Nothing>
}
```

`QueryResult.Inspect` has this shape:

```kotlin
public data class Inspect(
    override val query: Query.Inspect,
    public val meaning: FactResult<String>,
    public val value: FactResult<String>,
    public val origin: FactResult<DefinitionOrigin>,
    public val source: FactResult<SourceExcerpt>,
) : QueryResult
```

The property order is normative: meaning, value, origin, source. `inspect`
requests all applicable facts in that order. A backend returns every fact it
can establish, marks a capability it deliberately does not provide as
unsupported, and marks a fact that does not apply to the inspected definition
as not applicable. For example, a defined control sequence without a value
produces `FactResult.NotApplicable` for the inspect value fact, while a direct
`Query.Value` for the same sequence remains a `NOT_FOUND` failure. An actual
failure in one fact does not erase the other facts.

`Unsupported`, `NotApplicable`, and `Failure` are deliberately different:

- `FactResult.Unsupported` means the selected backend deliberately does not
  provide that capability;
- `FactResult.NotApplicable` means the fact does not apply to the inspected
  definition;
- `FactResult.Failure` means the backend tried to obtain the fact and failed.

Only `FactResult.Failure` contributes to `hasFailure`. This applies to the
composite result, environment endpoints, and PGF key results. For plain-TeX
targets, the first-party engine implements origin and source discovery; the
transitional `texdef` backend reports direct origin and source queries as
`UNSUPPORTED` without running the external tool and reports origin and source
facts as `FactResult.Unsupported` inside `Query.Inspect` and
`Query.EnvironmentEndpoints`. For ConTeXt targets, origin and source facts are
obtained from the available ConTeXt source files; when a definition is not
present there, the fact is a `FactResult.Failure` with `NOT_FOUND` while other
facts remain available.

A source excerpt can carry an optional location:

```kotlin
public data class SourceLocation(
    public val file: String,
    public val line: Int,
)

public data class SourceExcerpt(
    public val text: String,
    public val location: SourceLocation? = null,
)
```

The optional location permits a source answer without a recoverable file and
line. It does not make an unavailable source excerpt look successful. For
ConTeXt caller context code, a recovered location refers to the temporary
generated inspection document that contained that code.

### Query reports

```kotlin
public data class QueryReport(
    public val session: InspectionSession,
    public val results: List<QueryResult>,
) {
    public val failures: List<QueryResult.Failure>
    public val diagnostics: List<InspectionDiagnostic>
    public val hasFailure: Boolean
}
```

`results` contains one result per query in query order. `failures` contains
only top-level `QueryResult.Failure` values. `diagnostics` includes those
top-level diagnostics and diagnostics nested in composite results.
`hasFailure` is true when any result contains an actual failure. An
unsupported composite fact does not make it true. A whole query that the
backend cannot represent is a top-level `QueryResult.Failure` with an
`UNSUPPORTED` diagnostic and therefore does make it true.

### Unified DSL

The outer receiver selects exactly one target:

```kotlin
public interface CartoucheDslScope {
    public fun plainTeX(
        engine: TeXEngine = TeXEngine.PDF,
        block: PlainTeXScope.() -> Unit,
    )
    public fun latex(
        engine: TeXEngine = TeXEngine.PDF,
        development: Boolean = false,
        block: LaTeXScope.() -> Unit,
    )
    public fun context(
        engine: TeXEngine = TeXEngine.LUAMETATEX,
        block: ContextScope.() -> Unit,
    )
}
```

`PlainTeXScope` exposes only plain-TeX configuration and target-independent
operations: `input`, `environment`, `before`, `after`, `otherCode`,
`texOption`, `temporaryDirectory`, and the plain-valid query helpers `inspect`,
`meaning`, `value`, `origin`, `source`, `environmentEndpoints`, and
`definitions`.

`LaTeXScope` exposes `documentClass`, `usePackage`, the common context helpers
`environment`, `before`, `after`, and `otherCode`, the LaTeX-only contexts
`preamble` and `beforeClass`, `texOption`, `temporaryDirectory`, and query
helpers `inspect`, `meaning`, `value`, `origin`, `source`,
`environmentEndpoints`, `pgfKey`, `definitions`, and `componentMetadata`.

`ContextScope` exposes `module`, `environmentFile`, `product`, `component`,
`environment`, `before`, `after`, `otherCode`, `texOption`,
`temporaryDirectory`, and the query helpers `inspect`, `meaning`, `value`,
`origin`, `source`, `environmentEndpoints`, `definitions`, and
`componentMetadata`.

There is no flat generic `query(Query)` method that can bypass target safety.
A LaTeX-only operation is not callable through the plain or ConTeXt receiver.
Origin and source are available through all three target receivers: plain TeX,
LaTeX, and ConTeXt.
The block collects the target, configuration, and queries first. Exactly one
target is required, and the queries run after the outer block returns.

```kotlin
val report =
    cartouche {
        latex(engine = TeXEngine.LUA) {
            documentClass("article", "11pt")
            usePackage("amsmath")
            inspect("section")
            meaning("textwidth")
        }
    }
```

The target-scoped fluent scopes and DSL build the same `InspectionSession`
and query list. A conformance test proves that equivalent fluent and DSL
configurations produce equivalent backend calls.

### Dependencies and contexts

`TeXDependency<in T>` has six concrete forms:

- `InputDependency` implements `TeXDependency<TeXTarget.Plain>` and identifies
  a plain-TeX input file;
- `PackageDependency` implements `TeXDependency<TeXTarget.LaTeX>` and carries
  a package name and ordered options;
- `ModuleDependency` implements `TeXDependency<TeXTarget.Context>` and
  identifies a ConTeXt module loaded with `\usemodule`;
- `EnvironmentFileDependency` implements `TeXDependency<TeXTarget.Context>` and
  identifies a ConTeXt environment file loaded with `\environment`;
- `ProductDependency` implements `TeXDependency<TeXTarget.Context>` and
  identifies a ConTeXt product file loaded with `\product`;
- `ComponentDependency` implements `TeXDependency<TeXTarget.Context>` and
  identifies a ConTeXt component file loaded with `\component`.

`DocumentClass` carries a class name and ordered options. Names, options,
file names, and TeX source are validated when the domain value is created.

`InspectionContext<in T>` is unified across targets while encoding target
requirements:

```kotlin
public sealed interface InspectionContext<in T : TeXTarget> {
    public data class Environment(public val name: String) : InspectionContext<TeXTarget>
    public data class Before(public val code: String) : InspectionContext<TeXTarget>
    public data class After(public val code: String) : InspectionContext<TeXTarget>
    public data class OtherCode(public val code: String) : InspectionContext<TeXTarget>
    public data object Preamble : InspectionContext<TeXTarget.LaTeX>
    public data object BeforeClass : InspectionContext<TeXTarget.LaTeX>
}
```

Environment, before, and after contexts are composed around the probe in
caller order. Post-probe actions are emitted in reverse order to match the
external tool's documented composition. `OtherCode` remains in the preamble.
For ConTeXt, `OtherCode` is placed before `\starttext`, environment contexts
become `\start<name>` and `\stop<name>` control sequences, and module,
environment-file, product, and component dependencies are emitted in caller
order before the other code. `Preamble` and `BeforeClass` have fixed LaTeX placements and are rejected
for plain-TeX and ConTeXt sessions. With `BeforeClass`, the first-party engine
requires all caller package dependencies in caller order before the probe and
before `\documentclass`; packages used this way must tolerate pre-class
loading.

### TeX options and temporary directory

`InspectionSession.texOptions` is a list of opaque argv elements. Each list
element is exactly one argument. Cartouche performs no shell processing and
no whitespace splitting. This makes a string such as `job name=with space`
one argument rather than several words.

The first-party engine preserves the list exactly. The transitional backend
reports unsupported when the external grammar cannot preserve that exact
ordered sequence. It never silently splits, joins, or rewrites the values.

`temporaryDirectory` selects the directory for generated inspection files.
It is separate from the engine's working directory and is not an alias for a
command-line temporary-directory option. The first-party engine writes the
generated document there while TeX continues to run in the configured working
directory.

Caller arguments remain exact and ordered. If a caller supplies a job-name or
output-directory option, the first-party engine preserves that argument and
uses the effective last values to locate and clean the recorder and other
TeX-generated files.

## Backend architecture

### Backend SPI

```kotlin
public interface InspectionBackend {
    public val name: String

    public fun execute(
        session: InspectionSession,
        query: Query<*>,
    ): QueryResult

    public fun version(): String

    public fun isAvailable(): Boolean

    public fun capabilities(): BackendCapabilities
}
```

A backend translates one public session and one public query into its
mechanism. It returns backend-neutral facts and diagnostics. The façade owns
session construction and pre-execution validation; the backend owns the
inspection mechanism.

`BackendCapabilities` reports the backend name and version, availability,
supported formats, engines, query kinds, and optional features. Optional
features include session catalogs, exact TeX options, a separate temporary
directory, and shell escape. Origin and source are core query capabilities for
source-capable targets, not optional backend features.

The façade exposes the selected backend's status through `backendVersion`,
`isAvailable`, and `capabilities`. For the first-party engine backend,
`backendVersion` is the first reachable configured TeX engine version rather
than a standalone engine release or the selected session engine. Backend
selection remains:

```kotlin
Cartouche.withBackend(backend)
cartoucheWithBackend(backend) { ... }
```

There are no compatibility adapters for earlier public APIs.

### Default transitional backend

`Cartouche()` and `cartouche { ... }` select the transitional `texdef`
backend. It uses the public process port and translates the public session and
query to the external command's grammar.

The external command remains the authority. If a requested fact or option
cannot be represented by that grammar, the backend reports unsupported rather
than guessing. The most important backend boundaries are:

- external origin and source modes are LaTeX-only; direct plain origin and
  source queries are reported as unsupported without running the external tool,
  and plain inspect or environment-endpoint results report those facts as
  unsupported. The transitional backend rejects ConTeXt targets completely;
- external PGF modes provide handler lookup, not the structured origin and
  source contract;
- external environment endpoint lookup provides endpoint meanings, not a
  guaranteed structured origin/source pair;
- external listing output is parsed into the typed catalog only to the extent
  that the output establishes the facts;
- exact opaque TeX options are unsupported if the external grammar cannot
  preserve them;
- ConTeXt targets are rejected with `InvalidRequestException` and no process
  is started. Callers select the first-party engine backend explicitly; the
  transitional backend never switches backends silently.

### Optional cache face

The separately published `cartouche-cache` module provides a backend-neutral
cache without changing the query or result model:

```kotlin
public data class InspectionCacheKey(
    public val backend: String,
    public val session: InspectionSession,
    public val query: Query<*>,
)

public interface InspectionCache {
    public fun get(key: InspectionCacheKey): QueryResult?
    public fun put(key: InspectionCacheKey, result: QueryResult)
    public fun contains(controlSequence: ControlSequence): Boolean
    public fun invalidate(controlSequence: ControlSequence): Int
    public fun invalidateAll()
    public val size: Int
}

public class CachedInspectionBackend(
    delegate: InspectionBackend,
    cache: InspectionCache,
) : InspectionBackend

public class InMemoryInspectionCache(
    timeToLive: Duration = DEFAULT_TIME_TO_LIVE,
    maxBytes: Long = DEFAULT_MAX_BYTES,
    timeSource: TimeSource = TimeSource.Monotonic,
) : InspectionCache

public class FileInspectionCache(
    directory: String,
    timeToLive: Duration = DEFAULT_FILE_TIME_TO_LIVE,
    maxBytes: Long = DEFAULT_MAX_BYTES,
) : InspectionCache

public class TreasureMapInspectionCache(
    directory: String,
) : InspectionCache
```

Cache keys encode the backend identity, complete session, and exact query
deterministically. `CachedInspectionBackend` validates the query before
consulting the cache, caches successful answers and deterministic `NOT_FOUND`
failures, and leaves process exceptions and compile, tool, missing-asset, and
malformed failures uncached. Any cache exception degrades to a miss or skipped
write.

`InMemoryInspectionCache` uses a concurrent table with TTL and byte-budget
eviction. `FileInspectionCache` stores one checksummed entry per key in the
caller-named directory; entries carry the full encoded key to detect hash
collisions, are written through temporary files and atomic moves, expire by
TTL, and are evicted down to a low-water mark when over budget. Corrupt or
unreadable files are misses. `invalidate(controlSequence)` drops matching
control-sequence and environment-endpoint entries; `invalidateAll()` clears
the cache. Okio and CacheMap are implementation details and do not appear in
public signatures.

`TreasureMapInspectionCache` adds a persistent, stamp-validated store without
changing the existing cache APIs. Entries are kept in a TreasureMap database
and carry the full encoded key, control-sequence names, cache schema marker,
backend version marker, and observed file stamps for session dependencies and
recovered source/origin files. Reads open the database read-only and treat
missing, stale, corrupt, or marker-mismatched entries as misses; writes claim
the single-writer lock, heal a corrupt directory once, and otherwise skip the
write so inspections continue uncached. Entries are invalidated by file stamps
plus backend and schema markers.

Backends may implement the optional `InspectionBackend.resolvedStampPaths`
method to supply resolved host paths for cache stamping; its default returns
no extra paths. The first-party engine backend reports the dependency, format,
and source paths already resolved by its asset inventory without launching
extra processes. The transitional `texdef` backend performs one best-effort
batched `kpsewhich` resolution of named dependency candidates and falls back
safely when it is unavailable. The cache combines those resolved paths with
best-effort relative candidates and recovered result paths, anchoring relative
candidates to the writing invocation's working directory and storing normalized
absolute stamp paths so later validation does not depend on the reading
process's working directory. `CachedInspectionBackend` supplies its delegate's
version marker to the TreasureMap cache, and the CLI exposes store counts, byte
size, clearing, and stale-entry pruning without adding cache-specific
inspection flags.

The first-party engine additionally accepts an optional persistent probe cache
for positive host probes and asset-resolution facts:

```kotlin
public interface EngineProbeCache {
    public fun load(key: String, environment: Map<String, String>): String?
    public fun store(
        key: String,
        value: String,
        files: List<String>,
        environment: Map<String, String>,
    )
}

public class TreasureMapProbeCache(
    directory: String,
) : EngineProbeCache {
    public fun prepare(): Boolean
}
```

`TreasureMapProbeCache` stores entries in the `probes` collection of the same
TreasureMap directory used for inspections, with schema marker
`cartouche-engine-probe/1`. Keys are deterministic, length-prefixed probe keys
for consolidated executable resolution-and-version probes, individual Kpathsea
lookups, complete ConTeXt source-lookup batches, and parsed source-definition
indexes. Values are positive facts only; a blank or negative result is never
stored. Entries record observed file stamps for executables, tools, resolved
paths, and indexed sources plus a snapshot of the allowlisted
environment variables relevant to host and Kpathsea lookups. Reads are
read-only and treat missing, stale, corrupt, misaddressed, or environment-
mismatched entries as misses; cached paths are revalidated for executability,
tool identity, and readability before use. Writes claim the single-writer lock,
heal a corrupt directory once, and otherwise skip the write. `prepare()` opens
the database read-write once to create it when absent or verify it when
present, writes no probe entry, never clears, prunes, deletes, or self-heals
the path, and returns `false` on locked, corrupt, or I/O failure. Persisted
source-definition indexes are bounded to 256 KiB of encoded probe values;
malformed, out-of-range, or oversized values are ignored, rebuilt by scanning
the source, and oversized results are not persisted. There is no time-based
expiry, and probes and inspection answers remain separate collections under
one shared root.

### First-party TeX-engine backend

`TeXEngineBackend` is an opt-in implementation of the SPI. It invokes pdfTeX,
LuaTeX, XeTeX, or ConTeXt through LuaMetaTeX and injects its process boundary:

```kotlin
public class TeXEngineBackend(
    runner: ProcessRunner,
    executables: TeXEngineExecutables,
    workingDirectory: String?,
    timeout: Duration?,
) : InspectionBackend
```

The backend inventories every required host and TeX asset before it starts an
engine. A missing asset is returned as a `QueryResult.Failure` with
`InspectionFailureKind.MISSING_ASSET`. A command that cannot be launched
raises `ProcessUnavailableException`, a subtype of `ProcessException`; other
process-boundary failures remain a plain `ProcessException`.

The backend adds no dependency beyond the API module and the Kotlin standard
library. The caller supplies the process runner. Constructor forms also accept
an optional `EngineProbeCache` for positive host probe and asset-resolution
facts; without it, the backend resolves probes without cross-invocation
persistence.

### Structured lifecycle events

`InspectionEventSink` receives narrow, typed `InspectionEvent` values for
process lifecycle, asset resolution, protocol parsing, and cleanup outcomes.
The engine and transitional `texdef` backends accept an explicitly injected
sink, while their existing constructor forms use a no-op default.

Events follow backend-operation order. Their payloads identify only the event
category and outcome; they never include raw command lines, arguments, paths,
or TeX output. The event API introduces no third-party logging dependency.

### Process boundary

Cartouche needs the exit code and stream attribution. Its public process port
is:

```kotlin
public data class ProcessCommand(
    public val arguments: List<String>,
    public val executable: String? = null,
    public val standardInput: String? = null,
    public val workingDirectory: String? = null,
    public val timeout: Duration? = null,
)

public data class ProcessResult(
    public val exitCode: Int,
    public val standardOutput: String,
    public val standardError: String,
)

public fun interface ProcessRunner {
    public fun run(command: ProcessCommand): ProcessResult
}
```

Arguments are separate from the executable. No shell is involved. The
default implementation delegates to Rhea, closes the child's standard input,
and preserves attributed output. The first-party engine uses the same port
for `kpsewhich`, version probes, and the selected TeX engine.

`ProcessUnavailableException` is the `ProcessException` subtype for launch
refusal. Other process-boundary failures, including timeout, interruption,
destruction, and host-side capture failures, remain plain `ProcessException`
values.

The engine never sends the inspection document over stdin. It writes a host
file and passes the file by name. A per-run nonce and a versioned frame
protocol prevent ordinary TeX output from being accepted as an answer.

## Transitional `texdef` contract

The public manual facts used by Cartouche are:

| Capability | `texdef` option | Notes |
|---|---|---|
| Select format/engine | `--tex=FORMAT` | Plain TeX and LaTeX engine variants; ConTeXt targets are rejected |
| Select document class | `--class=[OPTIONS]{NAME}` | LaTeX only; `article` is the default |
| Load dependencies | `--package=[OPTIONS]{NAME}` | Repeated |
| Inspect a control sequence | command name argument | Returns its TeX meaning |
| Inspect a value | `--value` | Returns the sequence's current value |
| Find the defining file | `--find`, `--Find` | LaTeX only |
| Show original source | `--source` | LaTeX only |
| Change inspection context | `--preamble`, `--beforeclass`, `--environment`, `--before`, `--after`, `--otherdefs` | Order matters |
| Inspect environments | `--Environment` | Also asks for the matching end command |
| Inspect PGF keys | `--pgf-keys`, `--pgf-Keys` | Adds `pgfkeys` as a dependency |
| List definitions | `--list`, `--list-all`, `--list-def`, `--list-def-all` | User/all and names/meanings modes |
| Exclude listed definitions | `--ignore-cmds`, `--ignore-regex` | Exact commands and patterns |
| Report component versions | `--version` with a package or class | Component-scoped version |
| Pass engine options | `--texoptions` | External option grammar, not opaque argv |

Constraints that shape the adapter are:

1. The output is human-readable, not a machine format. Cartouche isolates
   parsing behind an internal parser and pins expectations with fixtures.
2. Compile failures do not necessarily set a non-zero exit status. Exit
   status alone cannot decide success.
3. Definitions and values are on standard output; compile diagnostics are on
   standard error. The process port preserves that attribution.
4. Origin and source inspection are LaTeX-only in the external grammar.
5. Two documented list spellings are broken in 1.10. The help advertises
   `--list-defs` and `--list-defs-all`, while the option parser accepts
   `--list-def` and `--list-def-all`.
6. Another documented spelling is broken in 1.10. The help advertises
   `--othercode`, while the option parser accepts `--otherdefs`.
7. Origin markers have trailing punctuation. The parser removes the closing
   quote and final period without changing the path itself.
8. A missing value can be reported on standard error even when the process
   exits successfully.
9. The executable name is not used as target selection. Cartouche always
   invokes `texdef` and makes the target explicit with `--tex`.
10. Definitions can be long and multi-line.
11. Option-like command names need an end-of-options marker. Cartouche emits
    `--` before the positional command name.
12. One request can produce several answer blocks. The parser selects one
    complete block rather than concatenating retry blocks.
13. ConTeXt is not supported by the transitional backend. A ConTeXt request is
    rejected before any command is constructed or started; callers use the
    first-party engine backend instead.
14. A headerless source answer that only repeats a control sequence's meaning
    is not treated as a source excerpt; it is reported as `NOT_FOUND`.

### Clean-room boundary

The transitional adapter and the first-party engine are clean-room relative
to the GPL-licensed external implementation. Cartouche uses the public help,
public documentation, and bounded black-box observations. It does not inspect,
reuse, or closely reproduce that implementation.

The normative capability-by-capability comparison is
[`texdef-parity.md`](texdef-parity.md). The ledger is normative for the public
query contract and explicitly records the transitional backend's unsupported
boundaries.

## First-party engine protocol and assets

The engine does not parse human-oriented TeX output. Each run creates a
random nonce and a versioned marker prefix:

```text
@@CARTOUCHE-PROTOCOL/1:<nonce>:
```

Every answer consists of one begin, payload, and end frame. The document also
emits one completion frame. The parser requires expected frames in order and
rejects missing, repeated, continued, or unknown frames. Protocol frames are
accepted only from standard output; standard error remains a diagnostic
channel.

Meaning and source-location requests use `\meaning`; an undefined control
sequence has the successful meaning `undefined`. A direct value request uses
one combined document that emits the meaning frame, runs a TeX-side guard for
the supported internal shapes, and emits the `\the` value frame only when the
guard confirms that expansion is safe. If the host classifier accepts a
meaning that the guard did not confirm, a focused value document remains as a
fallback. A completed protocol with no answer is `NOT_FOUND`; a broken
protocol is `MALFORMED_OUTPUT`, including a combined value frame without its
meaning frame.

The value classifier admits scalar internal quantities such as `\textwidth`,
`\parskip`, and `\interlinepenalty`; numeric `count`, `dimen`, `skip`, and
`muskip` register aliases; and character definitions. It deliberately rejects
arbitrary token lists, actions, and malformed register names because their
textual representations are not safe protocol payloads. Direct numeric
register operands are a first-party extension.

Origin and source discovery combine `filehook`/`currfile` origin reporting,
the TeX recorder file, every-file meaning changes, and focused source
scanning for LaTeX targets. The format source is searched before recorder
inputs, and recorder inputs retain their load order. Within one file, the
earliest top-level textual definition wins; definitions nested inside another
recognized definition's replacement body are ignored. Top-level alias
declarations such as `\cs_set_eq:NN` remain valid source locations. For ConTeXt
targets, the candidate source
order is selected modules and environment files in caller order, dynamically
loaded source files parsed from LMTX `open source` diagnostics in load order,
caller-provided context ranges in the generated document, and finally preloaded
format sources in format-log load order. ConTeXt relative loaded-source names
are resolved against the working directory and, when needed, through a batched
Kpathsea lookup. The generated document is excluded from whole-file candidates
and scanned only inside recorded caller context ranges. For origin and source
queries, the generated ConTeXt document asks the running LMTX format for its
format log path and emits that path through a dedicated protocol frame; the
host parses the log's `open source` entries and resolves relative names through
a batched Kpathsea lookup. Preloaded sources are scanned only after dynamic and
caller-context candidates fail to locate the definition. Exact provenance is
required: a preloaded command succeeds only when the scanner finds a concrete
declaration in a loaded format source, while primitives and generated commands
without a recognized declaration remain `NOT_FOUND`. Plain-TeX origin and
source lookup uses the same recorder/source-locator machinery with `plain.tex`
as the required preloaded format source and the engine-specific format source
as an optional candidate; those format sources are searched before selected
inputs and whole-file recorder candidates, caller context snippets are scanned
only within their generated-document ranges, and the generated document itself
is excluded from whole-file recorder candidates. The scanner masks comments and verbatim regions,
distinguishes direct control-word and control-symbol boundaries, maps literal
`\csname` declarations to their static name, recognizes ConTeXt modifiers,
allocators, installer-generated command handlers, head, framed, framed-text,
and alternative-style declarations, and avoids reporting declarations such as
`\newcolumntype` as control sequences.

Asset discovery has two layers:

1. The host preflight resolves the engine, `kpsewhich`, writable working
   directory, optional writable inspection directory, selected format, document
   class, packages, plain inputs, ConTeXt modules and environment files,
   source-discovery packages, and format source file.
2. The generated TeX document verifies direct file dependencies again. Plain
   TeX uses `\openin` and `\ifeof`; LaTeX uses `\IfFileExists`. ConTeXt
   documents emit no TeX-side asset-check block and no missing-asset fallback
   branch.

For ConTeXt, the first-party engine invokes `context` with `--batchmode`,
`--once`, `--jobname=<job>`, caller TeX options, an optional `--recorder`, and
the generated document path. `--once` prevents ConTeXt's multipass runner from
repeating protocol frames. Because LMTX may not write a recorder `.fls` file,
source discovery also parses LMTX open-source diagnostics from standard output
and does not depend on recorder generation. ConTeXt does not resolve a
preloaded format asset during host preflight; preloaded provenance uses the
running format's log;
modules are resolved through Kpathsea using the candidate names
`t-<name>.mkxl`, `t-<name>.mkiv`, `t-<name>.tex`, `<name>.mkxl`,
`<name>.mkiv`, and `<name>.tex`. Environment files resolve `<name>` and
`<name>.tex` (or the exact name when it already ends in `.tex`). Module asset
events use the `PACKAGE` kind and environment-file events use `INPUT`. The
generated document emits `\usemodule[...]` and `\environment ...`, then other
code, `\starttext`, the probe with contexts, the completion marker, and
`\stoptext`. ConTeXt cleanup includes `.tuc` and `.tuo` artifacts, and
`LuaMetaTeX error` and `ConTeXt error` compile diagnostics are recognized.

The host preflight reports all unavailable assets in one deterministic order.
The TeX-side marker identifies any dependency that disappeared or could not
be found by the engine itself.

## Modular data flow

Both façades build one `InspectionSession` and one ordered query list:

```mermaid
flowchart TD
    Scope["fluent scope or DSL"] --> Input["InspectionSession + ordered queries"]
    Input --> Backend["InspectionBackend.execute"]
    Backend --> Result[QueryResult]
```

The transitional implementation maps the public values to the external
command and parses its output into the public result model. The first-party
implementation maps the same public values to generated TeX documents and its
versioned protocol. Neither backend-specific representation escapes through
the public result.

The transitional batch implementation runs one external process per query.
The engine backend keeps one request per generated document as well. A direct
`Query.Value` inspection uses one combined document whose TeX-side guard
controls the conditional value frame, falling back to a focused value
document only when the host classifier accepts a meaning outside that guard.
An `Inspect` query reuses its meaning answer when classifying the value in a
focused value document and shares one origin/source discovery execution; each
independent query still receives its own generated document and probe
sequence.

## Testing strategy

The required suite does not invoke `texdef` or any TeX engine. Engine tests
use a fake runner and fake host-file boundary. The installed-TeX execution
lives in a separate JVM-only compilation and is selected only by the dedicated
`texEngineContractTest` task. That execution task is absent from `allTests`,
`check`, CI, coverage aggregation, and publication paths.

The opt-in asset generator has its own compilation, task, and opt-in
environment variable. It is separate from contract verification and is not a
dependency of any required task.

### Unit and behavior tests

- A fake `ProcessRunner` records the exact argv and returns canned
  `ProcessResult` values.
- A recording `InspectionBackend` verifies custom-backend selection, complete
  session forwarding, validation order, result types, and exception
  propagation.
- Tests assert the generated command for every target, engine, development
  variant, class, package, context, and query kind.
- Parser tests cover ordinary definitions, multi-line definitions, protected
  and preamble-only retry blocks, values, undefined sequences, origin markers,
  source excerpts, missing dependencies, compile diagnostics, non-zero exits,
  malformed output, and stream attribution.
- Fluent tests cover immutable scopes, convenience overloads, single and
  batch execution, invalid configurations, and failure propagation.
- DSL tests cover exactly one target, every operation, deferred execution,
  query ordering, and invalid names.
- A conformance test proves fluent and DSL backend-call equivalence.
- Engine tests cover every public constructor, target and format mapping,
  deterministic asset inventories, exact command lines, generated documents,
  control-sequence encoding, direct register operands, single-character
  tokens, protocol frames, stream attribution, first-definition source
  precedence, failure classification, cleanup, and platform file boundaries.
- ConTeXt tests cover target/engine validation, module and environment-file
  dependencies, generated documents and commands, `\start`/`\stop` environment
  endpoints, origin/source discovery for selected modules and environment
  files, caller context code, dynamically loaded sources, preloaded format
  definitions, strict `NOT_FOUND` for primitives and unmapped generated
  commands, `.tuc`/`.tuo` cleanup, asset events, CLI options and request
  documents, and rejection by the transitional backend.
- Cache tests cover deterministic keys, every result codec, memory and file
  storage, TTL, byte budgets, checksums, corruption, atomic writes, eviction,
  explicit invalidation, concurrent access, and cache-failure degradation, plus
  TreasureMap stamp validation, anchored relative and normalized absolute stamp
  paths, backend/schema markers, read-only misses, single-writer conflicts,
  self-healing writes, pruning, disk size, positive probe caching, environment
  snapshots, revalidation, negative-result exclusion, and shared-root
  collection isolation.
- CLI tests cover bounded parallel execution, stable report ordering, failure
  propagation, job-count validation, default persistent cache reuse and
  invalidation, cache status/clear/prune text, JSON, and progress behavior,
  background probe-cache flushing and worker-scope shutdown, Unicode policy
  parsing and encoding detection, grapheme-width measurement, glyph fallbacks,
  delayed animation cleanup, rounded panels, ruled catalog tables, source and
  environment panels, interactive source context, path-aware wrapping, status
  glyphs, clickable paths, inline interactive failures, grapheme-aware
  interactive REPL line editing, REPL banner/help/error formatting, Windows
  UTF-8 stream decisions, golden snapshots for decorated, ASCII, pipe, and JSON
  modes, backend reuse, exact-key invocation memoization, in-flight
  deduplication, and distinct-session isolation. Native-host tests additionally
  cover strict UTF-8 request decoding, POSIX file and standard-input byte
  boundaries, missing/invalid paths, editor exit-status mapping and launch
  failures, environment access, generated version wiring, terminal-mode
  restoration helpers, and native runtime presentation setup; the same common
  presentation and command tests run on JVM and Linux x64.
- Engine tests cover memoized executable probes, immutable session asset
  resolution reuse, Kpathsea lookup deduplication, persistent positive probe
  reuse, environment and stamp invalidation, executable/tool revalidation,
  malformed cached-value rejection, ConTeXt batch completion rules, large
  native file round-trips, focused definition-lookup equivalence, and the
  preservation of one generated document per independent query and probe.

### Fixture discipline

Fixtures are hand-reviewed mock-ups derived from public external-tool output
or Cartouche's own versioned protocol, not unreviewed live captures.
Machine-specific paths are replaced with stable placeholders. A fixture change
must include a parser test that explains the changed shape.

The engine corpus lives in
`cartouche-engine/src/commonTest/resources/engine/`. Its sectioned
`corpus.txt` manifest is the single ordered list of cases. Each case names
its query, session, expected result, optional failure, and referenced source
or wire-format resources. The corpus remains deterministic without TeX Live
while the opt-in live suite performs public black-box comparisons with
`texdef`.

### Local real-tool checks

The installed-TeX contract checks run only when explicitly requested and
enabled:

```shell
CARTOUCHE_LIVE_TEX=true ./gradlew :cartouche-engine:texEngineContractTest
```

That task includes `TeXEngineContextContractTest`, which requires installed
LuaMetaTeX/LMTX (`luametatex --version` reports `LuaMetaTeX` and
`context --version` reports the `mkxl` target) and fails clearly if the
available ConTeXt is not LMTX. The live ConTeXt CLI checks use the same
opt-in environment switch:

```shell
CARTOUCHE_LIVE_TEX=true ./gradlew :cartouche-cli:jvmTest --tests '*ContextCliLiveTest'
```

The independent asset generator uses a different opt-in switch and task:

```shell
CARTOUCHE_GENERATE_TEX_ASSETS=true ./gradlew :cartouche-engine:generateTexEngineAssets
```

The generator can also be enabled with
`-Pcartouche.generateTexEngineAssets=true`.

Neither task is part of `allTests`, `check`, CI, coverage aggregation, or
publication. This keeps required automation TeX-system-free because CI images
are not guaranteed to contain a TeX Live installation.

The normative ledger covers the public query contract. The live matrix is a
regression subset and does not claim exhaustive parity with every installed TeX
Live version, package, or dynamically generated definition mechanism.

## Coverage policy

Kover measures the JVM test suite against the common implementation. The
verification rules enforce:

| Coverage unit | Minimum |
|---|---:|
| Line | 95% |
| Branch | 90% |
| Instruction | 95% |

These floors are intentionally high because the implementation is portable
common code and its process boundary is injectable. Cartouche does not use
broad coverage exclusions to hide untested behavior. Contract and asset
generator source sets are build-only and excluded from production coverage.

## Module and delivery contract

Cartouche uses one aggregate Gradle build with five Kotlin Multiplatform
publications:

- `org.islandoftex:cartouche`, the user-facing façade;
- `org.islandoftex:cartouche-api`, the backend-neutral API;
- `org.islandoftex:cartouche-cache`, the optional cache face;
- `org.islandoftex:cartouche-texdef`, the transitional backend;
- `org.islandoftex:cartouche-engine`, the first-party TeX-engine backend.

Every published module targets the JVM, Linux x64, Linux ARM64, macOS ARM64,
and Windows x64, uses Java 11 bytecode, and follows the project's Kotlin
compatibility floor. Explicit API mode, warnings as errors, Spotless, Detekt,
Dokka, and Kover apply across the family. `cartouche-api` depends only on the
Kotlin standard library; `cartouche-cache` uses Okio, CacheMap, and
TreasureMap internally without exposing those implementation types in public
signatures and depends on `cartouche-engine` to implement `EngineProbeCache`;
`cartouche-engine` depends only on the API module and Kotlin and receives its
process boundary from the caller; `cartouche-texdef` and the façade use Rhea
for process execution.

The non-published `cartouche-examples` project compiles the public fluent,
DSL, engine, cache, session, and backend-SPI examples during the ordinary
`assemble` lifecycle. It has no Maven publication and does not enter the
production coverage aggregate.

The non-published `cartouche-benchmarks` JVM module carries opt-in JMH
microbenchmarks for the cache face and an opt-in `engineProfile` task that
reports engine-backend phase timings, process launches, and probe-cache
activity. Reproducible end-to-end CLI benchmarks live in
`scripts/benchmarks/cli.sh` and use `hyperfine`. Benchmarks are not part of
ordinary CI gates.

The non-published `cartouche-cli` module is Kotlin Multiplatform for the JVM,
Linux x64, Linux ARM64, macOS ARM64, and Windows x64, and defines native
distribution packaging tasks for its native targets. CI builds the `cartouche`
JVM distribution ZIP `cartouche-<version>-jvm.zip`, containing the launcher and
a self-contained runnable Shadow JAR (`cartouche-with-deps-<version>.jar`),
plus native distribution ZIPs `cartouche-<version>-linux-x64.zip`,
`cartouche-<version>-linux-arm64.zip`, and
`cartouche-<version>-windows-x64.zip`, each containing
`cartouche-<version>-<platform>/bin/cartouche` (or `cartouche.exe`). CI also
compiles and test-compiles the macOS ARM64 Klib but does not link or package a
macOS distribution. The command, request, rendering, and Mordant presentation
contracts live in `commonMain`; platform entry/runtime, request-file, editor,
terminal encoding, and Windows stream-adaptation seams are actuals in
`jvmMain`, `nativeMain`, `posixMain`, and `mingwMain`. The CLI JARs and native
executables never enter Maven publication; the exact tested JVM ZIP is the only
CLI archive published to the GitLab Generic Package registry as package
`cartouche-cli`.

The CLI accepts global `--jobs N` (default `1`). With `--jobs` greater than
one, independent query tasks across all plans run under a bounded coroutine
semaphore on the IO dispatcher; reports retain request and query order,
diagnostics remain deterministic, and the first boundary or backend failure
cancels queued work and propagates unchanged. The default persistent cache
wraps each selected backend with `CachedInspectionBackend` and
`TreasureMapInspectionCache` in the dedicated default cache directory; the
first-party engine backend additionally receives a `TreasureMapProbeCache` over
the same directory so positive host probes and asset resolutions persist in
the separate `probes` collection. For that backend, the CLI starts a cold cache
preparation in the background on the first queued probe store and drains queued
probe stores on a background writer while engine and Kpathsea processes
continue; reads during an in-flight preparation miss instead of racing it, and
each invocation flushes preparation and queued stores before returning or
reporting a failure. The executor closes the background scope when the
invocation ends, and any late store is written synchronously instead of being
dropped with the cancelled scope. Preparation and background writes are best
effort and add no flags, output, or exit codes. The CLI adds `cache status`,
`cache clear`, and `cache prune` actions whose counts cover both collections,
whose byte size reports the shared root, whose availability reports only a
resolved nonblank default cache root without probing writability or lock state,
and whose progress shares the existing stderr-only presentation policies.

The engine and CLI share a set of invocation-scoped performance foundations
without sharing TeX state. One backend/facade instance is reused between
availability checks and execution; executable resolution and `--version`
probing share one memoized validated probe per executable and invocation
directory; immutable asset resolutions are memoized by complete session, query
kind, and component identity; Kpathsea lookups are deduplicated by tool,
working directory, and arguments, and single-file `kpsewhich` requirements
sharing a format search are batched per invocation while retaining per-file
probe keys and missing entries. ConTeXt source lookups reuse the resolved tool
path from the same invocation. Before an invocation, the engine can reuse
fresh positive probe facts from the optional persistent probe cache after
executable/tool identity, file-stamp, environment, and resolved-path
readability validation; negative outcomes are never reused. Parsed
source-definition indexes for stamped source files are bounded to 256 KiB,
validated against the current source line count, and rejected and rebuilt
when malformed or oversized, while focused lookups still reconstruct excerpts
from the unchanged source text. The CLI resolves default cache, backend,
presentation, request-loader, and editor-launcher wiring lazily, and reports
`--version` before constructing the full command graph so parse, help, version,
and validation outcomes avoid unused initialization. The CLI additionally
memoizes exact `(backend, complete session, exact query)` answers within one
invocation, sharing in-flight work and reusing only deterministic successful or
`NOT_FOUND` results; process exceptions and non-deterministic failures are never
cached. Direct `Query.Value` runs one combined document for guarded value
answers and falls back to a focused value document only for supported meanings
outside the TeX-side guard. An `Inspect` query reuses its meaning result for
value classification and shares one origin/source discovery execution. Every
independent query still receives its own generated TeX document and probe
sequence, preserving TeX state isolation and value-query failure attribution.

The CLI resolves `--color`, `--progress`, `--animation`, `--unicode`, `--wrap`,
`--no-wrap-marker`, and `--output` independently. Mordant terminal detection drives the `auto`
policies: pipes and redirected streams receive no colour, no automatic
progress, no automatic animation, and ASCII glyphs; `NO_COLOR` disables colour,
`CLICOLOR_FORCE` forces it, and `--color always` does not force progress
interactivity. JSON output is never styled and suppresses progress and
interactive decoration. Progress writes only to stderr; animated progress waits
briefly before its first frame, uses the braille spinner (or the ASCII fallback)
through a scoped coroutine refresher with cancellation, bounded join, and clear
cleanup, while non-animated progress emits one static stderr line. `--unicode
auto` requires interactive text, a non-`dumb` `TERM`, and an output encoding
that carries the complete glyph vocabulary; JVM Windows streams behind a `TERM`
claim are adapted to UTF-8 and attached consoles borrow and restore code page
`65001`, while native encodings follow the POSIX locale or Windows console code
page. The central glyph registry defines ASCII fallbacks for the meaning arrow,
wrap continuation marker, spinner frames, rounded panel borders, rules, quote
bars, and status markers. `--wrap` controls hanging-indent wrapping of long
simple `meaning`, `value`, and `origin` results: `auto` wraps rich interactive
text, `always` also wraps piped text, and `never` preserves one logical line.
Display-inserted wraps end with a dim accent `↵` or `...` fallback unless
`--no-wrap-marker` is set; panels and tables keep their structured wrapping and
JSON is unaffected. Path wrapping prefers breaks after `/` or `\` and keeps
`file:line` together where the segment fits.

Interactive text renders rounded outer key/value panels for `version`,
`capabilities`, `metadata`, and `inspect`, source panels, environment endpoint
panels, a PGF resolve panel, ruled definition-catalog tables, subtle multi-name
headings, clickable paths, status glyphs, and compact failure panels rendered
once with their result order. Interactive source excerpts may read the cited
source file from the host filesystem, bounded by file size and cached per file:
when the recovered excerpt matches the file, they show two lines before and
three lines after the defining line, mark the defining line with `▸` (`>` in
ASCII mode), wrap long lines while preserving the line-number gutter on
continuation lines, and use
`...` when surrounding lines are truncated. Unavailable, mismatched, or
oversized files fall back to the exact backend excerpt. This context is
presentation-only and does not alter `SourceExcerpt`, JSON, non-interactive
text, `definitions --detail full`, or `texdef` parity. Non-interactive text
keeps its stable plain form and JSON keeps its versioned schema.

When both standard input and standard output are terminals, `cartouche repl`
shows a banner and uses the shared KMP line editor behind the `cartouche> `
prompt. The common editing machine measures display columns for Unicode
grapheme clusters, so wide, combining, emoji, flag, and joined sequences stay
intact through wrapping, cursor movement, insertion, deletion, transpose, and
word operations; it also keeps an in-memory history of up to 100 submitted
non-empty lines with consecutive duplicate suppression and draft preservation.
It never persists history and has no completion. Thin platform terminal actuals
provide raw-mode input, byte reads, output, width, and restoration on JVM,
POSIX, and Windows, falling back to the plain line reader when raw mode is
unavailable. Native POSIX raw mode saves and restores the complete `termios`
state, including `VMIN` and `VTIME`; the native Windows REPL saves and restores
console input and output modes and configures virtual-terminal input and output
processing, rolling back if enabling output processing fails. The REPL also
recognizes `help`, `?`, and `help COMMAND`, and formats errors concisely.
Piped, redirected, and scripted repl sessions remain silent and unchanged.
`completion bash|zsh|fish` uses Clikt's completion generator over the same
command declarations and never runs the backend or TeX.

## Compatibility

There are no deprecated adapters, aliases, or compatibility wrappers. Consumers
use the current API directly; JVM consumers recompile and native consumers
relink against the current artifacts.
