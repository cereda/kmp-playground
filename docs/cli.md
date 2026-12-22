# Cartouche command-line interface

## Scope

The `cartouche` command-line interface is Cartouche's semantic CLI over the
unified `InspectionSession` / `Query` / `QueryResult` API. It provides bounded
parallel inspections, a default TreasureMap-backed persistent cache for
inspection answers and positive host probe facts, rich
terminal presentation with Unicode glyph policies, rounded panels, ruled
tables, interactive diagnostics, shell completion, engine and CLI performance
features, plain-TeX origin and source lookup through the first-party engine
backend, ConTeXt product, component, and metadata support, and JVM and native
executables. It uses Cartouche's own command, option, output, and diagnostic
vocabulary rather than reproducing the `texdef` user interface.

The `cartouche-cli` module is Kotlin Multiplatform for the JVM, Linux x64,
Linux ARM64, macOS ARM64, and Windows x64 and defines native distribution
packaging for its native targets. CI produces the JVM distribution and native
distribution ZIPs for Linux x64, Linux ARM64, and Windows x64, containing the
`cartouche` executable (or `cartouche.exe`); macOS ARM64 is compiled and
test-compiled as a Klib but is not packaged in CI. The JVM distribution
requires Java 11 or newer. The command, request, execution, rendering, and
presentation contracts live in `commonMain`; JVM entry, request-file, editor,
and Windows stream adaptation details live in `jvmMain`; shared native entry,
environment, and version details live in `nativeMain`, with POSIX
file/stdin/editor/encoding implementations in `posixMain` and Windows
file/stdin/editor/encoding implementations in `mingwMain`.

The CLI uses the public `Cartouche` façade. The default backend remains the
transitional `texdef` backend, and `--backend engine` selects Cartouche's
first-party TeX-engine backend through the same public API. ConTeXt targets
are supported only by the first-party engine backend with LuaMetaTeX; the
transitional backend rejects ConTeXt requests with a usage error and never
switches backends silently. The library remains the place for programmatic
custom-backend selection through `Cartouche.withBackend` or
`cartoucheWithBackend`.

## Command tree

```text
cartouche
├── inspect NAME...
├── meaning NAME...
├── value NAME...
├── origin NAME...
├── source NAME...
├── definitions
├── components
├── environment NAME
├── pgf
│   └── resolve PATH
├── metadata
│   ├── package NAME...
│   ├── class NAME...
│   ├── product NAME...
│   └── component NAME...
├── request FILE
├── capabilities
├── cache
│   ├── status
│   ├── clear
│   └── prune
├── version
├── repl
├── edit NAME...
└── completion bash|zsh|fish
```

Control-sequence arguments may be written with or without their leading
backslash. Cartouche canonicalizes them before execution. Multi-name commands
expand `NAME...` into ordered queries and preserve input order in the report.

## Global flags

These flags apply to the whole invocation:

```text
--backend texdef|engine     Selected backend; default: texdef
--output text|json          Output format; default: text
--color auto|always|never   Color policy; default: auto
--progress auto|always|never Progress policy on stderr; default: auto
--animation auto|always|never Progress animation policy; default: auto
--unicode auto|always|never Unicode glyph policy; default: auto
--wrap auto|always|never    Simple-result wrapping policy; default: auto
--no-wrap-marker            Hide continuation markers on wrapped simple results
--jobs N                    Maximum concurrent inspections; default: 1
--help                      Command-specific help
--version                   CLI version only
```

`cartouche --version` prints only the CLI version. The richer
`cartouche version` command reports the CLI version, backend identity and
version, availability, and selected target/engine information in text or JSON.

The default backend is `texdef`. `--backend engine` selects the first-party
TeX-engine backend. Commands never silently switch backends or expose a private
backend-specific API.

`--color` controls ANSI styling of human text output. `auto` follows Mordant's
terminal detection and honors `NO_COLOR` (disables colour) and
`CLICOLOR_FORCE` (forces colour even into a pipe); `always` forces colour and
`never` disables it. JSON output is never styled. In non-interactive text,
styling only wraps existing labels and preserves the stripped text payload;
interactive text uses the structured panels and tables described below.

