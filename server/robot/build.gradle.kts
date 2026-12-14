plugins {
    id("java-conventions")
    kotlin("jvm")
    kotlin("plugin.serialization")
    application
}

dependencies {
    implementation(project(":common"))
    implementation(libs.kotlinx.cli)
    implementation(libs.io.netty.netty.all)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.io.github.oshai.kotlin.logging.jvm)
    implementation(libs.log4j.core)
    implementation(libs.log4j.slf4j2.impl)

    testImplementation(kotlin("test-junit5"))
    testImplementation(libs.kotlinx.coroutines.core)

    configurations.configureEach {
        exclude(group = "commons-logging", module = "commons-logging")
        exclude(group = "ch.qos.logback", module = "logback-classic")
        exclude(group = "org.springframework.boot", module = "spring-boot-starter-logging")
    }
}

application {
    mainClass.set("game.robot.RobotMainKt")
    applicationDefaultJvmArgs = listOf(
        "-Dcom.google.protobuf.use_unsafe_pre22_gencode",
    )
}

distributions {
    main {
        distributionBaseName.set("robot")
    }
}

tasks.jar {
    archiveFileName.set("robot.jar")
    manifest {
        attributes["Main-Class"] = "game.robot.RobotMainKt"
        attributes["Class-Path"] = configurations.runtimeClasspath.get().files
            .joinToString(" ") { "../lib/${it.name}" }
    }
}

// robot.jar 的 manifest 已声明依赖，启动脚本只需传入口 JAR，避免超过 Windows 命令行长度限制。
tasks.startScripts {
    classpath = files(tasks.jar)
}

tasks.distZip {
    enabled = false
}
