# Changelog

All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

### Fixed

* Interactive REPL line errors now render only Clikt's diagnostic without launcher `Usage:` blocks, preserving error styling and Clikt parsing semantics.

## [0.24.3] - 2026-12-22

### Fixed

* Persistent inspection and probe cache key/schema markers were bumped so cached source-location answers and source indexes from older builds are invalidated after the nested-definition and texdef source fixes.

## [0.24.2] - 2026-12-22

### Changed

* Interactive source context now marks the defining line with `▸` when Unicode glyphs are available, retaining `>` as the ASCII fallback.

### Fixed

* The engine source scanner now ignores definitions nested inside another definition's replacement body, so LaTeX kernel lookups locate the active top-level declaration instead of local temporary redefinitions.
* The transitional `texdef` backend now reports a headerless meaning-only source answer as `NOT_FOUND` instead of exposing the macro meaning as a source excerpt.
* Interactive source context panels wrap long source lines with their line-number gutter preserved on continuation lines instead of letting wrapped text spill into the gutter.

## [0.24.1] - 2026-12-22

### Changed

* Simplified the Gradle build configuration without changing published artifacts or targets: duplicate repository declarations and redundant Maven publication wiring were removed, the custom target-version wrapper was replaced with direct compatibility properties, and Kotlin Multiplatform test configuration was consolidated.

## [0.24.0] - 2026-12-22

### Added

* Terminal presentation and the shared REPL line editor now measure visible terminal columns for Unicode grapheme clusters, keeping wide, combining, emoji, flag, and joined sequences intact through wrapping, cursor placement, editing, transpose, and word operations.

### Changed

* Updated JNA from 5.14.0 to 5.19.1 for the JVM CLI's Windows console codepage integration, and replaced the configurable GitLab group and project identifiers in `gradle.properties` with fixed build-script constants.
* `cache status` documentation now defines `available` as a resolved nonblank default cache root; writability and lock failures continue to degrade safely at operation time without changing reported availability.
* Cache file stamps now anchor relative dependency candidates to the writing invocation's working directory and store absolute paths, so validation no longer depends on the reading process's working directory.
* The CLI flushes and cancels background probe-cache workers deterministically when an invocation ends; late probe stores are written synchronously instead of being dropped with the cancelled scope.

### Fixed

* CLI argument preprocessing now preserves option values verbatim when they resemble package, module, or environment flags, including separated values of `--tex-option` and `--editor-argument`.
* Native POSIX REPL raw mode now saves and restores the complete terminal settings, including `VMIN` and `VTIME`; the native Windows REPL enables and restores virtual-terminal input and output processing and falls back to the plain line reader when unsupported.
* Corrected `TreasureMapInspectionCache.prune()` documentation to match its schema, key/payload, and file-stamp cleanup behavior.

## [0.23.0] - 2026-12-21

### Added

* Interactive `cartouche repl` line editing and in-memory history in the shared KMP CLI. Left/right arrows and Home/End move the cursor, Backspace/Delete and common line-editing controls edit the current line, and Up/Down walk up to 100 submitted non-empty lines with consecutive duplicate suppression and draft preservation. History is session-local and never persisted, Tab completion is not provided, raw terminal mode is restored on every exit path, and piped, redirected, or scripted REPL sessions keep their existing headless behavior.

## [0.22.0] - 2026-12-21

### Changed

* Direct `Query.Value` engine inspections now use one combined document that emits the meaning frame, guards value expansion with a TeX-side classifier for scalar parameters, numeric registers, and character definitions, and emits the value frame only when the guard confirms safety. This removes one engine process launch for guarded direct value queries. Supported meanings outside the guard, including constant dimensions and aliases to scalar parameters, keep a focused value-document fallback; `Query.Inspect`, protocol validation, failure kinds, cache keys, and public surfaces are unchanged.

## [0.21.0] - 2026-12-21

### Added

* Optional `InspectionBackend.resolvedStampPaths` handoff so backends can supply resolved host paths for cache invalidation without changing query answers.

### Fixed