`--progress` controls progress output, which is written only to `stderr`.
`auto` shows progress only for interactive text output and never for JSON;
`always` enables progress for text even when `stderr` is not a TTY; `never`
disables progress. `--animation` controls animated progress frames: `auto`
animates only on an interactive terminal, `always` forces animation when
progress is enabled, and `never` disables animation. When progress is enabled
without animation, one static progress line is written to `stderr`. Animated
progress waits briefly before the first frame so fast inspections never flash;
frames use the braille spinner `⠋⠙⠹⠸⠼⠴⠦⠧⠇⠏` with the ASCII fallback
`|/-\`. Frames are cleared on success, failure, and cancellation. Progress
never writes to `stdout`, and `--output json` stays free of progress and
styling. Progress messages include the plan count when a request contains
multiple plans, for example `Inspecting 3 queries (2 plans)...`.

`--unicode` controls decorative glyphs independently of colour, progress, and
animation. `auto` enables Unicode glyphs only for interactive text output when
`TERM` is not `dumb` and the output encoding can represent the complete glyph
vocabulary; pipes, redirected streams, JSON output, and non-Unicode encodings
degrade to ASCII. On the JVM distribution, a Windows stream behind a
Unix-style terminal claim (`TERM` set, such as mintty, MSYS, or Cygwin) is
adapted to UTF-8; an attached console borrows output code page `65001` and
restores the previous code page at exit. Native builds choose the output
encoding from the POSIX locale (`LC_ALL`, `LC_CTYPE`, `LANG`) or the Windows
console code page and degrade to ASCII when it cannot carry the vocabulary.
`always` forces Unicode glyphs, and `never` forces the ASCII fallback.

`--wrap` controls hanging-indent wrapping of long simple-result lines
(`meaning`, `value`, and `origin`) in text mode. `auto` wraps only interactive
rich text; `always` wraps text output even in a pipe; `never` keeps each simple
result on one logical line. Display-inserted wraps end with a dim accent `↵`
(or `...` when Unicode glyphs are unavailable) unless `--no-wrap-marker` is
given. Path wrapping prefers breaks after `/` or `\` and keeps `file:line`
together when that segment fits on one line. Panels and ruled tables keep
their structured wrapping, and JSON is never wrapped.

| Purpose | Unicode | ASCII fallback |
|---|---|---|
| Meaning separator arrow | `→` | `->` |
| Wrap continuation marker | `↵` | `...` |
| Progress spinner | `⠋⠙⠹⠸⠼⠴⠦⠧⠇⠏` | `\|/-\` |
| Panel corners and vertical border | `╭ ╮ ╰ ╯ │` | `+ + + + \|` |
| Horizontal rule and table rule | `─` | `-` |
| Source quote bar | `│` | `\|` |
| Defining source line marker | `▸` | `>` |
| Success / failure / partial / unsupported / not applicable | `✓` / `✗` / `⚠` / `◌` / `∅` | `+` / `x` / `!` / `-` / `-` |

In interactive text mode, the presentation is richer while non-interactive
text keeps its stable script form and JSON keeps its versioned schema:

- `version`, `capabilities`, `metadata package`, `metadata class`,
  `metadata product`, `metadata component`, and `cache` actions render as
  rounded outer panels with a title and aligned key/value rows, no inner grid.
  Long values wrap inside the panel width.
- `inspect` renders as a rounded panel with a status glyph per fact, semantic
  failure/partial tinting, clickable paths where the terminal supports ANSI
  hyperlinks, and source excerpts marked with a quote bar. A failure result
  prefixes the panel title with `✗`; a partial result with an unsupported fact
  uses `⚠`; unsupported facts use `◌`; not-applicable facts use `∅` without
  making the panel partial; and successful facts use `✓`.
- `source` renders as a titled source panel; `environment` renders begin and
  end endpoint panels; and `pgf resolve` renders a titled handler/fact panel
  with its source excerpt.
- Interactive source panels and source facts may add nearby context from the
  cited file without changing `SourceExcerpt`: when the file is readable, within
  the size bound, and still matches the recovered excerpt, they show two lines
  before and three lines after the defining line, mark the defining line with
  `▸` (or `>` in ASCII mode), and show `...` when surrounding lines are
  truncated. Long context lines
  wrap with their line-number gutter preserved on continuation lines. File
  reads are cached per file up to a bounded number of files; unavailable,
  mismatched, or oversized files fall back to the exact backend excerpt. This
  context is
  interactive presentation only and does not affect JSON, non-interactive text,
  `definitions --detail full`, or `texdef` parity.
- `definitions` renders ruled multi-column tables with only a header underline
  and closing rule, no vertical or cell grid. `FULL` includes the source
  location and excerpt in the source column.
- Multi-result batches add a subtle heading line for simple results.
- `meaning` renders the result separator as `→` when Unicode is available
  (accent-coloured when colour is enabled); literal `->` text inside meanings
  and source excerpts is never rewritten. Long simple results use hanging
  indentation under the `--wrap` policy.
- Interactive failures render once inside their result panels on `stdout`,
  with red failure panels for whole-query failures; no duplicate diagnostic
  panel is written to `stderr`. Non-interactive text keeps `failure (kind): message`
  lines and repeats diagnostic summaries on `stderr`; JSON adds no separate
  `stderr` diagnostics.

Interactive decoration never alters the stable non-interactive text payload,
JSON values, report ordering, diagnostics, or exit codes.

`--jobs N` must be a positive integer and defaults to `1`. With a larger value,
independent query tasks across all plans in the invocation run under a bounded
coroutine semaphore on the IO dispatcher. Reports retain plan and query order;
diagnostics remain deterministic; the first process/backend failure cancels
queued work and keeps the existing exit-code mapping. Active blocking engine
processes remain bounded by their configured process timeout.

Backend availability checks and execution share one backend instance per
invocation. The engine backend memoizes executable version probes, immutable
session asset resolutions, and Kpathsea lookups within that instance; the CLI
also memoizes exact `(backend, complete session, query)` answers within one
invocation, sharing identical in-flight work and reusing deterministic
successful or `NOT_FOUND` results. Different sessions or queries remain
isolated, process exceptions are not cached, and each independent query still
runs its own generated TeX document and probe sequence.

The CLI wraps each selected backend in `CachedInspectionBackend` with a
`TreasureMapInspectionCache` in a dedicated default cache directory. Successful
answers and deterministic `NOT_FOUND` failures are cached; environment-dependent
failures are not. Entries are invalidated by file stamps plus backend and schema
markers. Each entry records the complete deterministic key, cached names,
backend version marker, cache schema marker, and file stamps for session
dependencies, resolved dependency/format/source paths supplied by the backend,
and recovered source/origin files. Resolved paths let package and TeX-tree
updates invalidate `meaning` and `value` answers even when the selected
dependency is found through Kpathsea rather than in the working directory.
Relative session candidates are anchored to the invocation working directory
and stored as normalized absolute stamp paths, including Windows drive paths,
so validation does not depend on the reading process's working directory. A
lookup opens the database read-only and treats missing, corrupt, mismatched,
or stale entries as misses; writes claim the single-writer lock and degrade to
uncached execution when the cache is unavailable or another process holds the
claim; a failed open heals the cache directory once on write. Cache failures
never turn a successful inspection into a failure.

The same root also holds a separate `probes` TreasureMap collection managed by
`TreasureMapProbeCache`. For `--backend engine` plans, positive executable
resolutions, version probes, individual `kpsewhich` lookups, complete ConTeXt
source-lookup batches, and parsed source-definition indexes are persisted with
deterministic keys, observed file stamps, and an allowlisted snapshot of
relevant environment variables.
Cached executable, tool, version, and resolved-path facts are revalidated for
executable/tool identity and readability before reuse. Negative outcomes are
never stored; lookups treat missing, stale, corrupt, or environment-mismatched
entries as misses, and writes use the single-writer claim with graceful
fallback and self-healing matching the inspection store. For the engine
backend, cold probe-cache preparation and queued probe writes start in the
background on the first store; reads while preparation is in flight miss, the
invocation flushes preparation and queued writes before returning or reporting
a failure, and the executor closes the background scope at invocation end. Late
stores after close are written synchronously instead of being dropped.
In-invocation query memoization is independent of this persistent cache and is
always scoped to one invocation.

## Common inspection flags

Commands that execute an inspection accept:

```text
--target plain|latex|context default: plain
--engine pdf|lua|xe|luametatex
                             default: pdf
