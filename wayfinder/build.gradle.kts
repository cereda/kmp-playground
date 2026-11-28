// SPDX-License-Identifier: BSD-3-Clause
@file:OptIn(ExperimentalKotlinGradlePluginApi::class)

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
    "The Island of TeX's kpsewhich wrapper: the TeX tree's paths found, " +
    "its variables resolved, its files looked up — behind a runner-injected boundary."

// the shared faces (the version, the compiler options, the toolchain's
// pins, the analysis, the docs) live in the root's own build; this
// script speaks only what is the wrapper's own: the targets, the
// hierarchy, the dependencies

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
    // family, and posixMain is the unix-likes' own middle layer (the
    // fork/execvp machinery the Win32 side cannot see)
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
                }
            }
        }
    }

    sourceSets {
        commonMain {
            dependencies {
                // the bed's own seam: the unpublished rhea rides the
                // project's source, not the registry's artifact — the
                // proof bed proves the source, the registry's copy
                // comes later
                implementation(project(":rhea"))
            }
        }
        commonTest {
            dependencies {
                implementation(kotlin("test"))
            }
        }
    }
}
