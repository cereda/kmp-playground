// SPDX-License-Identifier: BSD-3-Clause
@file:OptIn(ExperimentalKotlinGradlePluginApi::class)

import org.gradle.api.tasks.JavaExec
import org.gradle.api.tasks.testing.Test
import org.gradle.api.tasks.testing.logging.TestLogEvent
import org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.tapmoc)
    alias(libs.plugins.dokka)
    alias(libs.plugins.detekt)
    alias(libs.plugins.kover)
    alias(libs.plugins.maven.publish)
    alias(libs.plugins.resources)
}

description =
    "Cartouche's first-party TeX-engine backend: focused inspection documents, " +
    "engine process execution, and typed output parsing."

val kotlinCompatibilityVersion =
    providers.gradleProperty("cartouche.target.kotlin").get()
val liveTexEnabled = providers.environmentVariable("CARTOUCHE_LIVE_TEX").orNull == "true"
val assetGenerationEnabled =
    providers
        .gradleProperty("cartouche.generateTexEngineAssets")
        .map { value -> value == "true" }
        .orElse(
            providers
                .environmentVariable("CARTOUCHE_GENERATE_TEX_ASSETS")
                .map { value -> value == "true" },
        ).getOrElse(false)

kotlin {
    val jvmTarget = jvm()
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

    sourceSets {
        commonMain {
            dependencies {
                api(project(":cartouche-api"))
                implementation("org.jetbrains.kotlin:kotlin-stdlib:$kotlinCompatibilityVersion")
            }
        }
        commonTest {
            kotlin.srcDir("src/commonParityTest/kotlin")
            resources.srcDir(rootProject.file("docs"))
            dependencies {
                implementation(kotlin("test"))
                implementation(libs.resources)
            }
        }
        jvmTest {
            kotlin.srcDir("src/jvmTeXSupport/kotlin")
        }
    }

    val jvmMainCompilation = jvmTarget.compilations.getByName("main")
    val contractTestCompilation =
        jvmTarget.compilations.create("texEngineContractTest") {
            defaultSourceSet {
                kotlin.srcDir("src/jvmTexEngineContractTest/kotlin")
                kotlin.srcDir("src/jvmTeXSupport/kotlin")
                kotlin.srcDir("src/commonParityTest/kotlin")
                resources.srcDir("src/jvmTexEngineContractTest/resources")
                resources.srcDir(rootProject.file("docs"))
                dependencies {
                    implementation(kotlin("test")) {
                        capabilities {
                            requireCapability("org.jetbrains.kotlin:kotlin-test-framework-junit5")
                        }
                    }
                    implementation(project(":cartouche-api"))
                }
            }
            compileDependencyFiles =
                compileDependencyFiles + jvmMainCompilation.output.allOutputs
        }
    val contractTestRuntimeClasspath =
        contractTestCompilation.output.allOutputs +
            jvmMainCompilation.output.allOutputs +
            (contractTestCompilation.runtimeDependencyFiles ?: project.files())
    val assetGeneratorCompilation =
        jvmTarget.compilations.create("texEngineAssetGenerator") {
            defaultSourceSet {
                kotlin.srcDir("src/jvmTexEngineAssetGenerator/kotlin")
                kotlin.srcDir("src/jvmTeXSupport/kotlin")
                dependencies {
                    implementation(project(":cartouche-api"))
                    implementation("org.jetbrains.kotlin:kotlin-stdlib:$kotlinCompatibilityVersion")
                }
            }
            compileDependencyFiles =
                compileDependencyFiles + jvmMainCompilation.output.allOutputs
        }
    val assetGeneratorRuntimeClasspath =
        assetGeneratorCompilation.output.allOutputs +
            jvmMainCompilation.output.allOutputs +
            (assetGeneratorCompilation.runtimeDependencyFiles ?: project.files())
    val texEngineAssetsOutput = layout.buildDirectory.dir("review/tex-engine-assets")
    val texEngineAssetsCandidate =
        layout.buildDirectory.file("review/tex-engine-assets/candidates.json")

    tasks.register<Test>("texEngineContractTest") {
        group = "verification"
        description = "Validates the TeX-engine backend against installed TeX engines."
        dependsOn(contractTestCompilation.compileTaskProvider)
        testClassesDirs = contractTestCompilation.output.classesDirs
        classpath = contractTestRuntimeClasspath
        useJUnitPlatform()
        maxParallelForks = 1
        outputs.upToDateWhen { false }
        enabled = liveTexEnabled
        testLogging {
            events(
                TestLogEvent.FAILED,
                TestLogEvent.PASSED,
                TestLogEvent.SKIPPED,
            )
        }
    }

    // Compile the installed-TeX contract source in the ordinary, TeX-free
    // lifecycle so warning and compatibility checks cover it. Only its test
    // execution remains outside that lifecycle.
    tasks.named("allTests") {
        dependsOn(contractTestCompilation.compileTaskProvider)
    }

    tasks.register<JavaExec>("generateTexEngineAssets") {
        group = "verification"
        description = "Generates review candidates from installed TeX engines."
        dependsOn(assetGeneratorCompilation.compileTaskProvider)
        classpath = assetGeneratorRuntimeClasspath
        mainClass.set(
            "org.islandoftex.cartouche.engine.assets.TeXEngineAssetGeneratorKt",
        )
        val outputPath = texEngineAssetsOutput.get().asFile.absolutePath
        args(outputPath)
        outputs.dir(texEngineAssetsOutput)
        doNotTrackState("live TeX-engine assets depend on the host environment")
        enabled = assetGenerationEnabled
        doFirst {
            check(args == listOf(outputPath)) {
                "The asset generator must receive its absolute output directory."
            }
        }
        doLast {
            check(texEngineAssetsCandidate.get().asFile.isFile) {
                "The asset generator did not create its expected candidate file."
            }
        }
    }

    val actualGeneratorArguments = tasks.named<JavaExec>("generateTexEngineAssets").get().args
    val expectedGeneratorArgument = texEngineAssetsOutput.get().asFile.absolutePath
    val outputDirectoryIsAbsolute =
        texEngineAssetsOutput
            .get()
            .asFile
            .toPath()
            .isAbsolute
    val candidateIsInsideOutput =
        texEngineAssetsCandidate
            .get()
            .asFile
            .toPath()
            .startsWith(texEngineAssetsOutput.get().asFile.toPath())
    val verifyTexEngineAssetGeneratorOutputPlacement =
        tasks.register("verifyTexEngineAssetGeneratorOutputPlacement") {
            group = "verification"
            description = "Verifies the asset generator's isolated output wiring."
            doLast {
                check(actualGeneratorArguments == listOf(expectedGeneratorArgument)) {
                    "The asset generator must receive its absolute output directory."
                }
                check(outputDirectoryIsAbsolute) {
                    "The asset generator output directory must be absolute."
                }
                check(candidateIsInsideOutput) {
                    "The asset generator candidate must remain inside its isolated output directory."
                }
            }
        }

    tasks.named("allTests") {
        dependsOn(verifyTexEngineAssetGeneratorOutputPlacement)
    }
}

// The installed-TeX paths are build-only tools, not published production
// code. Keep their custom source sets out of production coverage, and exclude
// the contract's exact local task name from test instrumentation.
kover {
    currentProject {
        sources {
            excludedSourceSets.add("texEngineContractTest")
            excludedSourceSets.add("texEngineAssetGenerator")
        }
        instrumentation {
            disabledForTestTasks.add("texEngineContractTest")
        }
    }
}
