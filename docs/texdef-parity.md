# `texdef` parity contract

This document is the normative capability ledger for Cartouche's comparison
with `texdef` 1.10 (2025-02-17). It distinguishes semantic parity from typed
differences, first-party extensions, intentional differences, and features
that do not belong in a library.

The comparison is clean-room. Cartouche uses the installed tool's public help,
publicly documented behavior, and bounded black-box observations. It does not
inspect, copy, or reproduce the GPL-licensed `texdef` implementation.

Cartouche's official capitalization is **TeX**, **LaTeX**, and **PGF**. Public
API identifiers follow it exactly, including `TeXTarget`, `forPlainTeX`,
`forLaTeX`, `plainTeX`, `latex`, `pgfKey`, `PGFKeyMode`, and `Query.PGFKey`.

## Meaning of parity

For Cartouche's first-party TeX-engine backend, parity means that equivalent
public inspection sessions and queries produce equivalent meanings, values,
origins, source excerpts, environment endpoints, PGF handlers, catalogs,
metadata, and failure facts. It does not mean that Cartouche reproduces
`texdef`'s terminal formatting, option parser, or entire command-line
interface.

The live differential suite is opt-in and non-gating. Its required,
TeX-system-free tests verify that this ledger and the executable case catalog
remain synchronized. When the live suite is explicitly enabled, missing
prerequisites fail the contract instead of silently skipping the comparisons.

## Status taxonomy

| Status | Meaning |
|---|---|
| Equivalent | The same semantic capability is available through the public query model. |
| Equivalent, typed | The semantic capability is available, but Cartouche returns structured, scoped, or differently grouped facts. |
| First-party extension | Cartouche exposes a capability that `texdef` 1.10 does not expose in the same form. |
| Intentional difference | The tools expose similarly named behavior with deliberately different scope or semantics. |
| Out of scope | The capability is an editor or presentation concern rather than a library lookup. |

## Capability ledger

