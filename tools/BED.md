# The bed

This repository is a **disposable CI bed**, not the library's home. It carries
the library's source (a copy of the GitLab repository) so the lanes in
[`.github/workflows/matrix.yml`](.github/workflows/matrix.yml) can build and
run the suites on the machines GitLab's Linux-only runners cannot provide: the
Apple Silicon machine, the Windows machine, the real ARM64 machine and the
emulated one.

**GitLab stays the source of truth.** The copy here is refreshed by hand:

```bash
tools/sync-from-gitlab.sh [path-to-the-library-checkout]
```

The script copies the tree and leaves the bed's own files alone — the workflow
and `tools/` are the bed's, not the library's.

## The lanes

| Lane | Host | Suites |
|---|---|---|
| `linux-x64` | `ubuntu-latest` | `jvmTest`, `linuxX64Test`, `jsNodeTest`, `wasmJsNodeTest` |
| `linux-arm64 (JVM only)` | `ubuntu-24.04-arm` | `jvmTest` on the real ARM silicon |
| `linux-arm64 (emulated)` | `ubuntu-latest` | the native ARM64 suite, under the toolchain's own qemu |
| `macos-arm64` | `macos-latest` | `jvmTest`, `macosArm64Test` |
| `windows-x64` | `windows-latest` | `jvmTest`, `mingwX64Test` |
| `browser` | `ubuntu-latest` | `jsBrowserTest`, `wasmJsBrowserTest` |
| `gate` | `ubuntu-latest` | the library's own `gate` task |

What the lanes prove, in test cases (the numbers come from the lanes' own
XML reports, which every run uploads):

| Lane | Suites | Test cases |
|---|---|---|
| `linux-x64` | jvm (247), linuxX64 (230), js/node (230), wasmJs/node (230) | 937 |
| `linux-arm64 (JVM only)` | jvm, on the real ARM silicon | 247 |
| `linux-arm64 (emulated)` | linuxArm64, under qemu | 230 |
| `macos-arm64` | jvm (247), macosArm64 (230) | 477 |
| `windows-x64` | jvm (247), mingwX64 (233) | 480 |
| `browser` | js/browser (230), wasmJs/browser (230), on Chrome Headless | 460 |

Before the bed, the macOS, Windows, ARM64, node and browser suites had never
run in CI at all: they ran only locally, by hand, and the cross-compiled
targets were merely proven to compile.

Two facts shape the ARM64 lanes: Kotlin/Native has **no aarch64 host**, so
nothing native can be compiled on the ARM64 machine (its lane carries the JVM
suite alone), and the Kotlin Gradle plugin creates **no `linuxArm64Test`
task** — the native ARM64 suite is cross-linked on the x64 lane and run under
the qemu the Kotlin/Native toolchain itself brings.

## The emulated lane's clock

The emulator is not free: on GitHub's runners the native ARM64 suite runs
about **1.8x slower** than the native x64 one (the three heavy tests take
187 s, 53 s and 182 s against 103 s, 29 s and 109 s). The suite's wall-clock
budgets are 15 minutes for those three, which leaves roughly 8x of headroom
for a slower runner — enough for the 1.5x swing between GitHub's own
machines.

A slow *local* machine can need much more: on the author's desktop the same
suite runs about 9x slower than native, and the heaviest test then needs
more than 15 minutes. That is a property of the desktop, not of the lane:
the CI runners are the reference, and the lane is green there.

## Watching the lanes

```bash
gh run list --repo cereda/kmp-playground
gh run watch <run-id> --repo cereda/kmp-playground
gh run view <run-id> --log-failed --repo cereda/kmp-playground
```
