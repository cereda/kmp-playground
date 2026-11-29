// SPDX-License-Identifier: BSD-3-Clause
import org.gradle.api.GradleException
import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.gradle.api.tasks.testing.logging.TestLogEvent
import org.jetbrains.dokka.gradle.DokkaExtension
import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.detekt)
    alias(libs.plugins.dokka)
    alias(libs.plugins.kover)
    alias(libs.plugins.tapmoc)
    alias(libs.plugins.spotless)
    alias(libs.plugins.maven.publish)
}

description = "A pure-Kotlin Multiplatform embedded key-value database (an LSM tree, the Island of TeX's TreasureMap)."

// tapmoc: the plugin is applied here (its enforcement is per application — see the root's subprojects
// block, where the CONFIGURATION lives once, reading the profiles from gradle.properties).

kotlin {
    // Every public declaration must say so explicitly (and have an explicit type): the public API is deliberate.
    explicitApi()

    jvm()
    js {
        // Mocha's default of 2 s per test is far too short for the heavier suites (crash sweeps, stress runs).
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
            api(libs.okio)
            api(libs.coroutines.core)
            api(libs.serialization.core)
            api(libs.serialization.protobuf)
            implementation(libs.atomicfu)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.okio.fakefilesystem)
            implementation(libs.coroutines.test)
        }
    }
}

// The documentation must build clean: a broken KDoc link or an undocumented public member fails the gate.
extensions.configure<DokkaExtension> {
    dokkaPublications.named("html") {
        failOnWarning.set(true)
        suppressInheritedMembers.set(true)
        suppressObviousFunctions.set(true)
    }
    dokkaSourceSets.configureEach {
        reportUndocumented.set(true)
    }
}

kover {
    // The line floor is Kover-native (the plain `minBound(97)` means "lines, covered percentage"). The
    // branch floor is enforced by checkCoverageFloors below, because this build cannot import Kover's DSL
    // types (detekt's resolve, Kover's do not — an unresolved puzzle not worth chasing). The JVM-run
    // baseline (all common tests plus the JVM-only ones) was 96.5% lines and 81.5% branches here; the
    // branch floor rises with the coverage (84 at the count-differential branch work, 85 with the Cmp
    // float-edge tests) — ratchet the numbers upward as the coverage grows.
    reports {
        verify {
            rule {
                minBound(97)
            }
        }
    }
}

// Branch coverage floor for the gate: the same idea as Kover's own verification, parsed out of its XML report
// (the overall figures are the first counters in the file). The task fails when a change regresses below the bar.
val minBranchCoverage = 85

val checkCoverageFloors =
    tasks.register("checkCoverageFloors") {
        group = "verification"
        description = "Branch coverage floor for the JVM run (Kover's XML report)."
        dependsOn(tasks.named("koverXmlReportJvm"))
        mustRunAfter(tasks.named("jvmTest")) // the report needs this run's instrumented data
        val report = layout.projectDirectory.file("build/reports/kover/reportJvm.xml")
        val floor = minBranchCoverage // a LOCAL capture: the configuration cache may not serialize script-scope references
        doLast {
            // The report's overall counters are its LAST counters on the top level (nested packages carry
            // theirs first), which is what the `last` match here takes.
            val text = report.asFile.readText()
            val m =
                Regex("""<counter type="BRANCH"[^>]*missed="(\d+)"[^>]*covered="(\d+)"[^>]*/>""")
                    .findAll(text)
                    .lastOrNull()
                    ?: throw GradleException("no branch coverage counter found in ${report.asFile}")
            val missed = m!!.groupValues[1].toInt()
            val covered = m.groupValues[2].toInt()
            val total = missed + covered
            if (total == 0) throw GradleException("no branch coverage data in ${report.asFile}")
            val pct = covered * 100 / total
            if (pct < floor) {
                throw GradleException(
                    "branch coverage is $pct% (missed $missed, covered $covered), the gate floor is $floor%: " +
                        "add tests for the branches a change left dark, or lower the floor deliberately ONCE the new " +
                        "baseline is honest.",
                )
            }
            println("branch coverage floor ok: $pct% (floor $floor%)")
        }
    }