| ID | Capability | `texdef` 1.10 spelling | Status | Cartouche contract |
|---|---|---|---|---|
| CAP-FORMAT-PLAIN | Select plain TeX | `--tex=tex`, `pdftex`, `luatex`, `xetex` (`-t`) | Equivalent | `TeXTarget.Plain` selects `TeXFormat.PLAIN` and an engine explicitly. |
| CAP-FORMAT-LATEX | Select LaTeX | `--tex=latex`, `pdflatex`, `lualatex`, `dvilualatex`, `xelatex` (`-t`) | Equivalent | `TeXTarget.LaTeX` selects `TeXFormat.LATEX` and an engine explicitly; LuaTeX parity uses `dvilualatex`. |
| CAP-FORMAT-DEVELOPMENT | Select a development format | `--tex=*-dev` | Equivalent | `TeXTarget.LaTeX(..., development = true)` selects the development format and locates the stable `latex.ltx` source. |
| CAP-FORMAT-CONTEXT | Select ConTeXt | `--tex=context` | Equivalent, typed | `TeXTarget.Context` selects `TeXFormat.CONTEXT` and the LuaMetaTeX engine explicitly. ConTeXt is supported by the first-party engine backend and rejects LaTeX-only dependencies, contexts, and PGF-key queries; ConTeXt component metadata accepts only `PRODUCT`/`COMPONENT`, and the transitional backend rejects ConTeXt targets. ConTeXt is source-capable for origin and source queries over selected modules, environment files, products, and components, caller context code, dynamically loaded LMTX sources, and preloaded base-format definitions whose exact declaration can be located in the loaded format sources; primitives and unmapped generated commands remain `NOT_FOUND`. |
| CAP-PROGRAM-NAME | Select the default format through the executable name | `texdef`, `latexdef` | Equivalent, typed | Cartouche avoids executable-name magic: `TeXTarget.Plain` and `TeXTarget.LaTeX` select the format explicitly. |
| CAP-MEANING | Inspect a control-sequence meaning | command-name argument | Equivalent | `Query.Meaning` returns `QueryResult.Meaning`. |
| CAP-VALUE | Inspect a control-sequence value | `--value`, `-v` | Equivalent | `Query.Value` returns `QueryResult.Value`. |
| CAP-ORIGIN | Find the defining file | `--find`, `-f`, `--Find`, `-F` | Equivalent, typed | `Query.Origin` returns `QueryResult.Origin` with both the full path and file name; it does not reproduce `texdef`'s prose marker. Origin requires a source-capable target (`TeXTarget.SourceCapable`: plain TeX, LaTeX, or ConTeXt). The first-party engine implements plain-TeX origin discovery from preloaded plain-format sources (`plain.tex` plus optional engine source), selected inputs, recorder/load-order sources, and caller context code with strict provenance; the transitional backend reports plain origin as unsupported without running texdef. ConTeXt origin discovery covers selected modules, environment files, products, and components, caller context code, and dynamically loaded LMTX sources. |
| CAP-SOURCE | Show the defining source | `--source`, `-s` | Equivalent | `Query.Source` returns `QueryResult.Source` with the excerpt and, when available, a `SourceLocation`. `SourceExcerpt.location` is optional, so a source answer can be represented without a recoverable file and line. Source requires a source-capable target (plain TeX, LaTeX, or ConTeXt). The first-party engine implements plain-TeX source discovery with the same candidates as origin; the transitional backend reports plain source as unsupported without running texdef and reports a headerless meaning-only answer as `NOT_FOUND` rather than as a source excerpt. ConTeXt source discovery uses the same candidates as origin, including products and components and preloaded base-format definitions with exact provenance; primitives and generated commands without a locatable declaration return `NOT_FOUND`. |
| CAP-UNDEFINED | Inspect an undefined sequence | command-name argument | Equivalent | The meaning is `undefined`; an unavailable value is a typed `NOT_FOUND` failure. |
| CAP-CONTROL-SYMBOL | Inspect a single-character control token | command-name argument | Equivalent | Single-character names use direct TeX token syntax rather than `csname` surrogates. Direct ASCII control symbols use temporary category 12 and direct control words use category 11; the reported name and inspected token are encoded separately. |
| CAP-PACKAGE | Load a package | `--package`, `-p` | Equivalent | `PackageDependency` loads packages in caller order. |
| CAP-PACKAGE-OPTIONS | Pass ordered package options | `--package=[OPTIONS]{NAME}` | Equivalent | `PackageDependency` preserves option order. |
| CAP-CLASS | Select a document class | `--class`, `-c` | Equivalent | `DocumentClass` selects the class. |
| CAP-CLASS-OPTIONS | Pass ordered class options | `--class=[OPTIONS]{NAME}` | Equivalent | `DocumentClass` preserves option order. |
| CAP-PLAIN-INPUT | Load a plain-TeX input file | `--package` with a TeX file | Equivalent | `InputDependency` loads a plain-TeX file and inventories it as an input asset. |
| CAP-CONTEXT-ENVIRONMENT | Inspect inside an environment | `--environment`, `-e` | Equivalent | `InspectionContext.Environment` places the probe inside the named environment. It is distinct from environment-endpoint lookup. |
| CAP-CONTEXT-NESTED | Inspect inside nested environments | repeated `--environment` | Equivalent | Repeated environment contexts are nested in caller order and closed in reverse order. |
| CAP-CONTEXT-PREAMBLE | Inspect in the preamble | `--preamble`, `-P` | Equivalent | `InspectionContext.Preamble` moves the probe before `\begin{document}`. |
| CAP-CONTEXT-BEFORE-CLASS | Inspect before the class | `--beforeclass`, `-B` | Equivalent | `InspectionContext.BeforeClass` moves the probe before `\documentclass`. The first-party engine loads caller package dependencies in caller order before both the probe and the class. |
| CAP-CONTEXT-BEFORE | Run code before the probe | `--before`, `-b` | Equivalent | `InspectionContext.Before` runs caller code immediately before the probe. |
| CAP-CONTEXT-AFTER | Run code after the probe | `--after`, `-a` | Equivalent | `InspectionContext.After` runs caller code after the probe; repeated post-probe actions are reversed. |
| CAP-CONTEXT-OTHER | Add preamble code | `--othercode`, `--otherdefs`, `-o` | Equivalent | `InspectionContext.OtherCode` models the semantic operation. Version 1.10's help says `--othercode`, while its accepted long spelling is `--otherdefs`. |
| CAP-CONTEXT-ORDER | Preserve mixed context order | repeated context options | Equivalent | Before and environment openings follow caller order; post-probe actions and environment closings follow `texdef`'s reverse order. |
| CAP-DEFINITION-DIRECT | Inspect a direct definition | command-name argument | Equivalent | Direct `\def` definitions are inspected and located. |
| CAP-DEFINITION-LET | Inspect an alias definition | command-name argument | Equivalent | `\let` definitions are inspected and located. |
| CAP-DEFINITION-FUTURELET | Inspect a future alias | command-name argument | Equivalent | `\futurelet` definitions are inspected when their setup code is valid in the selected format. |
| CAP-DEFINITION-GLOBAL | Inspect a global definition | command-name argument | Equivalent | `\global`, `\gdef`, and equivalent definitions are inspected and located. |
| CAP-DEFINITION-CSNAME | Inspect a literal `\csname` definition | command-name argument | Equivalent | Literal `\csname` declarations are inspected and located. Catcode-sensitive LaTeX3 names remain outside the portable lookup grammar. |
| CAP-DEFINITION-ENVIRONMENT | Inspect generated environment endpoints | command-name argument | Equivalent, typed | Environment start and end aliases have equivalent meanings. Source lookup maps them to Cartouche's declaration site rather than reproducing `texdef`'s alias-chain blocks. |
| CAP-DEFINITION-ROBUST | Inspect a robust command | command-name argument | Equivalent | `\DeclareRobustCommand` meanings are compared exactly, and source discovery is anchored to the declaration site. |
| CAP-DEFINITION-PROTECTED | Inspect a protected definition | command-name argument | Equivalent | Protected definitions are covered. |
| CAP-DEFINITION-LONG | Inspect a long or multiline definition | command-name argument | Equivalent | Long bodies and multiline declarations are covered without truncating the meaning. |
| CAP-DEFINITION-PREAMBLE-ONLY | Inspect a definition removed at begin-document | command-name argument | Equivalent | Preamble-only definitions are inspected in both preamble and document contexts. |
| CAP-DEFINITION-REDEFINITION | Locate the first definition | `--source`, `--Find` | Equivalent | A later redefinition does not replace the first textual definition's source or origin. |
| CAP-ENVIRONMENT-ENDPOINTS | Treat a name as an environment | `--Environment`, `-E` | Equivalent, typed | `Query.EnvironmentEndpoints` returns a typed begin/end pair. Each endpoint has a control sequence and independently typed meaning, origin, and source facts. |
| CAP-PGF-KEYS | Treat a path as a PGF key | `--pgf-keys`, `-k`, `--pgf-Keys`, `-K` | Equivalent, typed | `Query.PGFKey` resolves the handler with `PGFKeyMode.COMMON` or `PGFKeyMode.EXACT` and returns typed facts. The first-party engine loads the `pgfkeys` machinery without reordering an explicit caller dependency. The transitional backend supports handler lookup and meaning, but reports structured PGF origin and source as unsupported. |
| CAP-PGF-STRUCTURED | Return structured PGF origin and source | unavailable | First-party extension | A first-party backend may return typed PGF origin and source facts. The external `texdef` modes are not claimed to provide these structured facts. |
| CAP-TEX-OPTIONS | Pass arbitrary engine options | `--texoptions` | First-party extension | Cartouche TeX options are opaque, ordered argv elements with no shell or whitespace splitting. The first-party engine preserves them exactly, including caller job-name and output-directory options, and follows their effective values for recorder lookup and cleanup. The transitional backend reports unsupported when its external grammar cannot preserve them. |
| CAP-TEMP-DIRECTORY | Select a temporary directory | `--tempdir` | Intentional difference | `InspectionSession.temporaryDirectory` selects the directory for Cartouche's generated inspection document. The first-party TeX working directory remains unchanged, and the setting is not an alias for `texdef`'s command-line temporary-directory behavior. |
| CAP-LIST-USER | List user-level commands | `--list`, `-l` | Equivalent, typed | `Query.DefinitionCatalog` with `DefinitionVisibility.USER_LEVEL` excludes names containing `@`. Scope and detail are controlled independently. |
| CAP-LIST-ALL | List all commands | `--list-all`, `-ll` | Equivalent, typed | `DefinitionVisibility.COMPLETE` includes every discovered name, including conventional internals. |
| CAP-LIST-DEFINITIONS | List shortened definitions | `--list-def`, `-L` | Equivalent, typed | `DefinitionCatalogDetail.MEANINGS` returns names and their TeX meanings. |
| CAP-LIST-DEFINITIONS-ALL | List all shortened definitions | `--list-def-all`, `-LL` | Equivalent, typed | `DefinitionCatalogDetail.FULL` returns names, meanings, and source excerpts when available. |
| CAP-IGNORE-COMMANDS | Exclude commands from listings | `--ignore-cmds`, `-i` | Equivalent, typed | `Query.DefinitionCatalog.ignoredCommands` excludes exact control sequences. |
| CAP-IGNORE-REGEX | Exclude matching commands from listings | `--ignore-regex`, `-I` | Equivalent, typed | `Query.DefinitionCatalog.ignoredPatterns` excludes names matching caller-supplied regular expressions. |
| CAP-VERSION-TOOL | Report the tool version | `--version`, `-V` alone | Intentional difference | The first-party backend has no Perl script identity; `backendVersion` reports the first reachable configured TeX engine version instead. |
| CAP-VERSION-PACKAGE | Report a package version | `--version` with `--package` | Equivalent, typed | `Query.ComponentMetadata` with `ComponentKind.PACKAGE` returns independently optional version, date, description, and file facts. A valid declaration without optional information is successful. The same query model supports ConTeXt `PRODUCT`/`COMPONENT` declarations where only the defining file is established. |
| CAP-VERSION-CLASS | Report a class version | `--version` with `--class` | Equivalent, typed | `Query.ComponentMetadata` with `ComponentKind.CLASS` returns independently optional version, date, description, and file facts. A valid declaration without optional information is successful. The same query model supports ConTeXt `PRODUCT`/`COMPONENT` declarations where only the defining file is established. |
| CAP-EDIT | Open a definition in an editor | `--edit` | Out of scope | The library does not launch an editor. The CLI provides an explicit opt-in `edit` command. |
| CAP-EDITOR | Select an editor command | `--editor` | Out of scope | Editor selection is a CLI concern, not an inspection-library concern; the CLI exposes `--editor` and repeatable `--editor-argument`. |
| CAP-HELP | Print command help | `--help`, `-h` | Equivalent | The CLI provides `--help` and command-specific help without invoking a backend or TeX. |
| CAP-MULTIPLE-NAMES | Inspect several names in one invocation | repeated command-name arguments | Equivalent | Target-scoped `InspectionScope.executeAll` preserves query order and returns one result per query. |
| CAP-INSPECT-COMPOSITE | Inspect all applicable facts | unavailable | First-party extension | `Query.Inspect` returns meaning, value, origin, and source in that order and retains partial facts. A defined control sequence without a value reports the inspect value fact as `FactResult.NotApplicable`; a direct `Query.Value` for it remains a `NOT_FOUND` failure. |
| CAP-UNSUPPORTED-FACTS | Distinguish unsupported, not-applicable, and failure facts | unavailable | First-party extension | `FactResult.Unsupported`, `FactResult.NotApplicable`, and `FactResult.Failure` are distinct; inside a composite result, only an actual fact failure makes a containing report's `hasFailure` true. A whole unsupported query is a top-level failure. |
| CAP-MISSING-ASSET | Distinguish unavailable assets | compile diagnostics | First-party extension | `InspectionFailureKind.MISSING_ASSET` distinguishes missing files and dependencies from other failures. |
| CAP-REGISTER-ALIASES | Inspect allocated register aliases | command-name argument | Equivalent | Allocated `count`, `dimen`, `skip`, `muskip`, and character aliases expose their values. |
| CAP-EXTENSION-DIRECT-REGISTER | Inspect direct numeric register operands | unavailable | First-party extension | `count`, `dimen`, `skip`, and `muskip` operands are supported in TeX's valid `0..32767` range. |
| CAP-EXTENSION-STRUCTURED | Return structured results | human-readable terminal output | First-party extension | Cartouche returns typed query results and diagnostics instead of terminal text. |
| CAP-EXTENSION-NATIVE | Use the engine on supported native targets | external Perl tool | First-party extension | The first-party backend publishes JVM and native artifacts without requiring the external Perl `texdef` implementation; the configured TeX engine and Kpathsea tools remain runtime requirements. |

