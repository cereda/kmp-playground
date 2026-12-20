// SPDX-License-Identifier: BSD-3-Clause
@file:OptIn(ExperimentalKotlinGradlePluginApi::class)

import com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar
import org.gradle.api.GradleException
import org.gradle.api.file.DuplicatesStrategy
import org.gradle.api.tasks.bundling.Zip
import org.gradle.jvm.tasks.Jar
import org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinNativeLink

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.tapmoc)
    alias(libs.plugins.dokka)
    alias(libs.plugins.detekt)
    alias(libs.plugins.kover)
    alias(libs.plugins.shadow)
}

description =
    "Cartouche's modern command-line interface for structured TeX inspections."

plugins.withId("maven-publish") {
    throw GradleException("cartouche-cli must not be published to Maven.")
}

val kotlinCompatibilityVersion =
    providers.gradleProperty("cartouche.target.kotlin").get()

val generatedCliVersionDirectory = layout.buildDirectory.dir("generated/cliVersion/kotlin")
val generateCliVersion =
    tasks.register("generateCliVersion") {
        val versionValue = project.version.toString()
        val outputDirectory = generatedCliVersionDirectory
        inputs.property("version", versionValue)
        outputs.dir(outputDirectory)
        doLast {
            val escapedVersion =
                versionValue
                    .replace("\\", "\\\\")
                    .replace("\"", "\\\"")
            val file = outputDirectory.get().asFile.resolve("org/islandoftex/cartouche/cli/CliVersion.kt")
            file.parentFile.mkdirs()
            file.writeText(
                """
                |// SPDX-License-Identifier: BSD-3-Clause
                |package org.islandoftex.cartouche.cli
                |
                |internal const val CARTOUCHE_CLI_VERSION: String = "$escapedVersion"
                |
                """.trimMargin(),
            )
        }
    }

kotlin {
    val jvmPlatform = jvm()
    val linuxX64Target = linuxX64()
    val linuxArm64Target = linuxArm64()
    val macosArm64Target = macosArm64()
    val mingwX64Target = mingwX64()

    applyHierarchyTemplate {
        common {
            group("jvm") {
                withJvm()
            }
            group("native") {
                group("posix") {
                    group("linux") {
                        withLinuxX64()
                        withLinuxArm64()
                    }
                    group("macos") {
                        withMacosArm64()
                    }
                }
                group("mingw") {
                    withMingwX64()
                }
            }
        }
    }

    jvmPlatform.compilerOptions {
        jvmTarget.set(JvmTarget.JVM_11)
    }
    jvmPlatform.binaries {
        executable {
            applicationName.set("cartouche")
            mainClass.set("org.islandoftex.cartouche.cli.MainKt")
        }
    }
    listOf(linuxX64Target, linuxArm64Target, macosArm64Target, mingwX64Target).forEach { target ->
        configureNativeCliTarget(target)
    }

    sourceSets {
        commonMain {
            kotlin.srcDir(generateCliVersion)
            dependencies {
                implementation(project(":cartouche-api"))
                implementation(project(":cartouche"))
                implementation(project(":cartouche-cache"))
                implementation(libs.clikt)
                implementation(libs.homeport)
                implementation(libs.kotlinx.coroutines)
                implementation(libs.mordant)
                implementation(libs.serialization.json)
                implementation("org.jetbrains.kotlin:kotlin-stdlib:$kotlinCompatibilityVersion")
            }
        }
        commonTest {
            dependencies {
                implementation(kotlin("test"))
                implementation(project(":cartouche-texdef"))
                implementation(libs.kotlinx.coroutines)
            }
        }
        named("jvmMain") {
            dependencies {
                implementation(libs.jna)
            }
        }
    }
}

fun configureNativeCliTarget(target: KotlinNativeTarget) {
    target.binaries.executable {
        entryPoint = "org.islandoftex.cartouche.cli.main"
        baseName = "cartouche"
    }
}

fun registerNativeDistZip(
    targetName: String,
    archivePlatform: String,
    executableName: String,
) {
    val linkTask =
        tasks.named<KotlinNativeLink>(
            "linkReleaseExecutable${targetName.replaceFirstChar { it.uppercase() }}",
        )
    val executableFile = linkTask.flatMap { task -> task.outputFile }
    val folderName = "cartouche-${project.version}-$archivePlatform"
    tasks.register<Zip>("${targetName}DistZip") {
        group = "distribution"
        description = "Packages the $archivePlatform native Cartouche CLI distribution."
        archiveFileName.set("cartouche-${project.version}-$archivePlatform.zip")
        destinationDirectory.set(layout.buildDirectory.dir("distributions"))
        dependsOn(linkTask)
        from(executableFile) {
            into("$folderName/bin")
            rename { executableName }
            filePermissions {
                unix("rwxr-xr-x")
            }
        }
    }
}

registerNativeDistZip("linuxX64", "linux-x64", "cartouche")
registerNativeDistZip("linuxArm64", "linux-arm64", "cartouche")
registerNativeDistZip("macosArm64", "macos-arm64", "cartouche")
registerNativeDistZip("mingwX64", "windows-x64", "cartouche.exe")

tasks.named<Jar>("jvmJar") {
    manifest.attributes(
        "Implementation-Title" to "cartouche",
        "Implementation-Version" to project.version.toString(),
    )
}

tasks.named<ShadowJar>("shadowJar") {
    archiveBaseName.set("cartouche")
    archiveAppendix.set("with-deps")
    archiveClassifier.set("")
    duplicatesStrategy = DuplicatesStrategy.INCLUDE
    mainClass.set("org.islandoftex.cartouche.cli.MainKt")
    manifest.attributes(
        "Implementation-Title" to "cartouche",
        "Implementation-Version" to provider { project.version.toString() },
        "Main-Class" to "org.islandoftex.cartouche.cli.MainKt",
        // JNA-backed terminal detection may use restricted native calls on newer JDKs.
        "Enable-Native-Access" to "ALL-UNNAMED",
    )
    // Keep ServiceLoader-discovered terminal and JNA classes merged and present.
    mergeServiceFiles()
}

tasks.named<Zip>("jvmDistZip") {
    from(tasks.named<ShadowJar>("shadowJar")) {
        into("cartouche-${project.version}-jvm")
    }
}
