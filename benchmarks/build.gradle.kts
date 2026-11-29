// SPDX-License-Identifier: BSD-3-Clause
import org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi

// The module hygiene (license headers, ktlint, detekt on this module's sources) is configured by the
// ROOT build script's subprojects block: detekt gets the library's rules PLUS the harness-sized ratchets
// (detekt-bench.yml, included by the root when it ships).
plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.serialization)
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
        mainRun { mainClass.set("org.islandoftex.treasuremap.bench.MainKt") }
    }

    linuxX64 { binaries { executable { entryPoint = "org.islandoftex.treasuremap.bench.main" } } }
    macosArm64 { binaries { executable { entryPoint = "org.islandoftex.treasuremap.bench.main" } } }
    mingwX64 { binaries { executable { entryPoint = "org.islandoftex.treasuremap.bench.main" } } }

    sourceSets {
        commonMain.dependencies {
            implementation(project(":treasuremap"))
            implementation(project(":treasuremap-daflkt")) // the daflkt scenario measures the adapter
            implementation(libs.okio)
            implementation(libs.coroutines.core)
            implementation(libs.serialization.core)
        }
    }
}

// The module hygiene is configured by the root build script's subprojects block (detekt gets the harness ratchets).

tasks.withType<JavaExec>().configureEach {
    jvmArgs("-Xms1g", "-Xmx3g")
    // -Pjfr=/path/run.jfr records a Java Flight Recorder profile of the run (see scripts/jfr-top.sh). DebugNonSafepoints makes
    // the samples point at the real line instead of the nearest safepoint, which matters for tight loops like LZ4.
    (findProperty("jfr") as String?)?.let {
        jvmArgs(
            "-XX:+UnlockDiagnosticVMOptions",
            "-XX:+DebugNonSafepoints",
            "-XX:StartFlightRecording=filename=$it,settings=profile,dumponexit=true",
        )
    }
}
