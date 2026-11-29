// SPDX-License-Identifier: BSD-3-Clause
import com.github.benmanes.gradle.versions.updates.DependencyUpdatesTask
import io.gitlab.arturbosch.detekt.Detekt
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.api.credentials.HttpHeaderCredentials
import org.gradle.api.publish.PublishingExtension
import org.gradle.api.publish.maven.MavenPublication
import org.gradle.authentication.http.HttpHeaderAuthentication

// The plugin ids resolve from the version catalog, so ids appear only in gradle/libs.versions.toml;
// plugins.withId(pluginId(alias)) can never drift apart from the id the catalog declares.
fun pluginId(alias: String): String =
    the<VersionCatalogsExtension>()
        .named("libs")
        .findPlugin(alias)
        .get()
        .get()
        .pluginId

plugins {
    // the classpath every module's plugin shares (the moonlight pattern: one classloader, so the plugins'
    // cross-references — detekt's Kotlin/Multiplatform wiring, dokka's, kover's — resolve); the modules
    // apply their own instances by alias. maven-publish is a Gradle core plugin: always available.
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.dokka) apply false
    alias(libs.plugins.detekt) apply false
    alias(libs.plugins.kover) apply false
    alias(libs.plugins.tapmoc) apply false

    // the root's own plugins
    alias(libs.plugins.spotless)
    alias(libs.plugins.spotless.changelog)
    alias(libs.plugins.versions)
}

description = "TreasureMap: a pure-Kotlin Multiplatform embedded key-value database (an LSM tree, the Island of TeX's)."

spotlessChangelog {
    changelogFile("CHANGELOG.md")
    setAppendDashSnapshotUnless_dashPrelease(true)
    ifFoundBumpBreaking("breaking change")
    tagPrefix("v")
    commitMessage("Release v{{version}}")
    remote("origin")
    branch("main")
}

allprojects {
    group = "org.islandoftex"
    version = rootProject.spotlessChangelog.versionNext
}

// License header for spotless
private object LicenseDescriptor {
    const val COMMENT = "// SPDX-License-Identifier: BSD-3-Clause"
    const val DELIMITER = "(package|import|open|module|plugins|pluginManagement|dependencyResolutionManagement) "
}

// The root has no sources of its own — only its Gradle scripts are linted (the modules' hygiene comes from
// the subprojects block below).
spotless {
    kotlinGradle {
        with(LicenseDescriptor) {
            licenseHeader(COMMENT, DELIMITER)
        }
        target("build.gradle.kts", "settings.gradle.kts")
        ktlint()
        trimTrailingWhitespace()
        leadingTabsToSpaces()
        endWithNewline()
    }
}

// The dependency-updates report covers every module that applies the versions plugin; the pinned modules
// (gradle.properties: treasuremap.pinned) keep it silent about deliberately held-back versions. The local
// val is a configuration-time construction (the closure may not serialize script-scope references).
allprojects {
    tasks.withType<DependencyUpdatesTask>().configureEach {
        val pinnedHere = PinnedModules(forCollection = "treasuremap.pinned")
        rejectVersionIf {
            fun isNonStable(version: String) =
                listOf("alpha", "beta", "rc", "cr", "m", "preview", "b", "ea")
                    .any { qualifier ->
                        version.matches(Regex("(?i).*[.-]$qualifier[.\\d-+]*"))
                    }

            (isNonStable(candidate.version) && !isNonStable(currentVersion)) ||
                pinnedHere.match(candidate.group, candidate.module, candidate.version, currentVersion)
        }

        checkForGradleUpdate = false
    }
}

