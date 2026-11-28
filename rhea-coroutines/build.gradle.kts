// SPDX-License-Identifier: BSD-3-Clause
@file:OptIn(ExperimentalKotlinGradlePluginApi::class)

import org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.tapmoc)
    alias(libs.plugins.dokka)
    alias(libs.plugins.detekt)
    alias(libs.plugins.kover)
    alias(libs.plugins.maven.publish)
}

description =
    "The coroutines face of Rhea: the await pair — the run's verdict " +
    "and the session's own as suspension points, the cancellation " +
    "pulling the session's plug."

// the shared faces (the version, the compiler options, the toolchain's
// pins, the analysis, the docs, the publication) live in the root's
// own build; this script speaks only what is the coroutines face's
// own: the targets, the hierarchy, the dependencies

kotlin {
    // the same five targets as the runner itself: the await faces
    // work everywhere rhea works
    jvm()
    linuxX64()
    linuxArm64()
    macosArm64()
    mingwX64()

    // the hierarchy: the native middle layer's dispatcher (the
    // default pool on every native, the IO pool on the JVM), and the
    // POSIX tier's own layer — the fork machinery's faces, the await's
    // own proofs (the tier's tests ride the posix targets)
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
                // the one-way dependency: the coroutines face knows
                // the runner, never the reverse; `api` because the
                // await signatures wear the runner's own types
                api(project(":rhea"))
                implementation(libs.kotlinx.coroutines)
            }
        }
        commonTest {
            dependencies {
                implementation(kotlin("test"))
                implementation(libs.kotlinx.coroutines)
            }
        }
        jvmTest {
            // the family's own fixture: the runner's JVM suite's
            // child, the vehicle the await face's portable proofs
            // ride — the same directory the runner's own suite
            // compiles, so the family has one child, not one per
            // module
            kotlin.srcDir(rootProject.file("rhea/src/jvmTestFixtures/kotlin"))
        }
    }
}
