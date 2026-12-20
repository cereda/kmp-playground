// SPDX-License-Identifier: BSD-3-Clause
dependencyResolutionManagement {
    val gitLabGroupId = providers.gradleProperty("cartouche.gitlab.group.id").get()

    repositories {
        mavenCentral()
        // The Island's group registry exposes Rhea and other shared dependencies.
        maven {
            url =
                uri(
                    "https://gitlab.com/api/v4/groups/" +
                        "$gitLabGroupId/-/packages/maven",
                )
        }
    }
}

// The root project owns the build; the published facade lives below.
rootProject.name = "cartouche-build"

include("cartouche")
include("cartouche-api")
include("cartouche-benchmarks")
include("cartouche-cache")
include("cartouche-cli")
include("cartouche-texdef")
include("cartouche-engine")
include("cartouche-examples")