--development               LaTeX only

--class NAME                only one document class
--class-option OPTION       repeatable, preserves caller order

--package NAME              repeatable, preserves caller order
--package-option OPTION     repeatable; applies to the most recently declared package
--input FILE                repeatable, plain TeX only

--module NAME               repeatable, ConTeXt only
--environment-file FILE     repeatable, ConTeXt only
--product FILE              repeatable, ConTeXt only
--component FILE            repeatable, ConTeXt only

--context SPECIFICATION     repeatable, preserves caller order
--tex-option ARGUMENT       repeatable; one exact argv item per occurrence
--temporary-directory DIRECTORY
```

Validation rules:

- `--development` is valid only with `--target latex`.
- When `--class` is omitted, the session has no explicit document class; both
  backends treat LaTeX as using `article` by default.
- Only one `--class` may be selected.
- Each `--package-option` applies to the most recently declared package. A
  `--package-option` before any `--package` is a usage error.
- Package and class option order is preserved.
- `--input` applies only to plain TeX and preserves caller order.
- `--module`, `--environment-file`, `--product`, and `--component` require
  `--target context` and preserve their interleaved caller order with each
  other.
- `--target` and `--engine` are singular choices. `--target context` requires
  `--engine luametatex`; plain TeX and LaTeX reject `luametatex`.
- ConTeXt sessions reject `--class`, `--package`, `--input`, `--development`,
  and the `preamble` and `before-class` contexts.
- `--tex-option` values are exact TeX argv items. No shell processing and no
  whitespace splitting occur.
- `--temporary-directory` controls temporary inspection artifacts only; it does
  not replace the engine working directory.

### Contexts

A single repeatable `--context` flag preserves ordering across context types:

```text
--context before:CODE
--context environment:NAME
--context after:CODE
--context other:CODE
--context preamble
--context before-class
```

`preamble` and `before-class` are LaTeX-only and are usage errors on plain and
ConTeXt targets. Mixed context ordering follows the existing API semantics:
pre-probe actions and environment openings follow caller order; post-probe
actions and environment closings use reversed caller order. For ConTeXt,
environment contexts map to `\start<name>` and `\stop<name>`.

## API target boundaries

The CLI validates every session and query against the public API before
invoking a backend:

- `origin` and `source` require a source-capable target: plain TeX, LaTeX, or
  ConTeXt. Plain-TeX lookup is implemented by the first-party engine backend;
  the default transitional `texdef` backend reports plain origin/source as an
  unsupported semantic failure, so select `--backend engine` for plain lookup.
- `pgf resolve` requires a LaTeX target.
- `metadata package` and `metadata class` require a LaTeX target.
- `metadata product` and `metadata component` require a ConTeXt target.
- `edit` requires a source-capable target: plain TeX, LaTeX, or ConTeXt.
- `inspect`, `meaning`, `value`, `environment`, and `definitions` are valid for
  plain TeX, LaTeX, and ConTeXt, subject to selected-backend capabilities.
- ConTeXt requires `--backend engine --target context --engine luametatex`.
  The default `texdef` backend rejects ConTeXt targets with exit code `2` and
  does not run an external process.

Plain `inspect` and `environment` results contain supported meaning/value
facts. A defined control sequence without a value reports the inspect value
fact as not applicable; a direct `value` query for it remains a semantic
`NOT_FOUND` failure. With the default `texdef` backend plain inspect and
environment results report origin and source as unsupported facts; with
`--backend engine` they include plain-TeX origin and source facts. ConTeXt
`inspect`, `origin`, `source`, and `environment` results
obtain origin and source facts from selected modules, environment files,
products, components, caller context code, and dynamically loaded LMTX source
files. Preloaded base-format definitions are resolved through the running
format's build log when an exact declaration can be located; primitives and
generated commands without a locatable declaration return `NOT_FOUND`, while
composite facts retain their other facts alongside those fact failures.
ConTeXt environment endpoints address `\start<name>` and `\stop<name>`. Nested
unsupported facts do not by themselves make a command fail; actual fact
failures do.

A request that is invalid for the selected target is a usage error and exits
with code `2` before backend execution.

## Commands

### `inspect NAME...`

Returns all applicable facts for each requested name in the fixed order:

1. Meaning
2. Value
3. Origin
4. Source

A failure in one fact does not discard the others. Actual fact failures cause a
nonzero exit; unsupported and not-applicable facts are reported explicitly
without by themselves failing the command. A defined control sequence without
a value has a not-applicable value fact in `inspect` and still exits `0` when
no other fact fails. A direct `value` query for that control sequence remains a
`NOT_FOUND` semantic failure with exit code `1`.

### `meaning NAME...`, `value NAME...`, `origin NAME...`, `source NAME...`

These commands provide one stable fact per query for scripted use. `origin`
returns both the resolved path and file name. `source` returns the excerpt text
and, when recoverable, its file and line. `origin` and `source` require a
source-capable target (plain TeX, LaTeX, or ConTeXt); plain-TeX lookup is
provided by `--backend engine`, while the transitional `texdef` backend reports
plain origin/source as unsupported. ConTeXt and plain-TeX caller context code
resolves to the temporary generated inspection document as its source
location. Interactive `source` panels may show additional nearby source lines;
the query result, JSON output, and non-interactive text keep the exact backend
excerpt.

### `definitions`

```text
cartouche definitions \
  --scope selected-components|session \
  --visibility user|complete \
  --detail names|meanings|full \
  --ignore-command NAME \
  --ignore-pattern REGEX \
  --search PATTERN \
  --search-mode literal|regex
