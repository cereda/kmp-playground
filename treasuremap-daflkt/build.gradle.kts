// SPDX-License-Identifier: BSD-3-Clause
import org.jetbrains.dokka.gradle.tasks.DokkaGeneratePublicationTask
import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.dokka)
    alias(libs.plugins.detekt)
    alias(libs.plugins.spotless)
    alias(libs.plugins.tapmoc)
    id("maven-publish") // a Gradle built-in: no version, not in the catalog
}

description =
    "Filter TreasureMap collections with DaFLKt, the natural-language data filtering language: " +
    "daflkt queries evaluated as predicates over TreasureMap queries."

// tapmoc: applied here, configured at the root's subprojects block (see the library module's note).
// WITHOUT it the module compiles at the host JVM's level (a Java-17 bench runtime then refuses its classes).

kotlin {
    explicitApi()

    // the same nine targets daflkt (and the library) run: the adapter is pure common code over both.
    jvm()

    js {
        // Mocha's default of 2 s per test is far too short for the heavier suites
        nodejs { testTask { useMocha { timeout = "300s" } } }
        browser()
    }

    @OptIn(ExperimentalWasmDsl::class)
    wasmJs {
        nodejs()
        browser()
    }

    linuxX64()
    linuxArm64()
    mingwX64()
    macosArm64()
    iosArm64()
    iosSimulatorArm64()

    sourceSets {
        commonMain.dependencies {
            api(project(":treasuremap")) // the published artifact carries org.islandoftex:treasuremap:<version>
            api(libs.daflkt)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.coroutines.test)
            implementation(libs.serialization.core)
            implementation(libs.atomicfu) // the copied SyncFileSystem test helper locks through atomicfu
            implementation(libs.okio.fakefilesystem)
        }
    }
}

// The module hygiene (license headers, ktlint, detekt on this module's sources) is configured by the
// ROOT build script's subprojects block — the library's detekt rules (the harness ratchets do not exist
// here). The gate depends on this project's spotlessCheck, detekt and jvmTest whenever -Pdaflkt includes it.

dokka {
    moduleName.set(project.name)
    dokkaPublications.html {
        suppressInheritedMembers.set(true)
        suppressObviousFunctions.set(true)
        failOnWarning.set(true)
    }
    dokkaSourceSets.configureEach {
        reportUndocumented.set(true)
    }
}

tasks.register<Jar>("javadocJar") {
    from(tasks.named<DokkaGeneratePublicationTask>("dokkaGeneratePublicationHtml"))
    archiveClassifier.set("javadoc")
}

// The module's own group/version come from the root (allprojects). Its POM and repositories are
// centralized in the root's publishing block too — this block only adds the html-classifier doc jar.
publishing {
    publications {
        withType<MavenPublication>().configureEach {
            artifact(tasks.named("javadocJar"))
        }
    }
}
