// SPDX-License-Identifier: BSD-3-Clause
import org.gradle.api.tasks.compile.JavaCompile
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.detekt)
}

description =
    "Compile-tested examples for Cartouche's public query API. This project is " +
    "not published."

val kotlinCompatibilityVersion =
    providers.gradleProperty("cartouche.target.kotlin").get()

kotlin {
    explicitApi()

    compilerOptions {
        allWarningsAsErrors.set(
            providers
                .gradleProperty("warningsAsErrors")
                .map { value -> value.toBoolean() }
                .getOrElse(false),
        )
        apiVersion.set(KotlinVersion.KOTLIN_2_4)
        languageVersion.set(KotlinVersion.KOTLIN_2_4)
        jvmTarget.set(JvmTarget.JVM_11)
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
}

tasks.withType<JavaCompile>().configureEach {
    options.release.set(11)
}

dependencies {
    implementation(project(":cartouche"))
    implementation(project(":cartouche-cache"))
    implementation("org.jetbrains.kotlin:kotlin-stdlib:$kotlinCompatibilityVersion")
}
