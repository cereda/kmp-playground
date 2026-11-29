// SPDX-License-Identifier: BSD-3-Clause
@file:OptIn(ExperimentalKotlinGradlePluginApi::class)

import org.gradle.api.tasks.testing.AbstractTestTask
import org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.tapmoc)
    alias(libs.plugins.dokka)
    alias(libs.plugins.spotless)
    alias(libs.plugins.detekt)
    alias(libs.plugins.kover)
}

description =
    "The Island of TeX's own directories: the home, the config, the data, the cache " +
    "and the state, each in its platform's own spelling."

// the shared faces (the version, the compiler options, the toolchain's
// pins, the analysis, the docs) live in the root's own build; this
// script speaks only what is the library's own: the targets and the
// hierarchy

kotlin {
    // the JVM and the natives: one POSIX actual serves the unix-likes,
    // the Win32 API earns its own (the tests for the non-host targets
    // ride the machines that can run them; the CI keeps them
    // compile-only)
    jvm()
    linuxX64()
    linuxArm64()
    macosArm64()
    mingwX64()

    // the hierarchy, spelled out: nativeMain shares the whole native
    // family, posixMain is the unix-likes' own middle layer (the
    // environment's own reading), and linuxMain is the XDG layer (the
    // x64 and the ARM share it)
    applyHierarchyTemplate {
        common {
            group("jvm") {
                withJvm()
            }
            group("native") {
                withLinuxX64()
                withLinuxArm64()
                withMacosArm64()
                withMingwX64()
                group("posix") {
                    withLinuxX64()
                    withLinuxArm64()
                    withMacosArm64()
                    group("linux") {
                        withLinuxX64()
                        withLinuxArm64()
                    }
                }
            }
        }
    }

    sourceSets {
        commonTest {
            dependencies {
                implementation(kotlin("test"))
            }
        }

        // the bed's own proof: a test that prints what the platform
        // really answers, so the lanes' logs carry the evidence
        jvmTest {
            kotlin.srcDir("bed/src/commonTest/kotlin")
        }
        linuxX64Test {
            kotlin.srcDir("bed/src/commonTest/kotlin")
        }
        linuxArm64Test {
            kotlin.srcDir("bed/src/commonTest/kotlin")
        }
        macosArm64Test {
            kotlin.srcDir("bed/src/commonTest/kotlin")
        }
        mingwX64Test {
            kotlin.srcDir("bed/src/commonTest/kotlin")
        }
    }
}

// the suites' own streams: the answers the bed's own test prints
// reach the lane's log, on the JVM and on the natives alike
tasks.withType<AbstractTestTask>().configureEach {
    testLogging {
        showStandardStreams = true
    }
}
