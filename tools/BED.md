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

Two facts shape the ARM64 lanes: Kotlin/Native has **no aarch64 host**, so
nothing native can be compiled on the ARM64 machine (its lane carries the JVM
suite alone), and the Kotlin Gradle plugin creates **no `linuxArm64Test`
task** — the native ARM64 suite is cross-linked on the x64 lane and run under
the qemu the Kotlin/Native toolchain itself brings.

## Watching the lanes

```bash
gh run list --repo cereda/kmp-playground
gh run watch <run-id> --repo cereda/kmp-playground
gh run view <run-id> --log-failed --repo cereda/kmp-playground
```
