// SPDX-License-Identifier: BSD-3-Clause
@file:OptIn(ExperimentalKotlinGradlePluginApi::class)

import com.github.benmanes.gradle.versions.updates.DependencyUpdatesTask
import com.gradleup.tapmoc.TapmocExtension
import io.gitlab.arturbosch.detekt.extensions.DetektExtension
import kotlinx.kover.gradle.plugin.dsl.CoverageUnit
import org.gradle.api.credentials.HttpHeaderCredentials
import org.gradle.api.publish.PublishingExtension
import org.gradle.api.publish.maven.MavenPublication
import org.gradle.api.publish.maven.tasks.PublishToMavenRepository
import org.gradle.api.tasks.testing.Test
import org.gradle.api.tasks.testing.logging.TestLogEvent
import org.gradle.authentication.http.HttpHeaderAuthentication
import org.jetbrains.dokka.gradle.DokkaExtension
import org.jetbrains.dokka.gradle.engine.plugins.DokkaHtmlPluginParameters
import org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension

plugins {
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.kapt) apply false
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.tapmoc) apply false
    alias(libs.plugins.dokka) apply false
    alias(libs.plugins.detekt) apply false
    alias(libs.plugins.kover)
    alias(libs.plugins.resources) apply false
    alias(libs.plugins.shadow) apply false
    alias(libs.plugins.versions)
    alias(libs.plugins.spotless)
    alias(libs.plugins.spotless.changelog)
}

// The lockstep: the root's changelog drives every module's version.
spotlessChangelog {
    changelogFile("CHANGELOG.md")
    setAppendDashSnapshotUnless_dashPrelease(true)
    ifFoundBumpBreaking("breaking change")
    tagPrefix("v")
    commitMessage("Release v{{version}}")
    remote("origin")
}
val cartoucheVersion = spotlessChangelog.versionNext

val kotlinCompatibilityVersion =
    providers.gradleProperty("cartouche.target.kotlin").get()
// Public, immutable GitLab identifiers for Cartouche's package registries.
val cartoucheGitLabGroupId = "6123324"
val cartoucheGitLabProjectId = "90259426"

val profiles =
    VersionProfile(
        forJava = "cartouche.target.jvm",
        forKotlin = "cartouche.target.kotlin",
    )

val publishedModules =
    setOf(
        "cartouche",
        "cartouche-api",
        "cartouche-cache",
        "cartouche-texdef",
        "cartouche-engine",
    )

allprojects {
    group = "org.islandoftex"
    version = cartoucheVersion

    repositories {
        mavenCentral()
        // The Island's group registry exposes Rhea and other shared dependencies.
        maven {
            url =
                uri(
                    "https://gitlab.com/api/v4/groups/" +
                        "$cartoucheGitLabGroupId/-/packages/maven",
                )
        }
    }

    // The compiler may be newer than the supported API level. Keep every
    // published runtime on the compatibility version's standard library.
    configurations.configureEach {
        resolutionStrategy.force(
            "org.jetbrains.kotlin:kotlin-stdlib:$kotlinCompatibilityVersion",
        )
    }
}