## Transitional backend boundaries

The transitional backend may use only what the external command's grammar can
represent. It must not fabricate structured facts or silently change an
argument.

| Capability | Transitional backend behavior |
|---|---|
| Origin and source on plain TeX | Supported by the first-party engine backend with preloaded plain-format, selected-input, recorder, and caller-context provenance. The transitional texdef backend reports direct plain origin/source queries as unsupported and plain inspect/environment origin/source facts as unsupported without running texdef. |
| Origin and source on ConTeXt | Not applicable to this backend; the ConTeXt target is rejected before any process starts. The first-party engine implements ConTeXt source-capable queries. |
| PGF handler and meaning | Supported through the public PGF query and returned as typed facts. |
| PGF origin and source | Unsupported. The external PGF modes are not a structured origin/source protocol. |
| Environment endpoint meanings | Supported as a typed begin/end pair. |
| Environment endpoint origin and source | Unsupported unless the selected backend can establish those facts without guessing; the external endpoint mode is not claimed as a structured source protocol. |
| Definition catalog | Supported through typed names, meanings, and available source facts. The external human-readable listing is not treated as a stable serialization. |
| Component metadata | Supported for LaTeX package/class kinds through typed optional fields. A field absent from the external output stays absent. ConTeXt metadata kinds and targets are rejected by session validation or the ConTeXt-target boundary before any process starts. |
| Opaque TeX options | Unsupported whenever the external grammar cannot preserve the exact ordered argv elements. The backend does not split, join, or rewrite them. |
| ConTeXt target | Rejected with `InvalidRequestException` before any process starts. Use the first-party engine backend; the transitional backend never switches backends silently. |

