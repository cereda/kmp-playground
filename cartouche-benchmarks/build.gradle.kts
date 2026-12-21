// SPDX-License-Identifier: BSD-3-Clause
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.kapt)
}

description = "Cartouche's opt-in in-process JMH microbenchmarks."

val kotlinCompatibilityVersion =
    providers.gradleProperty("cartouche.target.kotlin").get()

java {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_11)
    }
}

dependencies {
    implementation(project(":cartouche-api"))
    implementation(project(":cartouche"))
    implementation(project(":cartouche-cache"))
    implementation("org.jetbrains.kotlin:kotlin-stdlib:$kotlinCompatibilityVersion")
    implementation(libs.jmh.core)
    kapt(libs.jmh.generator)
}

tasks.register<JavaExec>("jmh") {
    group = "verification"
    description = "Runs the in-process JMH microbenchmarks."
    mainClass.set("org.openjdk.jmh.Main")
    classpath = sourceSets["main"].runtimeClasspath
}

tasks.register<JavaExec>("engineProfile") {
    group = "verification"
    description = "Profiles engine-backend phases, process launches, and probe cache activity."
    mainClass.set("org.islandoftex.cartouche.benchmarks.EngineProfileKt")
    classpath = sourceSets["main"].runtimeClasspath
}