// The publishing story, in ONE place: every module that applies maven-publish (the `treasuremap` library
// and `treasuremap-daflkt`) gets the same POM and the same repository — the Island of TeX GitLab package
// registry (project 88444416, the one the README's Installation section points consumers at) plus
// mavenLocal.
// The benchmarks apply no maven-publish, so they have no publications and no publish tasks: they cannot
// publish even by accident.
subprojects {
    plugins.withId(pluginId("maven-publish")) {
        extensions.configure<PublishingExtension> {
            publications.withType<MavenPublication>().configureEach {
                pom {
                    name.set(
                        when (project.name) {
                            "treasuremap" -> "TreasureMap"
                            "treasuremap-daflkt" -> "TreasureMap daflkt adapter"
                            else -> project.name
                        },
                    )
                    description.set(project.description)
                    inceptionYear.set("2026")
                    url.set("https://gitlab.com/islandoftex/libraries/treasuremap")
                    organization {
                        name.set("Island of TeX")
                        url.set("https://gitlab.com/islandoftex")
                    }
                    licenses {
                        license {
                            name.set("""BSD 3-clause "New" or "Revised" License""")
                            url.set("https://gitlab.com/islandoftex/libraries/treasuremap/blob/main/LICENSE")
                        }
                    }
                    scm {
                        connection.set("scm:git:git://gitlab.com/islandoftex/libraries/treasuremap.git")
                        developerConnection.set("scm:git:ssh://git@gitlab.com:islandoftex/libraries/treasuremap.git")
                        url.set("https://gitlab.com/islandoftex/libraries/treasuremap")
                    }
                    ciManagement {
                        system.set("GitLab")
                        url.set("https://gitlab.com/islandoftex/libraries/treasuremap/pipelines")
                    }
                    issueManagement {
                        system.set("GitLab")
                        url.set("https://gitlab.com/islandoftex/libraries/treasuremap/issues")
                    }
                }
            }

            repositories {
                maven {
                    name = "GitLab"
                    url = uri("https://gitlab.com/api/v4/projects/88444416/packages/maven")
                    credentials(HttpHeaderCredentials::class) {
                        if (project.hasProperty("jobToken")) {
                            name = "Job-Token"
                            value = project.property("jobToken").toString()
                        } else {
                            name = "Job-Token"
                            value = ""
                        }
                    }
                    authentication {
                        create<HttpHeaderAuthentication>("header")
                    }
                }
                mavenLocal()
            }
        }
    }
}

// The opt-in modules' shared hygiene, configured HERE (the moonlight pattern: the root build script drives
// the modules, ids resolve through the catalog): the license headers, ktlint and whitespace rules for the
// module's own Kotlin and Gradle sources, and detekt on the conventional source directories that exist.
// detekt-config.yml applies everywhere; detekt-bench.yml (the harness-sized ratchets) joins in for the
// harness modules only — the library module keeps the library's own rules. Subprojects only: the root's
// own spotless block lives above and differs.
subprojects {
    plugins.withId(pluginId("spotless")) {
        extensions.configure<com.diffplug.gradle.spotless.SpotlessExtension> {
            kotlinGradle {
                licenseHeader(
                    "// SPDX-License-Identifier: BSD-3-Clause",
                    "(package|import|open|module|plugins|pluginManagement|dependencyResolutionManagement) ",
                )
                target("*.gradle.kts")
                ktlint()
                trimTrailingWhitespace()
                leadingTabsToSpaces()
                endWithNewline()
            }
            kotlin {
                target("src/**/*.kt")
                licenseHeader("// SPDX-License-Identifier: BSD-3-Clause")
                ktlint()
                trimTrailingWhitespace()
                leadingTabsToSpaces()
                endWithNewline()
            }
        }
    }
    plugins.withId(pluginId("kotlin-multiplatform")) {
        // The browser suites need a real Chromium, which many machines (and this repository's CI images)
        // do not have: they are opt-in with -Pbrowser, so `build` and `check` pass everywhere and the
        // suites still run where a browser exists. The node suites (jsNodeTest, wasmJsNodeTest) are
        // always on. As root (GitLab's Docker executor) the browser launcher needs the no-sandbox recipe.
        listOf("jsBrowserTest", "wasmJsBrowserTest").forEach { name ->
            tasks.matching { it.name == name }.configureEach {
                // a LOCAL provider capture: the configuration cache may not serialize script-scope references
                val wanted = providers.gradleProperty("browser")
                onlyIf {
                    if (wanted.isPresent) {
                        true
                    } else {
                        it.logger.lifecycle(
                            "skipped ${'$'}{it.name}: the browser suites need a real Chromium; run with -Pbrowser to include them",
                        )
                        false
                    }
                }
            }
        }
    }
    plugins.withId(pluginId("tapmoc")) {
        // tapmoc's enforcement must be APPLIED in every compiling module (a root-only application was
        // tried and empirically does not reach the module compilations — moonlight has the same gap:
        // its core module ships host-JVM bytecode while its profile claims 11) — but the CONFIGURATION
        // lives here once: the profiles come from the root's gradle.properties (the Java level and the
        // Kotlin language/API version, not the compiler version, which is the KGP's own).
        extensions.configure<com.gradleup.tapmoc.TapmocExtension> {
            java((rootProject.property("treasuremap.target.jvm") as String).toInt())
            kotlin(rootProject.property("treasuremap.target.kotlin") as String)
            checkDependencies()
        }
    }
    plugins.withId(pluginId("detekt")) {
        extensions.configure<io.gitlab.arturbosch.detekt.extensions.DetektExtension> {
            allRules = false
            buildUponDefaultConfig = true
            source.from(
                listOf(
                    "src/commonMain/kotlin",
                    "src/commonTest/kotlin",
                    "src/jvmMain/kotlin",
                    "src/nativeMain/kotlin",
                    "src/jvmTest/kotlin",
                ).filter { file(it).exists() },
            )
            val configs = mutableListOf(rootProject.file("detekt-config.yml"))
            if (name in setOf("benchmarks", "benchmarks-compare")) {
                rootProject.file("detekt-bench.yml").takeIf { it.exists() }?.let { configs += it }
            }
            config.from(files(configs))
        }
    }
    tasks.withType<Detekt>().configureEach {
        // the Detekt class is on the classpath via the apply-false plugin declaration above
        jvmTarget = rootProject.property("treasuremap.target.jvm") as String
    }
}