// Print the full assertion message and stack trace of failing tests (the default output hides the message).
tasks.withType<org.gradle.api.tasks.testing.Test>().configureEach {
    testLogging {
        events(
            TestLogEvent.FAILED,
            TestLogEvent.PASSED,
            TestLogEvent.SKIPPED,
            TestLogEvent.STANDARD_ERROR,
            TestLogEvent.STANDARD_OUT,
        )
        exceptionFormat = TestExceptionFormat.FULL
        showCauses = true
        showStackTraces = true
    }
    // scripts/make-golden.sh passes -PupdateGolden=true; ordinary runs never regenerate the golden databases
    systemProperty("golden.update", rootProject.providers.gradleProperty("updateGolden").getOrElse("false"))
}

// The browser suites need a real Chromium, which many machines (and this repository's CI images) do not have: they are
// opt-in with -Pbrowser, so `build` and `check` pass everywhere and the suites still run where a browser exists.
// The node suites (jsNodeTest, wasmJsNodeTest) are always on.
listOf("jsBrowserTest", "wasmJsBrowserTest").forEach { name ->
    tasks.matching { it.name == name }.configureEach {
        // a LOCAL provider capture: the configuration cache may not serialize script-scope references
        // (the same recipe as checkCoverageFloors - the cold `build` caught what the gate's task graph,
        // which does not contain the browser tasks, never stored)
        val wanted = rootProject.providers.gradleProperty("browser")
        onlyIf {
            if (wanted.isPresent) {
                true
            } else {
                it.logger.lifecycle("skipped ${it.name}: the browser suites need a real Chromium; run with -Pbrowser to include them")
                false
            }
        }
    }
}

// The golden databases in src/jvmTest/resources/golden are the on-disk format contract of GoldenTest:
// their absence is a precondition failure, checked BEFORE any test runs (so the run stops with one clear
// message instead of failing mid-suite), and test runs never write them as a side effect — generation is
// deliberate (scripts/make-golden.sh, reviewed and committed).
val checkGoldenDatabases =
    tasks.register("checkGoldenDatabases") {
        group = "verification"
        description = "Precondition for the JVM test run: the committed golden databases must exist and look complete."
        val directoryDatabase = layout.projectDirectory.dir("src/jvmTest/resources/golden/directory")
        val singleFileDatabase = layout.projectDirectory.file("src/jvmTest/resources/golden/single-file/golden.tmap")
        doLast {
            val problems = mutableListOf<String>()
            if (!directoryDatabase.file("MANIFEST").asFile.isFile) problems += "directory/MANIFEST"
            val tableFiles =
                directoryDatabase.asFile
                    ?.list { _, name -> name.endsWith(".sst") }
                    ?.toList()
                    .orEmpty()
            if (tableFiles.isEmpty()) problems += "directory/*.sst"
            val walFiles =
                directoryDatabase.asFile
                    ?.list { _, name -> name.endsWith(".wal") }
                    ?.toList()
                    .orEmpty()
            if (walFiles.isEmpty()) problems += "directory/*.wal"
            if (!singleFileDatabase.asFile.isFile || singleFileDatabase.asFile.length() == 0L) {
                problems += "single-file/golden.tmap"
            }
            if (problems.isNotEmpty()) {
                throw GradleException(
                    "GoldenTest's committed databases are missing from src/jvmTest/resources/golden " +
                        "(not found: ${problems.joinToString()}). They are THE on-disk format contract: restore them " +
                        "from the repository, or regenerate them deliberately with scripts/make-golden.sh and commit " +
                        "the reviewed result.",
                )
            }
        }
    }

tasks.matching { it.name == "jvmTest" }.configureEach {
    dependsOn(checkGoldenDatabases)
}
