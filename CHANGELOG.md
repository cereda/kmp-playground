# Changelog

All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

## [0.2.0] - 2026-11-28

### Added

* The Linux ARM64 target: the runner's POSIX machinery now speaks the ARM's own face, the kernel's fence included.

### Changed

* The build rides Gradle 9.9.3 and Spotless 8.12.0.

### Fixed

* The coroutines face's POSIX suite now runs: its layer was declared but never wired, so the await proofs never rode the POSIX targets.
* The JVM suite's "a child that exits at once" now speaks the shell's own idiom, so the suite runs on macOS.

## [0.1.0] - 2026-11-06

### Added

- Initial release.

[Unreleased]: https://gitlab.com/islandoftex/libraries/rhea/compare/v0.2.0...main
[0.2.0]: https://gitlab.com/islandoftex/libraries/rhea/compare/v0.1.0...v0.2.0
[0.1.0]: https://gitlab.com/islandoftex/libraries/rhea/-/tags/v0.1.0
