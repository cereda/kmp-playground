# Changelog

All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

### Changed

- The CI matrix grew: the macOS, Windows and ARM64 suites now run in CI (on real hosts, and the ARM64 suite under the Kotlin/Native toolchain's own emulator), and the node and browser suites run in CI too — they used to run only locally, by hand

## [0.1.1] - 2026-11-29

### Changed

- Dependency updates: Gradle 9.9.3 (wrapper and jar), Spotless 8.12.0, Gradle versions plugin 0.67.0, and — in the opt-in comparison harness — RocksDB 11.8.1, H2 2.5.252, SQLite JDBC 3.54.1.0

## [0.1.0] - 2026-11-03

### Added

- Initial release of TreasureMap: a pure-Kotlin Multiplatform embedded key-value database (an LSM tree)


[Unreleased]: https://gitlab.com/islandoftex/libraries/treasuremap/compare/v0.1.1...main
[0.1.1]: https://gitlab.com/islandoftex/libraries/treasuremap/-/tags/v0.1.1
[0.1.0]: https://gitlab.com/islandoftex/libraries/treasuremap/-/tags/v0.1.0