* `TreasureMapInspectionCache` entries now stamp resolved dependency, format, and source paths supplied by the backend in addition to best-effort relative candidates and recovered result files. The first-party engine reuses its existing asset inventory without extra processes; the transitional `texdef` backend performs one best-effort batched `kpsewhich` lookup and degrades safely when unavailable. Cache key and TreasureMap schema markers are bumped so older entries without resolved stamps are invalidated.

## [0.20.0] - 2026-12-21

### Added

* Interactive terminal REPL banner and `cartouche> ` prompt, `help`, `?`, `help COMMAND`, and concise error formatting when both standard input and standard output are terminals; piped, redirected, and scripted REPL sessions stay silent and unchanged.
* Interactive source context in source panels and source facts showing two lines before and three lines after the defining line, marking the defining line with `>`, and using `...` for truncated surroundings; reads are cached and bounded, unavailable or oversized files fall back to the exact backend excerpt, and non-interactive text, JSON, `SourceExcerpt`, `definitions --detail full`, and `texdef` parity remain unchanged.

### Changed

* This is a breaking change: `FactResult.NotApplicable` is added to the public result model, and `inspect` reports a defined control sequence without a value as a not-applicable value fact and succeeds with exit code `0`, while a direct `value` query remains a `NOT_FOUND` failure with exit code `1`; text output uses `not applicable (MESSAGE)`, JSON adds status `not-applicable`, cache encoding adds a fact tag, and the cache key and TreasureMap schema markers are bumped so stale cached inspect answers are invalidated.
* `cache status`, `cache clear`, and `cache prune` now resolve the configured default cache directory instead of treating the provider-backed default cache as unavailable.
* `cache status` text output now appends a decimal human-readable disk size above 10,000 bytes, such as `bytes: 5746474 (5.75 MB)`, while JSON keeps the raw byte count.
* Path-aware interactive wrapping prefers `/` and `\` break points and keeps `file:line` together when it fits, while preserving continuation markers and structured panel/table wrapping.

## [0.19.0] - 2026-12-21

### Added

* Global `--wrap auto|always|never` policy for hanging-indent wrapping of long simple `meaning`, `value`, and `origin` results, with display-inserted wraps marked by `↵` (or `...` when Unicode glyphs are unavailable) and `--no-wrap-marker` to suppress continuation markers without disabling wrapping.
* Opt-in live CLI tests for the transitional `texdef` backend covering definitions rendering and inspect width limits.

### Changed

* Plain-TeX source lookup now searches preloaded format sources before selected inputs, recorder files, and caller-context code, matching format-first load and first-definition semantics.
* Component metadata validation diagnostics now name the required target (`LaTeX` or `ConTeXt`), and `edit` validates editor configuration before backend execution.
* CLI requests using `texdef` with a ConTeXt target are rejected before backend probing.
* Definition catalogs omit names that cannot be represented by `ControlSequence` instead of failing the whole catalog; the transitional backend therefore skips names such as `\\acute` while the engine applies the same portability filter.

### Fixed

* Inspection cache keys now include the session's temporary directory, with the cache key schema marker bumped to prevent stale reuse across differing sessions.
* Invocation memoization now respects composite fact cache policy, shares in-flight work safely within an execution scope, and handles cancellation without leaking waiters.
* Batched `kpsewhich` parsing now handles blank lines, newer TeX Live output, and legacy output with per-file fallback.
* Interactive panels and ruled definition tables now wrap long content within the width cap, preserve continuation indentation, keep ANSI styles and hyperlinks balanced, and avoid truncating table columns.
* Interactive semantic failures now render once inside result panels on `stdout` without a duplicate diagnostic panel on `stderr`.

## [0.18.1] - 2026-12-21

### Fixed

* Cached inspection results now apply the documented cache policy to composite results: only deterministic `NOT_FOUND` fact failures are cacheable, while compile, tool, missing-asset, and malformed-output fact failures are not cached.
* `components --help` now exposes only component-selection options; `--context`, `--tex-option`, and `--temporary-directory` remain usage errors without being advertised.
* Nested `repl` help inside a REPL line no longer advertises the `repl` command, while invoking `repl` inside a REPL remains a usage error.
* Corrected the `Kpathsea` spelling in the CLI documentation.

## [0.18.0] - 2026-12-21

### Added

* Top-level line-oriented `repl` command that reads strict UTF-8 lines from standard input and executes each line as a fresh invocation of the existing command tree, reusing existing output, diagnostics, and exit behavior. Blank lines are ignored, `exit` and `quit` stop the session, failures do not stop later lines, final exit codes use the existing batch precedence, and nested `repl` or `request -` lines are usage errors.
* Platform REPL line input for JVM, POSIX, and Windows with shared strict UTF-8 line decoding and CRLF/LF handling, plus unit, JVM, and CLI smoke coverage for piped REPL input and malformed UTF-8 input.

### Changed

* CLI documentation and the README describe the `repl` command and were tightened to current-state behavior: removed references to absent historical options and Homeport implementation details, and restructured the README command-line section into concise tables and subsections. Public API and request-document schema remain unchanged.

## [0.17.0] - 2026-12-21

### Added

* `definitions --search PATTERN` and `--search-mode literal|regex` for CLI catalog filtering. Literal matching is a case-insensitive substring match on canonical control-sequence names; regex matching uses Kotlin regular-expression syntax, is case-sensitive unless the pattern sets flags, and matches substrings unless anchored. Filtering preserves catalog ordering, omits files with no matches, and returns a successful empty catalog when nothing matches.
* Top-level `components` command reporting declared, validated target and component selections in stable text, schema-v1 JSON mirroring the session selection shape, and interactive panels, with no backend execution or path resolution. Non-component session options are usage errors.

### Changed

* `Query.Inspect` on the first-party engine backend now reuses the meaning result when classifying a value and shares one origin/source discovery execution, reducing engine launches while preserving results, fallbacks, and failure semantics.
* Documentation was overhauled into current-state living docs without release versions, release history, roadmaps, or internal release-process details. The README is API-first with Mermaid diagrams, upgrade/build/distribution sections were removed, en dashes and bold inline code were eliminated, and stale plain-TeX origin/source statements were corrected.
* CLI smoke scripts verify the new `components` command help and output.

## [0.16.0] - 2026-12-21

### Added

* `TreasureMapProbeCache.prepare()`, an opt-in operation that opens the probe database read-write once to create or verify it without writing an entry, clearing, pruning, deleting, or self-healing, and reports failure on locked, corrupt, or I/O-invalid caches.
* Opt-in engine profiling task `:cartouche-benchmarks:engineProfile` reporting backend phase timings, external process launches, and persistent probe-cache loads, hits, and stores.
* Expanded CLI benchmark scenarios for `value`, `inspect`, and LaTeX `origin`/`source`, configurable hyperfine warmup/run counts, and a TeX-free JVM regression test proving warm engine availability reuses persisted probes without subprocesses.

### Changed

* Engine executable discovery and `--version` probing now share one validated `executable-version` probe record per executable and invocation directory, reducing persistent probe-cache loads and stores without changing public cache APIs or cache semantics.
* CLI default cache, backend, presentation, request-loader, and editor-launcher wiring is initialized lazily; `--version` reports the compiled version before constructing the full command graph while help, output, and exit behavior remain unchanged.
* Native engine file I/O now uses bulk byte-buffer reads and writes instead of boxed per-byte lists, and definition scanning avoids repeated substring copies and builds excerpts only for requested matches, cutting native and JVM source-scanning overhead without changing query results.
* LaTeX and plain file requirements now share one batched `kpsewhich` process per invocation while preserving per-file probe keys, missing-asset ordering, and negative outcomes; ConTeXt source resolution reuses the already-resolved `kpsewhich` path instead of probing it separately.
* Parsed source-definition indexes for unchanged files are persisted in the positive probe cache and reused across invocations, with malformed entries rejected and rebuilt; scanner line lookup now uses binary search.
* Persisted source-definition indexes are bounded to 256 KiB, validated against the current source line count, and rebuilt rather than stored when malformed or oversized; source changes and deletions still invalidate fresh indexes through file stamps.
* CLI engine invocations prepare a cold probe cache on a background worker, queue probe stores, and drain them on a background writer without overlapping the single-writer claim; the invocation joins preparation and persisting before returning or reporting a failure, without changing commands, output, or exit codes.

## [0.15.1] - 2026-12-20

### Fixed

* Native macOS CLI distribution archives now contain only the executable at `bin/cartouche`, excluding Kotlin/Native `.dSYM` debug bundles.
* Native Windows CLI standard-input request loading now treats broken-pipe and handle-EOF results as end-of-stream, so piped request documents are decoded and processed instead of failing with exit code `3`.
* CLI JVM tests now use Windows-safe input paths and editor launch commands, and the default terminal encoding assertion no longer assumes Unicode support on every platform.
* Native archive verification strips CRLF output from the Windows `jar` tool, and native Windows tests cover request-file loading and editor launch/status handling.

## [0.15.0] - 2026-12-20

### Added

* Native Cartouche CLI executables and distribution ZIPs for Linux x64, Linux ARM64, macOS ARM64, and Windows x64, built through `linuxX64DistZip`, `linuxArm64DistZip`, `macosArm64DistZip`, and `mingwX64DistZip` alongside the unchanged JVM ZIP `cartouche-<version>-jvm.zip`.
* Native platform implementations for strict UTF-8 request file and standard-input loading, editor launch and exit-status mapping, environment access, generated distribution version, terminal encoding policy, and coroutine-based progress animation.
* CI native archive verification and Linux x64 native CLI smoke checks, plus native platform and POSIX tests covering request loading, editor status, environment access, and version/presentation wiring.

### Changed

* `cartouche-cli` command, request, rendering, presentation, and entry contracts now live in shared Kotlin Multiplatform sources; the JVM keeps JNA-backed Windows UTF-8 stream adaptation and native builds use host byte/editor/encoding seams.
* Clikt and Mordant are upgraded to 5.2.1 and 3.1.1 respectively so their native artifacts link cleanly together.
* The tested JVM distribution ZIP remains the only CLI archive published to the GitLab Generic Package registry; native ZIPs remain non-Maven build artifacts and local distributions.

## [0.14.0] - 2026-12-20

### Added

* `EngineProbeCache`, a backend-facing port for positive host probe facts, with `TreasureMapProbeCache` persisted as a separate `probes` collection in the shared Homeport/TreasureMap cache root using schema marker `cartouche-engine-probe/1`.
* Positive probe caching for executable resolution, version probes, individual `kpsewhich` lookups, and complete ConTeXt source-lookup batches, with relevant environment snapshots and file stamps; negative outcomes are never stored.
* Cached executable, version, and Kpathsea facts revalidate executable/tool identity, resolved-path readability, and target-path readability before reuse.
* CLI `cache status`, `cache clear`, and `cache prune` account for both inspection and probe collections while reporting the shared root's disk size.

### Changed

* `TeXEngineBackend` constructor forms accept an optional `EngineProbeCache`, and the CLI wires `TreasureMapProbeCache` for engine-backend plans without adding flags or options.
* `cartouche-cache` now depends on `cartouche-engine` to implement `EngineProbeCache`; existing inspection cache APIs and shared-root collection isolation remain intact.

## [0.13.0] - 2026-12-20

### Added

* `TreasureMapInspectionCache`, a persistent `cartouche-cache` store with schema and backend-version markers, file-stamp invalidation, read-only lookups, single-writer claims, corruption self-healing, graceful uncached fallback, pruning, clearing, and disk-size reporting.
* Default CLI persistent cache rooted through Homeport at `Homeport.app("cartouche", namespace = "IoT").cache("v1")`, with `CachedInspectionBackend` supplying backend version markers.
* CLI `cache status`, `cache clear`, and `cache prune` commands with text/JSON output and stderr-only progress that follows the existing progress, animation, color, and Unicode policies.

### Changed

* The CLI enables persistent caching by default and reuses one backend instance per invocation; existing `cartouche-cache` memory and file cache APIs remain intact.
* Documentation, CLI smoke tests, and benchmark scripts now use the Homeport cache root instead of a cache-directory flag.

### Removed

* The CLI `--cache-directory` option.

## [0.12.0] - 2026-12-20

### Added

* ConTeXt `ProductDependency` and `ComponentDependency` types, `ContextScope.product` and `ContextScope.component` DSL helpers, CLI `--product` and `--component` options, and schema-v1 request-document dependency kinds.
* ConTeXt product and component asset resolution, generated-document loading, origin and source discovery, and selected-component definition catalogs through the first-party engine backend.
* `ComponentKind.PRODUCT` and `ComponentKind.COMPONENT`, generalized `Query.ComponentMetadata` target validation, `ContextScope.componentMetadata`, and CLI `metadata product` / `metadata component` commands.
* ConTeXt metadata parsing from exact `\startproduct` and `\startcomponent` declarations with `NOT_FOUND` and `MALFORMED_OUTPUT` distinctions.
* Corpus coverage for ConTeXt products and components, plus cache-key and renderer support for the new dependencies and metadata kinds.

## [0.11.0] - 2026-12-19

### Added

* Plain-TeX origin and source lookup through the first-party engine backend, with `TeXTarget.Plain` implementing `SourceCapable`, plain scope/DSL `origin` and `source` helpers, and plain `inspect`/`environment` origin and source facts.
* Plain source discovery from selected inputs, recorder/load-order sources, caller context code, and preloaded `plain.tex` plus an optional engine format source with strict provenance; primitives and unlocatable generated definitions remain `NOT_FOUND`.
* CLI and request-document acceptance of plain-teX origin and source queries with `--backend engine`; the transitional `texdef` backend explicitly reports plain origin/source as unsupported without running the external tool.
* Corpus coverage for plain origin and source on pdfTeX, LuaTeX, and XeTeX.

## [0.10.0] - 2026-12-19

### Added

* Engine performance foundation: one backend instance is reused between availability checks and execution; executable version probes, immutable session asset resolutions, and Kpathsea lookups are memoized per invocation without sharing TeX state.
* CLI per-invocation exact-key query memoization with in-flight deduplication for deterministic successful and `NOT_FOUND` results; distinct sessions/queries remain isolated, and process failures are never cached.
* Future roadmap entries for Plain TeX origin/source, ConTeXt component metadata, CLI discovery, native CLI distribution, a TreasureMap-backed persistent cache with Homeport, and a broad code/design audit.

### Changed

* Blocking `--jobs` query tasks now run on the IO dispatcher while preserving the bounded semaphore and deterministic report order.
* Engine queries continue to use one isolated generated TeX document per independent query and probe; value queries retain their two-document meaning/value separation.

## [0.9.0] - 2026-12-19

### Added

* Global `--unicode auto|always|never` option with an encoding-aware terminal policy, Unicode/ASCII glyph fallbacks, and Arara-style Windows UTF-8 stream adaptation behind a `TERM` claim.
* Central glyph registry for meaning arrows, braille progress spinner frames, rounded panels, rules, quote bars, and semantic status markers.
* Interactive rounded key/value panels for `version`, `capabilities`, `metadata package`/`class`, and `inspect`; source panels for `source` and `pgf resolve`; begin/end environment endpoint panels; and ruled multi-column definition-catalog tables.
* Interactive status glyphs, clickable file paths, multi-result headings, compact failure diagnostic panels on stderr, and delayed braille spinner frames.
* Progress messages report the plan count when an invocation spans multiple request plans.

### Changed

* Interactive key/value output now uses borderless rounded outer panels with a title instead of grid tables; non-interactive text and JSON remain stable.
* `meaning` uses `→` in interactive Unicode text and keeps `->` in ASCII/non-interactive output; literal `->` inside meanings and source excerpts is untouched.
* Interactive `inspect`, `source`, `environment`, `pgf resolve`, and `definitions` text uses structured panels or ruled tables while preserving stable plain-text and JSON payloads and exit codes.

## [0.8.0] - 2026-12-19

### Added

* Global `--progress auto|always|never` and `--animation auto|always|never` options with stderr-only progress, scoped animation cleanup, and automatic degradation in pipes and redirected streams.
* Optional Mordant-backed rich terminal presentation: colour styling for human text, interactive key/value tables, and clean separation of colour, progress, animation, and output-format policies.
* `completion bash|zsh|fish` subcommand backed by Clikt's completion generator.

### Changed

* `--color auto` now detects terminal colour support through Mordant, honors `NO_COLOR` and `CLICOLOR_FORCE`, and leaves JSON output and non-interactive text payloads unchanged.
* Interactive `capabilities` and `version` text output uses key/value tables; non-interactive text retains the stable plain key/value form.

## [0.7.0] - 2026-12-19

### Added

* Preloaded ConTeXt base-format origin and source resolution through the running LMTX format log, with strict exact-provenance fallback after selected, dynamic, and caller-context sources.
* Scanner support for ConTeXt definition modifiers, allocators, installer-generated command handlers, head, framed, framed-text, and alternative-style declarations, with live LMTX coverage for preloaded definitions and strict `NOT_FOUND` cases.

### Changed

* ConTeXt `Origin`, `Source`, `Inspect`, and `EnvironmentEndpoints` now report preloaded base-format facts when an exact declaration is locatable instead of unconditionally returning `NOT_FOUND`; CLI origin, source, and request queries gain the same facts without public surface changes.
* Cache keys use schema version 2 so cached ConTeXt failures from earlier releases are not reused.

## [0.6.0] - 2026-12-19

### Added

* New published `cartouche-cache` module with `InspectionCacheKey`, the backend-neutral `InspectionCache` port, `CachedInspectionBackend`, `InMemoryInspectionCache`, and `FileInspectionCache`; deterministic keys, TTL and byte-budget bounds, checksummed entries, atomic file replacement, explicit invalidation, concurrent access safety, and failure-to-miss behavior.
* CLI global `--jobs N` option (default `1`) for bounded coroutine-based parallel inspections across plans, preserving report order, diagnostics, and failure/exit-code behavior.
* CLI global `--cache-directory DIRECTORY` option enabling the persistent file cache, including edit and request-plan execution.
* Non-published JMH benchmark module (`cartouche-benchmarks`) and reproducible `hyperfine` CLI benchmark script (`scripts/benchmarks/cli.sh`).
* Opt-in live LMTX test for dynamically loaded ConTeXt source files resolved through system `TEXMF`/Kpathsea.

### Changed

* CLI execution supports deterministic parallel query scheduling while keeping text and JSON output stable and non-interleaved.
* The package family publishes `org.islandoftex:cartouche-cache` in addition to the existing façade, API, engine, and transitional-backend modules.
* The bounded `0.6.0` preloaded ConTeXt base-format spike confirmed that current LMTX interface metadata does not reliably provide declaration lines for generated commands; preloaded source attribution remains a focused follow-up.

## [0.5.0] - 2026-12-19

### Added

* `TeXTarget.SourceCapable`, implemented by `TeXTarget.LaTeX` and `TeXTarget.Context` but not `TeXTarget.Plain`, and `Query.Origin`/`Query.Source` support for source-capable targets while preserving compile-time and runtime plain-TeX rejection.
* ConTeXt origin and source discovery for selected modules and environment files, caller-provided context code, and dynamically loaded LMTX source files reported in load order; ConTeXt environment endpoints now include available origin and source facts.
* `origin` and `source` helpers on `ContextScope` and its DSL implementation.
* ConTeXt `origin`, `source`, and `edit` CLI support, schema-v1 request-document acceptance for ConTeXt source-capable queries, and ConTeXt session catalogs that include dynamically loaded source files.

### Changed

* ConTeXt `Inspect` and `EnvironmentEndpoints` results report origin and source facts instead of `FactResult.Unsupported`; definitions outside tracked ConTeXt sources, including deferred preloaded base-format definitions, report `NOT_FOUND` while other composite facts remain available.
* `Query.Origin` and `Query.Source` no longer require a LaTeX target and report `requiresLaTeX = false`; PGF-key and component-metadata queries remain LaTeX-only, and the transitional `texdef` backend continues to reject ConTeXt.

## [0.4.0] - 2026-12-19

### Added

* ConTeXt as a first-class target through `TeXFormat.CONTEXT`, `TeXEngine.LUAMETATEX`, and `TeXTarget.Context` defaulting to LuaMetaTeX; plain TeX and LaTeX reject LuaMetaTeX, and ConTeXt rejects other engines.
* `ContextInspectionScope`, `ContextScope`, the `Cartouche.forConTeXt()` facade entry point, and the DSL `context { ... }` block.
* `ModuleDependency` and `EnvironmentFileDependency` for ConTeXt modules loaded with `\usemodule` and environment files loaded with `\environment`; environment contexts map to `\start...`/`\stop...` control sequences.
* First-party ConTeXt/LMTX support in `TeXEngineBackend`: `context` execution with `--batchmode --once --jobname=...` and optional `--recorder`, Kpathsea module and environment-file resolution without a format requirement, ConTeXt document generation, protocol parsing with ConTeXt status prefixes, LMTX constant-dimension value classification, ConTeXt compile diagnostics, and cleanup including `.tuc`/`.tuo` artifacts.
* Common ConTeXt queries (`Inspect`, `Meaning`, `Value`, `EnvironmentEndpoints`, and `DefinitionCatalog`); environment endpoints resolve `\start<name>`/`\stop<name>`, while origin and source facts remain unsupported.
* CLI support for `--target context`, `--engine luametatex`, `--module`, and `--environment-file`, including Context JSON request-document decoding and module/environment-file dependency rendering.
* Opt-in live LMTX engine and CLI contract tests, plus updated documentation and compiled examples for the `0.4.0` surface.

### Changed

* The transitional `texdef` backend now rejects ConTeXt targets with `InvalidRequestException` and never switches backends silently; ConTeXt requires the first-party engine backend with LuaMetaTeX.
* ConTeXt sessions reject LaTeX document classes, packages, plain inputs, and LaTeX-only contexts; LaTeX-only commands (`origin`, `source`, `pgf resolve`, `metadata`, and `edit`) remain LaTeX-only.
* Definition catalogs include selected ConTeXt modules and environment files and session context definitions, and ConTeXt origin/source remains deferred alongside ConTeXt products and components.

## [0.3.0] - 2026-12-19

### Breaking changes

* The fluent façade is now target-scoped at compile time: `Cartouche.forPlainTeX()` returns `PlainTeXInspectionScope` and `Cartouche.forLaTeX()` returns `LaTeXInspectionScope`, both implementing `InspectionScope<T>`.
* `Query<in T>`, `InspectionContext<in T>`, and `TeXDependency<in T>` now carry target requirements, so target-incompatible dependencies, contexts, classes, and queries are rejected by the compiler instead of only by runtime validation.
* LaTeX-only fluent operations such as `withClass` are present only on `LaTeXInspectionScope`; invalid target combinations that used to compile and throw `InvalidRequestException` no longer compile.

### Added

* Explicit target-specific fluent scopes `PlainTeXInspectionScope` and `LaTeXInspectionScope`, with covariant `with*` return types and a typed `target` property.
* Target-scoped API coverage and compiled examples for the fluent, DSL, dependency, context, query, report, process-runner, and backend-SPI surfaces.
* The shared backend-neutral `InspectionSession` remains runtime-validated for direct backend/SPI callers and request documents.

### Changed

* The target-scoped DSL receiver names `PlainTeXScope` and `LaTeXScope` remain unchanged; fluent and DSL scopes now share the same target-parameterized domain vocabulary.
* Documentation and examples were expanded across the API surface and updated for the target-scoped fluent API.
* Roadmap alignment: `0.3.0` is the target-scoped fluent API, `0.4.0` is ConTeXt support, and later cache, concurrency, benchmark, rich-terminal, and shell-completion work is planned for `0.5.0` and beyond.

## [0.2.0] - 2026-12-19

### Added

* A modern JVM command-line interface in the non-published `cartouche-cli` module, providing `inspect`, `meaning`, `value`, `origin`, `source`, `definitions`, `environment`, `pgf resolve`, `metadata package`, `metadata class`, `request`, `capabilities`, `version`, and `edit` commands.
* `--backend texdef|engine` selection, ordered inspection-session options, `--temporary-directory`, ordered contexts, and exact TeX option preservation through the public `Cartouche` façade.
* Strict schema-v1 JSON request documents with ordered plans, per-plan backend selection, bounded nesting, duplicate-member rejection, and strict UTF-8 validation.
* Stable plain-text and versioned JSON output for inspection reports, `capabilities`, and `version`, together with the documented exit-code precedence and diagnostic summaries.
* A portable `cartouche-<version>-jvm.zip` JVM distribution built by `:cartouche-cli:jvmDistZip`, containing the `bin/cartouche` launcher and a self-contained runnable `cartouche-with-deps-<version>.jar`, smoke-tested on Java 21 and Java 11, and published through the GitLab Generic Package registry as package `cartouche-cli` without Maven publication.
* Normative command-line contract documentation in `docs/cli.md`.

## [0.1.0] - 2026-12-18

### Added

* Initial unified `InspectionSession` -> `Query` -> `QueryResult` API with target-scoped DSL, Plain TeX and LaTeX support, the transitional `texdef` backend, and the first-party TeX-engine backend.

[Unreleased]: https://gitlab.com/islandoftex/libraries/cartouche/compare/v0.24.3...main
[0.24.3]: https://gitlab.com/islandoftex/libraries/cartouche/-/tags/v0.24.3
[0.24.2]: https://gitlab.com/islandoftex/libraries/cartouche/-/tags/v0.24.2
[0.24.1]: https://gitlab.com/islandoftex/libraries/cartouche/-/tags/v0.24.1
[0.24.0]: https://gitlab.com/islandoftex/libraries/cartouche/-/tags/v0.24.0
[0.23.0]: https://gitlab.com/islandoftex/libraries/cartouche/-/tags/v0.23.0
[0.22.0]: https://gitlab.com/islandoftex/libraries/cartouche/-/tags/v0.22.0
[0.21.0]: https://gitlab.com/islandoftex/libraries/cartouche/-/tags/v0.21.0
[0.20.0]: https://gitlab.com/islandoftex/libraries/cartouche/-/tags/v0.20.0
[0.19.0]: https://gitlab.com/islandoftex/libraries/cartouche/-/tags/v0.19.0
[0.18.1]: https://gitlab.com/islandoftex/libraries/cartouche/-/tags/v0.18.1
[0.18.0]: https://gitlab.com/islandoftex/libraries/cartouche/-/tags/v0.18.0
[0.17.0]: https://gitlab.com/islandoftex/libraries/cartouche/-/tags/v0.17.0
[0.16.0]: https://gitlab.com/islandoftex/libraries/cartouche/-/tags/v0.16.0
[0.15.1]: https://gitlab.com/islandoftex/libraries/cartouche/-/tags/v0.15.1
[0.15.0]: https://gitlab.com/islandoftex/libraries/cartouche/-/tags/v0.15.0
[0.14.0]: https://gitlab.com/islandoftex/libraries/cartouche/-/tags/v0.14.0
[0.13.0]: https://gitlab.com/islandoftex/libraries/cartouche/-/tags/v0.13.0
[0.12.0]: https://gitlab.com/islandoftex/libraries/cartouche/-/tags/v0.12.0
[0.11.0]: https://gitlab.com/islandoftex/libraries/cartouche/-/tags/v0.11.0
[0.10.0]: https://gitlab.com/islandoftex/libraries/cartouche/-/tags/v0.10.0
[0.9.0]: https://gitlab.com/islandoftex/libraries/cartouche/-/tags/v0.9.0
[0.8.0]: https://gitlab.com/islandoftex/libraries/cartouche/-/tags/v0.8.0
[0.7.0]: https://gitlab.com/islandoftex/libraries/cartouche/-/tags/v0.7.0
[0.6.0]: https://gitlab.com/islandoftex/libraries/cartouche/-/tags/v0.6.0
[0.5.0]: https://gitlab.com/islandoftex/libraries/cartouche/-/tags/v0.5.0
[0.4.0]: https://gitlab.com/islandoftex/libraries/cartouche/-/tags/v0.4.0
[0.3.0]: https://gitlab.com/islandoftex/libraries/cartouche/-/tags/v0.3.0
[0.2.0]: https://gitlab.com/islandoftex/libraries/cartouche/-/tags/v0.2.0
[0.1.0]: https://gitlab.com/islandoftex/libraries/cartouche/-/tags/v0.1.0
