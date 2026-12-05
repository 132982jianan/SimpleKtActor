@file:OptIn(ExperimentalKotlinGradlePluginApi::class)

import org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi

repositories {
    maven { url = uri("https://maven.aliyun.com/repository/public") }
    maven { url = uri("https://maven.aliyun.com/repository/central") }
    mavenCentral()
    maven { url = uri("https://mirrors.cloud.tencent.com/nexus/repository/maven-public/") }
    mavenLocal()
}

plugins {
    id("java-library")
    kotlin("jvm")
    kotlin("plugin.serialization")
    idea
}

version = ""
java.sourceCompatibility = JavaVersion.VERSION_21
java.targetCompatibility = JavaVersion.VERSION_21
java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}

kotlin {
    compilerOptions {
        freeCompilerArgs.add("-Xnested-type-aliases")
        freeCompilerArgs.add("-Xconsistent-data-class-copy-visibility")
        freeCompilerArgs.add("-Xannotation-default-target=param-property")
        optIn = listOf(
            "kotlin.time.ExperimentalTime",
            "kotlinx.serialization.ExperimentalSerializationApi",
            "io.lettuce.core.ExperimentalLettuceCoroutinesApi",
        )
    }
}

tasks.withType(JavaCompile::class.java) {
    options.encoding = "UTF-8"
    options.compilerArgs.addAll(listOf("-Xmaxerrs", "1000", "-Xmaxwarns", "1000"))
}

tasks.withType(Javadoc::class.java) {
    options.encoding = "UTF-8"
}

tasks.test {
    useJUnitPlatform()
}

configurations.configureEach {
    resolutionStrategy.dependencySubstitution {
        substitute(module("org.mongodb:bson-kotlinx")).using(project(":bson-kotlinx"))
    }
}
