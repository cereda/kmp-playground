// SPDX-License-Identifier: BSD-3-Clause
@file:OptIn(ExperimentalKotlinGradlePluginApi::class)

import org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.tapmoc)
    alias(libs.plugins.dokka)
    alias(libs.plugins.detekt)
    alias(libs.plugins.kover)
    alias(libs.plugins.maven.publish)
}

description =
    "Cartouche's optional caching face: backend-neutral inspection and probe cache ports, " +
    "in-memory, file, and TreasureMap storage, and the caching backend decorator."

val kotlinCompatibilityVersion =
    providers.gradleProperty("cartouche.target.kotlin").get()

kotlin {
    jvm()
    linuxX64()
    linuxArm64()
    macosArm64()
    mingwX64()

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
            }
        }
    }

    sourceSets {
        commonMain {
            dependencies {
                api(project(":cartouche-api"))
                api(project(":cartouche-engine"))
                implementation(libs.cachemap)
                implementation(libs.kotlinx.coroutines)
                implementation(libs.okio)
                implementation(libs.serialization.core)
                implementation(libs.treasuremap)
                implementation("org.jetbrains.kotlin:kotlin-stdlib:$kotlinCompatibilityVersion")
            }
        }
        commonTest {
            dependencies {
                implementation(kotlin("test"))
                implementation(libs.okio.fakefilesystem)
                implementation(libs.kotlinx.coroutines)
            }
        }
    }
}