```

Defaults:

```text
--scope selected-components
--visibility user
--detail meanings
--search-mode literal
```

- `selected-components` covers definitions attributed to the selected class and
  packages, plain inputs, or ConTeXt modules, environment files, products, and
  components.
- `session` covers definitions observed across the inspection session.
- `user` excludes names containing `@`.
- `complete` includes conventional internals.
- `names` lists names only.
- `meanings` includes each definition's meaning.
- `full` additionally includes source excerpts when available.
- Ignore filters apply after scope and visibility selection.
- Files are ordered by normalized path; definitions are ordered by canonical
  control-sequence name.
- Invalid regular expressions are usage errors.
- `--search PATTERN` is optional, may be given at most once, and filters the
  catalog after scope, visibility, detail, and ignore filters. Files with no
  matching definitions are omitted.
- `--search-mode literal|regex` selects the matching mode and may be given at
  most once. `--search-mode` without `--search` is a usage error.
- `literal` matches case-insensitively by substring against the canonical
  control-sequence name without the leading backslash. `regex` matches using
  Kotlin regular-expression syntax, case-sensitive unless the pattern sets
  flags, and is a substring match unless anchored. An invalid regex is a usage
  error.
- No matching definitions produce a successful empty catalog and exit code `0`.
  Text and JSON catalog shapes are unchanged.
- Search is a CLI-only filter over `Query.DefinitionCatalog` results; request
  documents and the public query API are unchanged.

### `components`

```text
cartouche components \
  --target plain|latex|context \
  --engine pdf|lua|xe|luametatex \
  --development \
  --class NAME \
  --class-option OPTION \
  --package NAME \
  --package-option OPTION \
  --input FILE \
  --module NAME \
  --environment-file FILE \
  --product FILE \
  --component FILE