`InspectionFailureKind.UNSUPPORTED` is used when a whole query cannot be
represented by the selected backend. Such a query is a top-level
`QueryResult.Failure` and contributes to `hasFailure`. Within a composite
result, `FactResult.Unsupported` identifies only the unavailable fact,
`FactResult.NotApplicable` identifies a fact that does not apply to the
definition, and neither contributes to `hasFailure`. None of these forms is
silently converted to a guessed value.

## Definition-catalog contract

The three catalog axes are independent:

- `DefinitionCatalogScope.SELECTED_COMPONENTS` restricts the catalog to the
  selected class and packages;
- `DefinitionCatalogScope.SESSION` collects definitions observed throughout
  the session;
- `DefinitionVisibility.USER_LEVEL` excludes every name containing `@`;
- `DefinitionVisibility.COMPLETE` includes all discovered names;
- `DefinitionCatalogDetail.NAMES` returns names only;
- `DefinitionCatalogDetail.MEANINGS` adds meanings;
- `DefinitionCatalogDetail.FULL` adds source excerpts when available.

Catalog entries whose raw names cannot be represented by `ControlSequence`
(for example, names containing whitespace or another backslash) are omitted
instead of failing the whole catalog; the transitional backend therefore skips
`texdef` display quirks such as `\\acute`, while the first-party engine applies
the same portability filter to discovered names.