// The quality gate for a change: a curated list rather than `check` (which pulls in the browser suites, and
// those need headless Chrome — see scripts/test-all.sh for a full sweep on a browser-equipped machine).
// Both published modules (the library and the daflkt adapter) are gated on every run; the benchmarks stay
// opt-in (-Pbench/-Pcompare) — they are the measuring instruments, not artifacts.
tasks.register("gate") {
    group = "verification"
    description =
        "The quality gate for a change: the library module's spotless, detekt, tapmoc, kover, strict Dokka " +
        "and jvmTest (with the golden-database precondition), the adapter's spotless/detekt/jvmTest, the " +
        "root's changelogCheck, and the coverage floors — plus the benchmarks' checks whenever their flags " +
        "include them."
    dependsOn(
        ":treasuremap:jvmTest",
        ":treasuremap:detekt",
        ":treasuremap:spotlessCheck",
        ":treasuremap:koverVerify",
        ":treasuremap:tapmocCheckDependencies",
        tasks.named("changelogCheck"),
        ":treasuremap:dokkaGeneratePublicationHtml",
        ":treasuremap-daflkt:dokkaGeneratePublicationHtml",
        ":treasuremap:checkCoverageFloors",
        ":treasuremap-daflkt:jvmTest",
        ":treasuremap-daflkt:detekt",
        ":treasuremap-daflkt:spotlessCheck",
    )
}

// The opt-in bench modules get the same lint hygiene whenever their flags include them: -Pbench brings the
// harness, -Pcompare brings it plus the engine comparison. Without the flags the projects do not exist and
// the gate stays library-only (and free of the engines' dependencies).
if (providers.gradleProperty("bench").isPresent || providers.gradleProperty("compare").isPresent) {
    tasks.named("gate") {
        dependsOn(":benchmarks:detekt", ":benchmarks:spotlessCheck")
    }
}
if (providers.gradleProperty("compare").isPresent) {
    tasks.named("gate") {
        dependsOn(":benchmarks-compare:detekt", ":benchmarks-compare:spotlessCheck")
    }
}

if (!project.hasProperty("jobToken")) {
    // warn only when a publish task was actually requested (a configuration-time warning would pollute every build)
    gradle.taskGraph.whenReady {
        if (allTasks.any { it.name.startsWith("publish") && !it.name.contains("MavenLocal") }) {
            logger.warn(
                """
                Island of TeX ----------------------------------------------
                Will be unable to publish (jobToken missing)
                Pass -PjobToken=... (CI: -PjobToken=${'$'}CI_JOB_TOKEN).
                ------------------------------------------------------------
                """.trimIndent(),
            )
        }
    }
}

/**
 * Parses the pinned modules from the `gradle.properties` key given by [forCollection]
 * (a comma-separated list of `group:module`) so the dependency-updates task can reject
 * upgrades of those modules — the kibtex/arara pattern: a pin keeps `dependencyUpdates`
 * silent about a version the project deliberately holds back (notably
 * `org.islandoftex:daflkt`, which `treasuremap-daflkt` is built against).
 *
 * The modules are read EAGERLY (at construction, i.e. configuration time): a task closure
 * capturing this object must not touch the project at execution time (the configuration
 * cache forbids it).
 *
 * @param forCollection the `gradle.properties` key holding the pinned modules.
 */
class PinnedModules(
    private val forCollection: String,
) {
    /** The pinned modules, grouped by group id, read eagerly at construction time. */
    private val collection: Map<String, Set<String>> =
        run { extra[forCollection] as String }
            .splitToSequence(",")
            .map { it.trim().split(":", limit = 2) }
            .groupBy({ it.first() }, { it.last() })
            .mapValues { (_, v) -> v.toSet() }

    /** Returns `true` when [candidateVersion] differs from [currentVersion] and the module is pinned. */
    fun match(
        groupToMatch: String,
        moduleToMatch: String,
        candidateVersion: String,
        currentVersion: String,
    ): Boolean =
        candidateVersion != currentVersion &&
            collection[groupToMatch]?.contains(moduleToMatch) == true
}