```

Reports only the declared target and component selections after the same
target-dependent validation used for inspection sessions. It performs no
backend availability check, no TeX execution, and no path resolution or
Kpathsea lookup. `--context`, `--tex-option`, and `--temporary-directory`
are usage errors for this command because they are not component selections.
Global render flags apply; `--backend` and `--jobs` have no effect because
nothing is executed.

Ordering is target fields, then the document class, then dependencies in
caller declaration order. Class options and package options preserve order and
remain attached to their class or package. Validation and usage failures exit
`2`; successful reporting exits `0`.

Non-interactive text output uses stable `key: value` lines; interactive text
renders the same rows in a rounded `Components` panel:

```text
target: latex
engine: pdf
development: false
class: article
class-option: 11pt
package: amsmath
package-option: fleqn
```

Dependency keys are `input`, `package`, `module`, `environment-file`,
`product`, or `component`; package options follow their package as
`package-option` lines. JSON output is a compact schema-v1 object mirroring the
session selection shape:

```json
{
  "schemaVersion": 1,
  "target": {"format": "latex", "engine": "pdf", "development": false},
  "documentClass": {"name": "article", "options": ["11pt"]},
  "dependencies": [
    {"kind": "package", "name": "amsmath", "options": ["fleqn"]}
  ]
}
```

With no declared class, `documentClass` is `null`; with no dependencies,
`dependencies` is `[]`. Request documents and the public API are unchanged;
this is a CLI-only inspection of the validated session.

### `environment NAME`

Returns the begin and end endpoint facts together. This is distinct from
`--context environment:NAME`, which places an inspection inside an environment.
For ConTeXt, the endpoints are `\start<name>` and `\stop<name>`.

### `pgf resolve PATH`

```text
cartouche pgf resolve PATH --mode common|exact
```

Default mode is `common`. `common` applies the usual PGF handler convention;
`exact` addresses a complete handler name explicitly. The result identifies the
requested path, mode, resolved handler, and available meaning/origin/source
facts. This command requires LaTeX.

### `metadata package NAME...`, `metadata class NAME...`, `metadata product NAME...`, and `metadata component NAME...`

Returns structured component metadata such as name, kind, version, date,
description, and defining file when available. Multiple names produce ordered
results. `metadata package` and `metadata class` require LaTeX;
`metadata product` and `metadata component` require ConTeXt. For ConTeXt
product and component declarations, version, date, and description are
normally absent, while a valid matching declaration reports the defining file.

### `cache status`, `cache clear`, and `cache prune`

```text
cartouche cache status
cartouche cache clear
cartouche cache prune
```

These actions operate on the default TreasureMap cache, including both the
inspection-answer and positive-probe collections under the shared root. They
reject inspection-session flags such as `--package`, `--input`, or `--module`
with a usage error. Progress is written only to standard error, follows the
global `--progress`, `--animation`, `--unicode`, and `--color` policies, and is
suppressed for JSON output; animated progress cleans up like inspection
progress.

- `status` reports `directory`, `available`, `entries` (both collections),
  `bytes` (the shared root disk size), and `schema`. In text mode, disk sizes
  of 10,000 bytes or more append a decimal human-readable form with two
  decimals, such as `bytes: 5746474 (5.75 MB)`; smaller sizes, and the JSON
  `bytes` field, keep the raw number.
- `clear` removes every persisted entry from both collections and reports
  `directory`, `available`, and `cleared` (the total number removed).
- `prune` removes entries from both collections whose schema/key/payload is
  unusable or whose recorded file stamps no longer match the current files, and
  reports `directory`, `available`, and `pruned` (the total number removed).

Text mode uses the stable `key: value` form (interactive terminals render a
`Cache` panel). JSON mode emits:

```json
{"schemaVersion":1,"action":"status","directory":"/home/user/.cache/IoT/cartouche/v1","available":true,"entries":3,"bytes":2048,"schema":4}
{"schemaVersion":1,"action":"clear","directory":"...","available":true,"cleared":1}
{"schemaVersion":1,"action":"prune","directory":"...","available":true,"pruned":1}
```

`available` is `true` when a nonblank default cache directory was resolved;
it does not probe writability or single-writer lock availability. If the
default cache directory is unavailable, `available` is `false`, `directory` is
`null` (`<unavailable>` in text), counts are `0`, and inspections continue
uncached. Lock or write failures still degrade safely at read or write time
without changing reported availability.

### `request FILE` and `request -`

Reads one UTF-8 versioned JSON request document. `-` reads standard input. The
request document is authoritative and is not merged with ordinary session or
query flags; `--backend` is also not combined with a request document because
each plan selects its backend explicitly. Passing `--backend` or any common
inspection-session flag (such as `--package` or `--context`) to `request` is a
usage error. Global flags such as `--output`, `--color`, `--progress`,
`--animation`, `--unicode`, `--wrap`, `--no-wrap-marker`, and `--jobs` still
apply. The default persistent
cache still applies to plans. The file is decoded as strict UTF-8; invalid UTF-8
is a request-document usage error with exit code `2`.

Schema version 1:

```json
{
  "schemaVersion": 1,
  "plans": [
    {
      "backend": "texdef",
      "session": {
        "target": {
          "format": "latex",
          "engine": "pdf",
          "development": false
        },
        "documentClass": {
          "name": "article",
          "options": ["11pt"]
        },
        "dependencies": [
          {
            "kind": "package",
            "name": "xspace",
            "options": []
          }
        ],
        "contexts": [
          {
            "kind": "before",
            "code": "\\makeatletter"
          }
        ],
        "texOptions": ["-file-line-error"],
        "temporaryDirectory": null
      },
      "queries": [
        {
          "kind": "inspect",
          "controlSequence": "\\xspace"
        }
      ]
    }
  ]
}
```

Top-level fields:

| Field | Type | Required |
|---|---|---|
| `schemaVersion` | integer `1` | yes |
| `plans` | non-empty ordered plan array | yes |

Each plan has:

| Field | Type |
|---|---|
| `backend` | `texdef` or `engine` |
| `session` | session object |
| `queries` | non-empty ordered query array |

The session object has `target`, optional `documentClass`, ordered
`dependencies`, ordered `contexts`, ordered `texOptions`, and optional
`temporaryDirectory`.

Target fields:

| Field | Type | Default |
|---|---|---|
| `format` | `plain`, `latex`, or `context` | required |
| `engine` | `pdf`, `lua`, `xe`, or `luametatex` | required; `luametatex` only for `context` |
| `development` | boolean | `false`; LaTeX only |

Dependency kinds:

| `kind` | Additional fields |
|---|---|
| `package` | `name`: string; `options`: string array, default `[]` |
| `input` | `path`: string |
| `module` | `name`: string |
| `environment-file` | `name`: string |
| `product` | `name`: string |
| `component` | `name`: string |

Context kinds:

| `kind` | Additional fields |
|---|---|
| `environment` | `name`: string |
| `before` | `code`: string |
| `after` | `code`: string |
| `other` | `code`: string |
| `preamble` | none |
| `before-class` | none |

Query kinds:

| `kind` | Additional fields |
|---|---|
| `inspect` | `controlSequence`: string |
| `meaning` | `controlSequence`: string |
| `value` | `controlSequence`: string |
| `origin` | `controlSequence`: string (source-capable target; plain TeX requires `engine`) |
| `source` | `controlSequence`: string (source-capable target; plain TeX requires `engine`) |
| `environment-endpoints` | `environmentName`: string |
| `pgf-key` | `path`: string; `mode`: `common` or `exact`, default `common` (LaTeX only) |
| `definition-catalog` | `scope`: `selected-components` or `session`, default `selected-components`; `visibility`: `user` or `complete`, default `user`; `detail`: `names`, `meanings`, or `full`, default `meanings`; `ignoredCommands`: string array, default `[]`; `ignoredPatterns`: string array, default `[]` |
| `component-metadata` | `componentKind`: `package` or `class` (LaTeX), or `product` or `component` (ConTeXt); `name`: string |

Decoder rules:

1. `schemaVersion` must equal `1`.
2. Unknown fields are rejected at every object level.
3. Repeated member names in any JSON object are rejected.
4. Every plan requires a valid backend, session, and at least one query.
5. Queries execute in document order and retain that order in the report.
6. Dependency, context, and query objects use required `kind`
   discriminators.
7. Default-valued fields may be omitted, but explicit values must have the
   documented type. `documentClass` and `temporaryDirectory` may also be
   explicitly `null`.
8. A package name may occur only once in one session.
9. Every session and query must be valid for its selected target before
   execution. A `context` target requires `engine: "luametatex"` and rejects
   `development: true`, `documentClass`, LaTeX dependencies, plain inputs, and
   LaTeX-only contexts. `module`, `environment-file`, `product`, and
   `component` dependencies require a `context` target and carry a `name`
   field. Component metadata kinds must match the target: LaTeX accepts
   `package`/`class` and ConTeXt accepts `product`/`component`.
10. `documentClass` and `temporaryDirectory` belong to the session; they are
    not global flags.
11. Malformed JSON, invalid UTF-8, invalid schema values, or an invalid
    request document is exit code `2`.

### `capabilities`

Reports the selected backend's machine-readable capabilities from
`BackendCapabilities`:

- backend name and version;
- availability;
- supported formats/targets and engines;
- supported query kinds;
- optional backend features (`SESSION_CATALOG`, `EXACT_TEX_OPTIONS`,
  `TEMPORARY_DIRECTORY`, `SHELL_ESCAPE`);
- backend-specific limitations derived from those capabilities.

Origin and source are core query capabilities for source-capable targets, not
optional backend features.
`capabilities` probes and reports the selected backend even when its
`available` field is `false`; a launch failure exits `3` and a process failure
exits `4`.

Non-interactive text output uses stable `key: value` lines; interactive text
renders the same rows in a rounded `Capabilities` panel. List values are
comma-separated and empty lists print `<none>`:

```text
backend: texdef
version: texdef 1.10
available: true
formats: plain, latex
engines: pdf, lua, xe
queries: inspect, meaning, value, origin, source, environment-endpoints, pgf-key, definition-catalog, component-metadata
features: <none>
```

JSON output is a compact object:

```json
{
  "schemaVersion": 1,
  "backendName": "texdef",
  "backendVersion": "texdef 1.10",
  "available": true,
  "formats": ["plain", "latex"],
  "engines": ["pdf", "lua", "xe"],
  "queries": ["inspect", "meaning", "value", "origin", "source", "environment-endpoints", "pgf-key", "definition-catalog", "component-metadata"],
  "features": []
}
```

With `--backend engine`, the reported formats include `context` and the
reported engines include `luametatex`.

### `version`

```text
cartouche version [--target plain|latex|context] [--engine pdf|lua|xe|luametatex] [--development]
```

Reports the CLI version, selected backend identity/version and availability,
and selected target/engine information. `cartouche --version` remains the
short CLI-only form. `version` uses the same target and engine choices and
validation as an inspection session (`--target` defaults to `plain`, `--engine`
defaults to `pdf`, `--target context` requires `--engine luametatex`, and
`--development` is valid only with `--target latex`).
It does not accept common inspection-session flags such as `--class`,
`--package`, `--module`, `--environment-file`, `--product`, `--component`,
`--context`, or `--temporary-directory`.
With `--backend engine`, `backend-version` reports the first reachable
configured TeX engine version (pdfTeX first when available), independent of the
selected `--engine` value; the `target` and `engine` rows report the requested
session selection.
`version` probes the selected backend through its capability report. A backend
reporting `available: false` still produces output and exit code `0`; a launch
failure exits `3` and a process failure exits `4`.

Non-interactive text output (interactive text uses a rounded `Version` panel):

```text
version: <version>
backend: texdef
backend-version: texdef 1.10
available: true
target: plain
engine: pdf
```

JSON output:

```json
{
  "schemaVersion": 1,
  "version": "<version>",
  "backend": "texdef",
  "backendVersion": "texdef 1.10",
  "available": true,
  "target": "plain",
  "engine": "pdf"
}
```

### `edit NAME...`

```text
cartouche edit NAME... \
  --editor EXECUTABLE \
  --editor-argument ARGUMENT
