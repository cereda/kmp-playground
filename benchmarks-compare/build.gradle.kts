// SPDX-License-Identifier: BSD-3-Clause
import org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.detekt)
    alias(libs.plugins.spotless)
}

kotlin {
    // NO jvmToolchain here, by the same reasoning as the library module: compilation runs on
    // whatever JVM Gradle runs on (a pinned toolchain leaks the resolved jdkHome into the
    // detekt task's config-cache state, which fails to serialize on CI hosts that do not
    // have that JDK). The bench modules publish no bytecode contract.

    jvm {
        @OptIn(ExperimentalKotlinGradlePluginApi::class)
        mainRun { mainClass.set("org.islandoftex.treasuremap.compare.MainKt") }
    }

    sourceSets {
        jvmMain.dependencies {
            implementation(project(":treasuremap")) // TreasureMap itself
            implementation(project(":benchmarks")) // the key and value generators, so every engine gets the same data
            implementation(libs.okio)
            implementation(libs.coroutines.core)
            implementation(libs.rocksdb)
            implementation(libs.sqlite.jdbc)
            implementation(libs.h2)
        }
    }
}

// The module hygiene is configured by the root build script's subprojects block (detekt gets the
// harness ratchets).

tasks.withType<JavaExec>().configureEach {
    jvmArgs("-Xms1g", "-Xmx3g")
}
