plugins {
    id("java-conventions")
    kotlin("jvm")
    kotlin("plugin.serialization")
    application
}

dependencies {
    testImplementation(kotlin("test-junit5"))
    testImplementation(libs.log4j.core)
    implementation(libs.kotlinx.cli)
    implementation(project(":common"))
    implementation(project(":portal"))
    implementation(project(":game"))
    implementation(project(":center"))
    implementation(project(":room"))
    implementation(project(":slg"))
    implementation(project(":insight"))

    configurations.configureEach {
        exclude(group = "commons-logging", module = "commons-logging")
        exclude(group = "ch.qos.logback", module = "logback-classic")
        exclude(group = "org.springframework.boot", module = "spring-boot-starter-logging")
    }
}

application {
    mainClass.set("game.ApplicationKt")
    applicationDefaultJvmArgs = listOf(
        "-Dcom.google.protobuf.use_unsafe_pre22_gencode",
    )
}

distributions {
    main {
        distributionBaseName.set("server")
    }
}

tasks.jar {
    archiveFileName.set("server.jar")
    manifest {
        attributes["Main-Class"] = "game.ApplicationKt"
        attributes["Class-Path"] = configurations.runtimeClasspath.get().files
            .joinToString(" ") { "../lib/${it.name}" }
    }
}

// server.jar 的 manifest 已声明依赖，启动脚本只需传入口 JAR，避免超过 Windows 命令行长度限制。
tasks.startScripts {
    classpath = files(tasks.jar)
}

tasks.distZip {
    enabled = false
}

tasks.distTar {
    compression = Compression.GZIP
    archiveExtension.set("tar.gz")
}

tasks.run {
    systemProperty("log.console.level", "DEBUG")
}