`ignoredCommands` and `ignoredPatterns` apply independently of those axes.
Cartouche does not imply a catalog scope from a visibility or detail setting.
For the first-party engine, `SELECTED_COMPONENTS` covers the selected class and
packages, the selected plain-TeX inputs, or the selected ConTeXt modules,
environment files, products, and components. `SESSION` additionally includes
loaded recorder inputs,
dynamically loaded ConTeXt sources, and caller-context definitions, while
excluding Cartouche's generated protocol helpers.

## Environment endpoint decision

`texdef --Environment NAME` emits separate answer blocks for `\NAME` and
`\endNAME`. Cartouche exposes that semantic capability as
`Query.EnvironmentEndpoints` and `QueryResult.EnvironmentEndpoints`, with
distinct begin and end endpoint objects.

This distinction is deliberate:

- `InspectionContext.Environment("name")` means **inspect inside** that
  environment and corresponds to `--environment=name`.
- An environment endpoint query means inspecting `\name` and `\endname` and
  corresponds to the `--Environment` flag followed by the positional name.

Source lookup for an endpoint is not always a pair. Alias chains can make
`texdef` report several source blocks, while Cartouche maps generated aliases
to their declaration site when it can establish the site. The live matrix
therefore compares endpoint meanings exactly and does not claim that the
external endpoint mode supplies structured source facts.

## PGF key decision

`texdef --pgf-keys` applies the common `/.@cmd` handler suffix, while
`--pgf-Keys` addresses the exact internal handler name. Both modes load the
PGF key machinery. Cartouche represents them as `PGFKeyMode.COMMON` and
`PGFKeyMode.EXACT` in `Query.PGFKey`. The first-party engine loads `pgfkeys`;
an explicit `pgfkeys` dependency keeps its options and caller order, and a
package named `pgf` remains an ordinary dependency.

The transitional backend can return the handler and meaning. It reports PGF
origin and source as unsupported because the external PGF modes do not expose
those facts as the structured result contract requires. A first-party
backend that can recover them provides a first-party extension; it does not
change the transitional backend's stated boundary.

