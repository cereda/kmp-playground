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
    "Cartouche's backend-neutral API: domain values, inspection requests and " +
    "results, scope contracts, and the contracts shared by inspection backends."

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
                implementation("org.jetbrains.kotlin:kotlin-stdlib:$kotlinCompatibilityVersion")
            }
        }
        commonTest {
            dependencies {
                implementation(kotlin("test"))
            }
        }
    }
}
