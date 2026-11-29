// SPDX-License-Identifier: BSD-3-Clause
pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
        google()
    }
}
dependencyResolutionManagement {
    repositories {
        mavenCentral()
        // Needed by treasuremap-daflkt: daflkt is not on Maven Central — mavenLocal carries the
        // development version, the Island of TeX GitLab registry the published one.
        mavenLocal()
        maven("https://gitlab.com/api/v4/projects/23253614/packages/maven")
    }
}
rootProject.name = "treasuremap"

// The library module: always on (it is the published artifact).
include(":treasuremap")

// The benchmark harness is opt-in so it can never affect the normal build:  ./gradlew -Pbench :benchmarks:jvmRun
// The comparison with other databases (RocksDB, SQLite, MVStore) is opt-in too, and needs the harness for its data generators:
//   ./gradlew -Pcompare :benchmarks-compare:jvmRun
val benchRequested = providers.gradleProperty("bench").isPresent
val compareRequested = providers.gradleProperty("compare").isPresent
if (benchRequested || compareRequested) {
    include(":benchmarks")
}
if (compareRequested) {
    include(":benchmarks-compare")
}

// The daflkt query-language adapter is part of the project: always on. It binds DaFLKt
// (org.islandoftex:daflkt — not on Maven Central: it resolves from mavenLocal for the development
// version and the Island of TeX GitLab registry once published; the version lives in the catalog,
// pinned via treasuremap.pinned).
include(":treasuremap-daflkt")