## Live differential matrix

The `texEngineContractTest` task executes this matrix only when
`CARTOUCHE_LIVE_TEX=true`. It requires `texdef` 1.10 and at least one
supported engine. Every process has a finite timeout. "All available" means
pdfTeX, LuaTeX, and XeTeX when each executable is installed. ConTeXt
(LuaMetaTeX) is excluded from `texdef` live differential comparison and is
covered by the TeX-free engine corpus and the dedicated opt-in LMTX contract
test instead.

The matrix is a regression subset of the normative ledger. Rows not listed
below are not claims of exhaustive live coverage.

| ID | Capability IDs | Category | Scope | Assertion |
|---|---|---|---|---|
| LIVE-LOOKUP-001 | CAP-FORMAT-PLAIN, CAP-MEANING | Plain meaning | All available | Exact `texdef` answer equality for `\noindent`. |
| LIVE-LOOKUP-002 | CAP-FORMAT-PLAIN, CAP-MEANING, CAP-CONTROL-SYMBOL | Control symbol | All available | Exact equality for `\%`. |
| LIVE-LOOKUP-003 | CAP-FORMAT-PLAIN, CAP-MEANING, CAP-CONTROL-SYMBOL | Control symbol | All available | Exact equality for `\:`. |
| LIVE-LOOKUP-004 | CAP-FORMAT-PLAIN, CAP-MEANING, CAP-CONTROL-SYMBOL | Control symbol | All available | Exact equality for `\!`. |
| LIVE-LOOKUP-005 | CAP-FORMAT-PLAIN, CAP-VALUE | Plain value | All available | Exact equality for `\hsize`. |
| LIVE-LOOKUP-006 | CAP-FORMAT-LATEX, CAP-MEANING | LaTeX meaning | All available | Exact equality for `\section`. |
| LIVE-LOOKUP-007 | CAP-FORMAT-LATEX, CAP-VALUE | LaTeX value | All available | Exact equality for `\textwidth`. |
| LIVE-LOOKUP-008 | CAP-FORMAT-LATEX, CAP-VALUE | LaTeX value | All available | Exact equality for `\lastskip`. |
| LIVE-LOOKUP-009 | CAP-FORMAT-LATEX, CAP-MEANING, CAP-UNDEFINED | Undefined name | All available | Exact equality for an undefined command. |
| LIVE-LOOKUP-010 | CAP-FORMAT-LATEX, CAP-MEANING, CAP-PACKAGE | Package dependency | All available | Exact equality with `amsmath` loaded. |
| LIVE-LOOKUP-011 | CAP-FORMAT-LATEX, CAP-MEANING, CAP-CLASS | Document class | All available | Exact equality for `\chapter` with `book`. |
| LIVE-LOOKUP-012 | CAP-FORMAT-LATEX, CAP-MEANING, CAP-CLASS | Document class | All available | Exact equality for `\chapter` with `article`. |
| LIVE-LOOKUP-013 | CAP-FORMAT-LATEX, CAP-MEANING, CAP-CONTEXT-PREAMBLE | Preamble context | All available | Exact equality inside the preamble. |
| LIVE-LOOKUP-014 | CAP-FORMAT-LATEX, CAP-MEANING, CAP-CONTEXT-BEFORE-CLASS | Before-class context | All available | Exact equality before the document class. |
| LIVE-LOOKUP-015 | CAP-FORMAT-LATEX, CAP-VALUE, CAP-CONTEXT-ENVIRONMENT | Environment context | All available | Exact `\linewidth` equality inside `quote`. |
| LIVE-LOOKUP-016 | CAP-FORMAT-LATEX, CAP-MEANING, CAP-CONTEXT-BEFORE | Before context | All available | Exact equality after caller code. |
| LIVE-LOOKUP-017 | CAP-FORMAT-LATEX, CAP-MEANING, CAP-CONTEXT-OTHER | Other-code context | All available | Exact equality after preamble code. |
| LIVE-LOOKUP-018 | CAP-FORMAT-LATEX, CAP-MEANING, CAP-CONTEXT-AFTER, CAP-CONTEXT-ORDER | Post-probe order | All available | Exact equality with an order-sensitive post-probe sequence; the comparison fails if the actions are not reversed. |
| LIVE-LOOKUP-019 | CAP-FORMAT-LATEX, CAP-VALUE, CAP-CONTEXT-ENVIRONMENT, CAP-CONTEXT-NESTED | Nested environments | All available | Exact `\linewidth` equality in nested `quote` environments. |
| LIVE-LOOKUP-020 | CAP-FORMAT-LATEX, CAP-MEANING, CAP-CONTEXT-ENVIRONMENT, CAP-CONTEXT-BEFORE, CAP-CONTEXT-AFTER, CAP-CONTEXT-ORDER | Mixed context order | All available | Exact equality with order-sensitive before actions, an environment, and post-probe cleanup. |
| LIVE-LOOKUP-021 | CAP-FORMAT-LATEX, CAP-VALUE, CAP-CLASS-OPTIONS | Class options | All available | Exact `\textwidth` equality with the `11pt` class option. |
| LIVE-LOOKUP-022 | CAP-FORMAT-LATEX, CAP-MEANING, CAP-CONTEXT-BEFORE, CAP-DEFINITION-FUTURELET | Future alias | All available | Exact equality for a `\futurelet` alias created by before code. |
| LIVE-LOOKUP-023 | CAP-FORMAT-LATEX, CAP-MEANING, CAP-PACKAGE, CAP-PACKAGE-OPTIONS | Package option | All available | Exact equality for two package options; the final value also proves the caller order. |
| LIVE-LOOKUP-024 | CAP-FORMAT-LATEX, CAP-MEANING, CAP-PACKAGE, CAP-PACKAGE-OPTIONS | Ordered packages | All available | Exact equality with two ordered packages and options; the final value also proves the caller order. |
| LIVE-LOOKUP-025 | CAP-FORMAT-PLAIN, CAP-MEANING, CAP-PLAIN-INPUT | Plain input | All available | Exact equality after loading a plain-TeX file. |
| LIVE-LOOKUP-026 | CAP-FORMAT-LATEX, CAP-MEANING, CAP-ENVIRONMENT-ENDPOINTS | Environment start | All available | Exact equality between explicit `\quote` and `--Environment quote`. |
| LIVE-LOOKUP-027 | CAP-FORMAT-LATEX, CAP-MEANING, CAP-ENVIRONMENT-ENDPOINTS | Environment end | All available | Exact equality between explicit `\endquote` and `--Environment quote`. |
| LIVE-LOOKUP-028 | CAP-FORMAT-LATEX, CAP-MEANING, CAP-PGF-KEYS | PGF common handler | All available | Exact equality for the `/.@cmd` handler spelling. |
| LIVE-LOOKUP-029 | CAP-FORMAT-LATEX, CAP-MEANING, CAP-PGF-KEYS | PGF exact handler | All available | Exact equality for the exact handler spelling. |
| LIVE-CLASS-001 | CAP-FORMAT-LATEX, CAP-MEANING, CAP-CLASS, CAP-CLASS-OPTIONS | Class option order | All available | Exact equality for two class options; the final value also proves the caller order. |
| LIVE-CONTEXT-001 | CAP-FORMAT-LATEX, CAP-MEANING, CAP-CONTEXT-ENVIRONMENT, CAP-CONTEXT-NESTED, CAP-CONTEXT-ORDER | Environment close order | All available | Exact equality with nested environments whose outer end fails unless the inner environment closes first. |
| LIVE-DEFINITION-001 | CAP-FORMAT-LATEX, CAP-MEANING, CAP-DEFINITION-DIRECT | Direct definition | All available | Exact meaning equality for `\def`. |
| LIVE-DEFINITION-002 | CAP-FORMAT-LATEX, CAP-MEANING, CAP-DEFINITION-LET | Alias definition | All available | Exact meaning equality for a `\let`. |
| LIVE-DEFINITION-003 | CAP-FORMAT-LATEX, CAP-MEANING, CAP-DEFINITION-GLOBAL | Global definition | All available | Exact meaning equality for a `\global\def`. |
| LIVE-DEFINITION-004 | CAP-FORMAT-LATEX, CAP-MEANING, CAP-DEFINITION-CSNAME | Literal `\csname` | All available | Exact meaning equality for a literal `\csname` declaration. |
| LIVE-DEFINITION-005 | CAP-FORMAT-LATEX, CAP-MEANING, CAP-DEFINITION-ENVIRONMENT | Environment start | All available | Exact meaning equality for a generated environment start. |
| LIVE-DEFINITION-006 | CAP-FORMAT-LATEX, CAP-MEANING, CAP-DEFINITION-ENVIRONMENT | Environment end | All available | Exact meaning equality for a generated environment end. |
| LIVE-DEFINITION-007 | CAP-FORMAT-LATEX, CAP-MEANING, CAP-DEFINITION-ROBUST | Robust command | All available | Exact meaning equality for `\DeclareRobustCommand`; source discovery is anchored to its declaration. |
| LIVE-DEFINITION-008 | CAP-FORMAT-LATEX, CAP-MEANING, CAP-DEFINITION-PROTECTED | Protected definition | All available | Exact meaning equality for a protected definition. |
| LIVE-DEFINITION-009 | CAP-FORMAT-LATEX, CAP-MEANING, CAP-DEFINITION-LONG | Long definition | All available | Exact meaning equality for a 500-character body. |
| LIVE-DEFINITION-010 | CAP-FORMAT-LATEX, CAP-MEANING, CAP-DEFINITION-PREAMBLE-ONLY, CAP-CONTEXT-PREAMBLE | Preamble-only definition | All available | Exact equality before and after `\begin{document}`. |
| LIVE-LOCATION-001 | CAP-FORMAT-LATEX, CAP-ORIGIN | Exact origin | All available | Exact full-path equality with `texdef --Find`. |
| LIVE-LOCATION-002 | CAP-FORMAT-LATEX, CAP-SOURCE | Exact source | All available | Exact file-name, line, and excerpt equality. |
| LIVE-LOCATION-003 | CAP-FORMAT-LATEX, CAP-SOURCE, CAP-DEFINITION-LONG | Multiline source | All available | Exact multiline excerpt equality. |
| LIVE-LOCATION-004 | CAP-FORMAT-LATEX, CAP-SOURCE, CAP-DEFINITION-REDEFINITION | First definition | All available | Exact equality with the first definition after redefinition. |
| LIVE-FAILURE-001 | CAP-FORMAT-LATEX, CAP-MEANING, CAP-MISSING-ASSET | Direct missing dependency | All available | Typed `MISSING_ASSET` and the same missing file name as `texdef`. |
| LIVE-FAILURE-002 | CAP-FORMAT-LATEX, CAP-MEANING, CAP-MISSING-ASSET | Transitive missing dependency | All available | Typed `MISSING_ASSET` and the same missing file name as `texdef`. |
| LIVE-EXTENSION-001 | CAP-FORMAT-PLAIN, CAP-MEANING, CAP-VALUE, CAP-EXTENSION-DIRECT-REGISTER | Direct numeric register | All available | Exact expected register meanings and values; `texdef` is checked for its missing-value diagnostic. |
| LIVE-EXTENSION-002 | CAP-FORMAT-PLAIN, CAP-MEANING, CAP-EXTENSION-DIRECT-REGISTER | Out-of-range register | All available | The spelling remains an ordinary undefined name. |
| LIVE-REGISTER-001 | CAP-FORMAT-LATEX, CAP-VALUE, CAP-REGISTER-ALIASES | Allocated register aliases | All available | Exact equality for allocated count, dimen, skip, muskip, and character aliases. |
| LIVE-FORMAT-001 | CAP-FORMAT-DEVELOPMENT, CAP-SOURCE | Development format | All available | Exact source equality against the corresponding `texdef` development format. |

## Residual boundaries

The ledger does not claim exhaustive parity with every installed TeX Live
version, package, or dynamically generated definition mechanism. In
particular:

- Catcode-sensitive LaTeX3 control-sequence names cannot be portably named by
  the current control-sequence query model.
- The external PGF modes do not provide the contract's structured PGF
  origin and source facts.
- Environment endpoint source lookup can follow alias chains and is not
  always a two-block answer.
- `texdef`'s human-readable output, editor integration, and option-parser
  quirks are not part of the typed library contract.
- Exact opaque TeX argv elements are not claimed for the transitional backend.
- ConTeXt is supported only by the first-party engine backend with LuaMetaTeX;
  the transitional backend rejects it. ConTeXt product and component
  dependencies, source discovery, and metadata are supported by the engine
  backend; preloaded ConTeXt provenance requires an exact declaration in the
  loaded format sources, and primitives and generated commands without a
  locatable declaration remain `NOT_FOUND`.

These boundaries are explicit so that the project can claim **verified parity
for the listed contract**, not unrestricted feature-for-feature parity with
the entire `texdef` command-line interface.