subprojects {
    val moduleProject = this

    plugins.withId("org.jetbrains.kotlin.multiplatform") {
        extensions.configure<KotlinMultiplatformExtension> {
            // Public declarations must spell out their types and visibility.
            explicitApi()

            // The opt-in gate: -PwarningsAsErrors=true proves that every
            // module compiles without a warning on every target.
            compilerOptions {
                allWarningsAsErrors.set(
                    providers.gradleProperty("warningsAsErrors").map { it.toBoolean() }.getOrElse(false),
                )
            }
        }
    }

    plugins.withId("org.jetbrains.kotlin.multiplatform") {
        tasks.withType<Test>().configureEach {
            if (name == "jvmTest") {
                useJUnitPlatform()
                testLogging {
                    events(
                        TestLogEvent.FAILED,
                        TestLogEvent.PASSED,
                        TestLogEvent.SKIPPED,
                    )
                }
            }
        }
    }

    plugins.withId("com.gradleup.tapmoc") {
        extensions.configure<TapmocExtension> {
            java(profiles.java)
            kotlin(profiles.kotlin)
            checkDependencies()
        }
    }

    plugins.withId("io.gitlab.arturbosch.detekt") {
        extensions.configure<DetektExtension> {
            ignoreFailures = false
            buildUponDefaultConfig = true
            config.from(files(rootProject.file("detekt-config.yml")))
            source.setFrom(files("src"))
        }
    }

    plugins.withId("org.jetbrains.dokka") {
        extensions.configure<DokkaExtension> {
            dokkaPublications.named("html") {
                suppressInheritedMembers.set(true)
                suppressObviousFunctions.set(true)
                failOnWarning.set(true)
            }

            pluginsConfiguration.withType<DokkaHtmlPluginParameters>().configureEach {
                footerMessage.set("Island of TeX")
            }

            dokkaSourceSets.configureEach {
                reportUndocumented.set(true)
                skipDeprecated.set(false)
                skipEmptyPackages.set(true)

                sourceLink {
                    localDirectory.set(rootProject.file("."))
                    remoteLineSuffix.set("#L")
                    remoteUrl("https://gitlab.com/islandoftex/libraries/cartouche")
                }

                enableKotlinStdLibDocumentationLink.set(true)
                enableJdkDocumentationLink.set(true)
            }
        }
    }

    plugins.withId("org.jetbrains.kotlin.multiplatform") {
        if (moduleProject.name in publishedModules) {
            apply(plugin = "maven-publish")
        }
    }

    plugins.withId("maven-publish") {
        extensions.configure<PublishingExtension> {
            publications.withType<MavenPublication>().configureEach {
                pom {
                    name.set(moduleProject.name)
                    description.set(provider { moduleProject.description.orEmpty() })
                    inceptionYear.set("2026")
                    url.set("https://gitlab.com/islandoftex/libraries/cartouche")
                    organization {
                        name.set("Island of TeX")
                        url.set("https://gitlab.com/islandoftex")
                    }
                    licenses {
                        license {
                            name.set("""BSD 3-clause "New" or "Revised" License""")
                            url.set("https://gitlab.com/islandoftex/libraries/cartouche/blob/main/LICENSE")
                        }
                    }
                    developers {
                        developer {
                            id.set("cereda")
                            name.set("Paulo Cereda")
                            email.set("cereda@users.noreply.gitlab.com")
                            url.set("https://gitlab.com/cereda")
                            organization.set("Island of TeX")
                            organizationUrl.set("https://gitlab.com/islandoftex")
                            roles.set(listOf("Developer"))
                        }
                    }
                    scm {
                        connection.set(
                            "scm:git:https://gitlab.com/islandoftex/libraries/cartouche.git",
                        )
                        developerConnection.set(
                            "scm:git:ssh://git@gitlab.com:islandoftex/libraries/cartouche.git",
                        )
                        url.set("https://gitlab.com/islandoftex/libraries/cartouche")
                    }
                    ciManagement {
                        system.set("GitLab")
                        url.set("https://gitlab.com/islandoftex/libraries/cartouche/pipelines")
                    }
                    issueManagement {
                        system.set("GitLab")
                        url.set("https://gitlab.com/islandoftex/libraries/cartouche/-/issues")
                    }
                }
            }

            repositories {
                maven {
                    name = "GitLab"
                    url =
                        uri(
                            "https://gitlab.com/api/v4/projects/" +
                                "$cartoucheGitLabProjectId/packages/maven",
                        )
                    credentials(HttpHeaderCredentials::class) {
                        name = gitLabTokenHeader
                        value = gitLabToken.orNull.orEmpty()
                    }
                    authentication {
                        create<HttpHeaderAuthentication>("header")
                    }
                }
            }
        }
    }
}

