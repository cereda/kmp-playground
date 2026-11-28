// SPDX-License-Identifier: BSD-3-Clause
dependencyResolutionManagement {
    repositories {
        mavenCentral()
    }
}

rootProject.name = "rhea-build"

// the family: the runner itself and its coroutines face (the
// artifacts org.islandoftex:rhea and org.islandoftex:rhea-coroutines)
include("rhea")
include("rhea-coroutines")

// the wrapper: the bed's guest (the artifact
// org.islandoftex:wayfinder) — it rides the runner's source, so the
// unpublished rhea's own fixes are the ones under proof
include("wayfinder")

// the directories: the bed's guest (the artifact
// org.islandoftex:homeport) — the platform's own faces, proven on
// every lane
include("homeport")
