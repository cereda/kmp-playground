# Cartouche agent instructions

## Authoritative project contract

Before changing source, documentation, build logic, CI, packaging, or release
material, read the relevant current normative document under `docs/`
(`docs/design.md`, `docs/texdef-parity.md`, and any current CLI contract).

The user's most recent explicit directions take precedence over stale
conversation summaries, reviewer suggestions, the current implementation, and
convenience-oriented redesigns. Existing code that contradicts them is
implementation drift to be corrected, not evidence that the agreement changed.

Non-negotiable rules:

- Do not rename, regroup, remove, or add public commands, command options, API
  types, request kinds, report fields, or exit-code meanings without explicit
  user approval.
- Do not silently reinterpret an approved option or default. If an approved
  surface and the current implementation differ, preserve the approved surface
  and adapt the implementation.
- If genuine ambiguity remains, stop before editing the affected surface and
  ask one focused question. Do not guess.
- Before reporting work complete, list any intentionally deferred item
  explicitly.
- Cartouche owns its vocabulary and user interface; `texdef` is a semantic
  capability reference and backend implementation detail, not a CLI grammar or
  presentation model.

## CPU and process safety

These rules are hard limits, not suggestions:

- Do not run Gradle, compilation, tests, Spotless, Detekt, Dokka, Kover,
  packaging, publishing, or any other CPU-heavy task unless the user explicitly
  approves that exact task in the current conversation.
- Do not spawn subagents or background jobs unless the user explicitly approves
  them for the current task.
- Do not run installed-TeX, live differential, or other live-system checks
  without explicit approval.
- Prefer focused reads, searches, edits, and lightweight Git inspection. A
  broad `./gradlew check`, `build`, `assemble`, `allTests`, or equivalent is
  prohibited without approval.
- Every external process must have a finite timeout and must be bounded so it
  cannot leave descendants running.
- An approved build uses a finite timeout, limited workers, and no persistent
  Kotlin compiler daemon. After it finishes, inspect attributable Gradle,
  Kotlin, and TeX processes and terminate any that remain.
- Never trade correctness for throughput by skipping the approved contract.
  If a required verification would be too costly, report that it is deferred
  rather than running it unasked.

## Delivery and release safeguards

- Keep ordinary, CI, coverage, and publication verification TeX-system-free.
- Installed-TeX checks are opt-in and must use finite, descendant-terminating
  timeouts.
- Do not push, tag, merge, trigger CI intentionally, publish to a registry, or
  create a release without explicit user approval for that action.
- Do not cut `CHANGELOG.md` over to a dated release section until the user
  authorizes release preparation.
- Preserve the published `0.1.0` unified query API and keep the engine
  clean-room. Never inspect or reproduce GPL `texdef` Perl source.
- Keep `cartouche-cli` out of Maven publication; publish only its exact tested
  JVM distribution ZIP through the durable Generic Package channel.

## Current path

`0.8.0` is the current published release, including the unified query API,
modern JVM CLI, target-scoped fluent API, ConTeXt support, ConTeXt origin and
source discovery with strict preloaded base-format provenance, cache, bounded
CLI concurrency, benchmarks, rich terminal presentation, and shell completion.
The CLI uses Cartouche's own semantic commands and flags; do not copy the
`texdef` user interface. Preserve files outside the current task and avoid
unrelated redesigns or release-workflow changes.