// The coverage gate for the family's aggregate JVM suite. Never lower it
// to hide an uncovered path.
kover {
    reports {
        verify {
            rule {
                bound {
                    coverageUnits = CoverageUnit.LINE
                    minValue = 95
                }
            }
            rule {
                bound {
                    coverageUnits = CoverageUnit.BRANCH
                    minValue = 90
                }
            }
            rule {
                bound {
                    coverageUnits = CoverageUnit.INSTRUCTION
                    minValue = 95
                }
            }
        }
    }
}

// Every module's JVM and host-native suites feed the root's report.
dependencies {
    kover(project(":cartouche-api"))
    kover(project(":cartouche-cache"))
    kover(project(":cartouche-cli"))
    kover(project(":cartouche-texdef"))
    kover(project(":cartouche-engine"))
    kover(project(":cartouche"))
}

// The license headers and formatting shared by the whole family.
private val spdxHeader = "// SPDX-License-Identifier: BSD-3-Clause"

spotless {
    kotlinGradle {
        target(
            "build.gradle.kts",
            "settings.gradle.kts",
            "cartouche/build.gradle.kts",
            "cartouche-api/build.gradle.kts",
            "cartouche-benchmarks/build.gradle.kts",
            "cartouche-cache/build.gradle.kts",
            "cartouche-cli/build.gradle.kts",
            "cartouche-texdef/build.gradle.kts",
            "cartouche-engine/build.gradle.kts",
            "cartouche-examples/build.gradle.kts",
        )
        licenseHeader(
            spdxHeader,
            "(@file:|package |import |plugins |dependencyResolutionManagement |rootProject |include )",
        )
        ktlint()
        trimTrailingWhitespace()
        leadingTabsToSpaces()
        endWithNewline()
    }
    kotlin {
        target(
            "cartouche/src/**/*.kt",
            "cartouche-api/src/**/*.kt",
            "cartouche-benchmarks/src/**/*.kt",
            "cartouche-cache/src/**/*.kt",
            "cartouche-cli/src/**/*.kt",
            "cartouche-texdef/src/**/*.kt",
            "cartouche-engine/src/**/*.kt",
            "cartouche-examples/src/**/*.kt",
        )
        licenseHeader(spdxHeader, "(@file:|package |import |plugins )")
        ktlint()
        trimTrailingWhitespace()
        leadingTabsToSpaces()
        endWithNewline()
    }
}

tasks {
    withType<DependencyUpdatesTask>().configureEach {
        resolutionStrategy {
            componentSelection {
                all {
                    fun isNonStable(version: String) =
                        listOf("alpha", "beta", "rc", "cr", "m", "preview", "b", "ea")
                            .any { qualifier ->
                                version.matches(Regex("(?i).*[.-]$qualifier[.\\d-+]*"))
                            }
                    if (isNonStable(candidate.version) && !isNonStable(currentVersion)) {
                        reject("Release candidate")
                    }
                }
            }
        }
        checkForGradleUpdate = false
    }
}

val gitLabJobToken =
    providers.gradleProperty("jobToken").orElse(
        providers.environmentVariable("CI_JOB_TOKEN"),
    )
val gitLabPrivateToken =
    providers.gradleProperty("gitlabToken").orElse(
        providers.environmentVariable("GITLAB_TOKEN"),
    )
val gitLabToken = gitLabJobToken.orElse(gitLabPrivateToken)
val gitLabTokenHeader =
    if (gitLabJobToken.isPresent) "Job-Token" else "Private-Token"

allprojects {
    tasks.withType<PublishToMavenRepository>().configureEach {
        doFirst {
            if (repository.name == "GitLab") {
                require(!gitLabToken.orNull.isNullOrBlank()) {
                    "Publishing to GitLab requires CI_JOB_TOKEN, -PjobToken, " +
                        "-PgitlabToken, or GITLAB_TOKEN."
                }
            }
        }
    }
}

class VersionProfile(
    private val forJava: String,
    private val forKotlin: String,
) {
    val java: Int by lazy {
        run { extra[forJava] as String }.toInt()
    }

    val kotlin: String by lazy {
        run { extra[forKotlin] as String }
    }
}