```

Launches the selected editor directly, without a shell, using origin/source
information for the named control sequences. `--editor-argument` is repeatable
and preserves caller order. If `--editor` is omitted, the CLI falls back to a
non-blank `VISUAL`, then a non-blank `EDITOR`; if none is available the command
is a usage error (exit code `2`). For each name the CLI asks for origin and
source, opens the origin path when available, and otherwise falls back to the
source location file. If no path can be found, the command maps the first
underlying diagnostic kind to the corresponding CLI exit code, or exits `1`
when no diagnostic is present. A missing editor executable exits `3`; a
non-zero editor status exits `4`. `edit` requires a source-capable target:
plain TeX, LaTeX, or ConTeXt; plain-TeX source locations require
`--backend engine`.

### `repl`

```text
cartouche repl
```

Reads standard input line by line as strict UTF-8 until EOF, an exact trimmed
`exit` line, or an exact trimmed `quit` line. Blank and whitespace-only lines
are ignored.

When both standard input and standard output are attached to interactive
terminals, the REPL prints a short banner and uses an in-memory line editor for
the `cartouche> ` prompt. The editor measures display columns for Unicode
grapheme clusters, keeping wide, combining, emoji, flag, and joined sequences
intact through wrapping, cursor movement, insertion, deletion, transpose, and
word operations. Left and right arrows and Home/End move the cursor;
Backspace, Delete, and the common control-key editing commands modify the
current line; Up and Down walk up to the last 100 submitted non-empty lines,
preserving the current draft and suppressing consecutive duplicates. History
is kept only for the current REPL process and is never persisted, and Tab
completion is not provided. Native POSIX terminals save and restore the
complete `termios` state, including `VMIN` and `VTIME`; native Windows consoles
save and restore input and output modes and enable virtual-terminal input and
output processing, falling back to the plain line reader when raw mode is
unavailable. The REPL recognizes `help` and `?` as root help, `help COMMAND`
or `? COMMAND` as command help. Interactive per-line Clikt errors render only
Clikt's diagnostic, including its styling when colour is enabled, without a
`Usage:` block; explicit help output removes the launcher `cartouche` prefix
where applicable. Input lines are rendered
by the interactive editor and are never echoed by the headless line reader.

When either standard input or standard output is not a terminal, including
piped, redirected, and scripted sessions, no banner, prompt, help translation,
or concise error rewriting is emitted. Such headless sessions receive only
command output on standard output and diagnostics on standard error, with the
same line-oriented behavior as before.

Each line is tokenized with shell-style quoting and executed as a fresh CLI
invocation using the existing command tree, with the `cartouche` program name
omitted. For example:

```text
meaning section --target latex
--output json inspect section
definitions --search section
components --target latex --package amsmath
```

No state carries between lines; each line supplies its own flags and session
options. Output, formatting, diagnostics, and per-line error handling follow
the existing commands. A failed line does not stop the REPL; later lines still
execute. `repl` inside a line is a usage error, and `request -` is a usage
error because standard input is the REPL stream; `request FILE` remains
allowed.

`cartouche repl` accepts no positional arguments, subcommands, or options of
its own. Invocation-level global or session flags other than `--help` and
`--version` are usage errors with exit code `2`. Malformed UTF-8 on standard
input or an input read failure is a fatal invocation error with exit code `2`.

At EOF or `exit`/`quit`, the process exits `0` if every executed line
succeeded; otherwise it uses the existing batch precedence `2 > 3 > 4 > 1`
over the line exit codes. Public API and request-document schema are
unchanged.

## Output and exit codes

Successful payloads go to standard output. Usage errors, fatal diagnostics, and
non-interactive text-mode semantic failure summaries go to standard error.
Structured JSON output contains only the stable report payload on standard
output. Non-interactive text-mode semantic failures repeat their diagnostic
summaries on standard error, while interactive rich results render failures
once in their result panels and JSON adds no separate stderr summaries.

### Text output

Non-interactive text output uses stable labels. Results in a batch are
separated by a blank line. Interactive terminal text may render rounded panels,
ruled tables, status glyphs, clickable paths, and Unicode arrows as described
under global flags, while preserving the same information and result order.

- `meaning`: `meaning: \NAME -> TEXT`
- `value`: `value: TEXT`
- `origin`: `origin: PATH`
- `source`: `source (FILE:LINE):` followed by the excerpt on the next line, or
  `source:` when the location is unavailable.
- `inspect`: `meaning:`, `value:`, `origin:`, and `source` lines in that order.
  Each fact is `LABEL: VALUE`, `LABEL: unsupported (MESSAGE)`,
  `LABEL: not applicable (MESSAGE)`, or `LABEL: failure (KIND): MESSAGE`;
  successful source facts use the `source` header form.
- `environment`: `begin (\CS):` and `end (\CS):` blocks with two-space indented
  meaning, origin, and source facts.
- `pgf resolve`: `handler: \HANDLER` followed by meaning, origin, and source
  facts.
- `definitions`: one `file: PATH` block per file, separated by a blank line.
  Definitions appear as `  \CS`, `  \CS: MEANING` (or `<unknown>`), or full
  blocks that add `  source (FILE:LINE):` and the indented excerpt. An empty
  catalog is `catalog: <empty>`.
- `metadata`: `name:`, `kind:`, `version:`, `date:`, `description:`, and
  `file:` lines; absent optional values print `<unknown>`.
- A whole-query failure is `failure (KIND): MESSAGE`. Diagnostic kinds are
  `compile-error`, `tool-error`, `not-found`, `malformed-output`,
  `missing-asset`, and `unsupported`.

### Structured JSON output

Inspection commands and `request` emit one compact JSON object on standard
output:

```json
{
  "schemaVersion": 1,
  "status": "success",
  "plans": [
    {
      "backend": "texdef",
      "session": {
        "target": {"format": "plain", "engine": "pdf", "development": false},
        "documentClass": null,
        "dependencies": [],
        "contexts": [],
        "texOptions": [],
        "temporaryDirectory": null
      },
      "results": [
        {
          "kind": "meaning",
          "query": {"kind": "meaning", "controlSequence": "\\section"},
          "status": "success",
          "value": "macro:->section"
        }
      ]
    }
  ],
  "exitCode": 0
}
```

Top-level fields:

| Field | Type | Meaning |
|---|---|---|
| `schemaVersion` | integer `1` | JSON output schema version |
| `status` | `success`, `partial`, or `failure` | Overall report status |
| `plans` | array | One entry per executed plan, in request order |
| `exitCode` | integer `0` to `4` | Process exit code |

Overall `status` is `failure` if any result is a whole-query failure or
contains a failing fact, `partial` if any nested fact is unsupported but none
failed, and `success` otherwise. A not-applicable fact is not an unsupported
fact and does not make the status partial.

Each plan has `backend` (`texdef` or `engine`), `session` (the complete session
shape with defaults and explicit `null` values), and `results` in query order.
Each result always has `kind`, `query`, and `status`, where `status` follows
the same per-result `success`/`partial`/`failure` rule. Query objects use the
request-document field names; control sequences include their leading
backslash, `definition-catalog` `ignoredCommands` are sorted, and
`ignoredPatterns` preserve caller order. The session target object always
includes `format`, `engine`, and `development` (`false` for plain and
ConTeXt). Session dependency objects use `kind` `package`, `input`, `module`,
`environment-file`, `product`, or `component`; ConTeXt dependency kinds carry
`name`.
Context objects use `kind` `environment`, `before`, `after`, `other`,
`preamble`, or `before-class`.

Result payloads by `kind`:

| `kind` | Additional fields |
|---|---|
| `meaning`, `value` | `value`: string |
| `origin` | `value`: `{fileName, path}` |
| `source` | `value`: `{text, location}` where `location` is `{file, line}` or `null` |
| `inspect` | `meaning`, `value`, `origin`, `source`: fact objects |
| `environment-endpoints` | `begin`, `end`: endpoint objects |
| `pgf-key` | `handler`: control-sequence string; `meaning`, `origin`, `source`: fact objects |
| `definition-catalog` | `files`: array of `{origin, definitions}`; each definition is `{controlSequence, meaning, source}` with nullable `meaning` and `source` |
| `component-metadata` | `name`, `componentKind`; nullable `version`, `date`, `description`, `file` |
| `failure` | `failure`: diagnostic object; `query` still identifies the original query |

An endpoint object contains `controlSequence`, `meaning`, `origin`, and
`source`. A fact object has one of these shapes:

```json
{"status": "success", "value": {}}
{"status": "unsupported", "message": "reason"}
{"status": "not-applicable", "message": "reason"}
{"status": "failure", "failure": {"kind": "not-found", "message": "text", "exitCode": 2}}
```

A diagnostic object always has `kind`, `message`, and nullable `exitCode`.
The `definition-catalog` entry `origin` uses the same `{fileName, path}` shape
as an origin result. `capabilities` and `version` use their own compact JSON
objects shown above.

### `completion SHELL`

```text
cartouche completion bash|zsh|fish
```

Prints a tab-completion script for the requested shell using Clikt's completion
support. The script is generated from the current command and option
declarations and does not invoke a backend or TeX. `SHELL` is a required choice
of `bash`, `zsh`, or `fish`; an invalid or missing choice is a usage error with
exit code `2`.

### Exit codes

```text
0   All requested operations succeeded
1   One or more semantic facts failed
2   Invalid command-line usage or invalid request document
3   Required asset or backend unavailable
4   Compile, tool, or malformed-output failure
```

Batch precedence:

```text
2 > 3 > 4 > 1
```

Usage validation completes before backend execution. An unavailable backend
produces code `3`. A process that starts and then fails produces code `4`. A
nested `FactResult.Unsupported` or `FactResult.NotApplicable` does not change
the exit code; a whole unsupported query or a direct `value` query without a
value is a semantic failure (code `1`). A missing-asset diagnostic from an
inspection report produces code `3`.
