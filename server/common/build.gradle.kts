plugins {
    id("java-conventions")
    alias(libs.plugins.protobuf)
    kotlin("jvm")
    kotlin("plugin.serialization")
}

// 协议由 common 直接编译。只把目录交给 protoc，避免 IDEA 把仓库协议目录导入为模块源码根。
val protocolDirs = listOf(file("../../protobuf/client"), file("../../protobuf/rpc"))
val protocolSources = protocolDirs.map { dir ->
    fileTree(dir) {
        include("**/*.proto")
    }
}

// 下游模块仍可从 common.jar 的原路径导入协议。
tasks.processResources {
    from(protocolSources)
}

dependencies {
    api(kotlin("reflect"))
    api(libs.kotlinx.coroutines.core)
    api(libs.kotlinx.serialization.json)
    api(libs.kotlinx.datetime)
    api(libs.kaml)
    api(libs.reflections)
    api("com.google.code.gson:gson:2.11.0")
    api(libs.io.github.oshai.kotlin.logging.jvm)

    // MongoDB 协程驱动与 bson-kotlinx（SLM 5.5.1）
    api(libs.mongodb.driver.kotlin.coroutine)
    api(libs.mongodb.driver.core)
    api(libs.bson)
    api(project(":bson-kotlinx"))

    // Redis Lettuce（SLM 6.4.0.RELEASE）
    api(libs.lettuce.core)
    implementation(libs.org.apache.commons.commons.pool2)
    implementation(libs.com.github.ben.manes.caffeine.caffeine)

    // 日志（SLM SLF4J 2.0.16 + Log4j2 2.24.1）
    api(libs.slf4j.api)
    implementation(libs.log4j.core)
    runtimeOnly(libs.log4j.slf4j2.impl)
    runtimeOnly(libs.log4j.layout.template.json)

    // Nacos 3.1.0（SLM pure 分类器）
    api(libs.nacos.client) {
        artifact {
            classifier = "pure"
        }
    }
    api(libs.nacos.common)
    api(libs.nacos.api)

    // Netty 4.1.112.Final（SLM）
    api(libs.io.netty.netty.all)

    // Ktor 3.3.3（SLM，供 Portal HTTP 使用）
    api(platform(libs.ktor.bom))
    api("io.ktor:ktor-server-core-jvm")
    api("io.ktor:ktor-server-netty-jvm")
    api("io.ktor:ktor-server-resources")
    api("io.ktor:ktor-server-content-negotiation")
    api("io.ktor:ktor-serialization-kotlinx-json")
    api("io.ktor:ktor-client-core")
    api("io.ktor:ktor-client-cio")

    // Protobuf 4.33.0（SLM）与 OC 风格 gRPC-Kotlin
    api(libs.com.google.protobuf.protobuf.java)
    api(libs.com.google.protobuf.protobuf.java.util)
    api(libs.com.google.protobuf.protobuf.kotlin)
    api(libs.grpc.kotlin.stub)
    api(libs.grpc.protobuf)
    api(libs.grpc.services)
    runtimeOnly(libs.grpc.netty.shaded)

    testImplementation(kotlin("test-junit5"))

    configurations.configureEach {
        exclude(group = "commons-logging", module = "commons-logging")
        exclude(group = "ch.qos.logback", module = "logback-classic")
        exclude(group = "org.springframework.boot", module = "spring-boot-starter-logging")
    }
}

val protocolDescriptorSet = layout.buildDirectory.file("descriptors/protocols.pb")
tasks.test {
    inputs.file(protocolDescriptorSet)
    systemProperty("game.protocolDescriptorSet", protocolDescriptorSet.get().asFile.absolutePath)
}

protobuf {
    protoc {
        artifact = "com.google.protobuf:protoc:${libs.versions.protobuf.get()}"
    }
    plugins {
        create("grpc") {
            artifact = "io.grpc:protoc-gen-grpc-java:${libs.versions.grpc.asProvider().get()}"
        }
        create("grpckt") {
            artifact = "io.grpc:protoc-gen-grpc-kotlin:${libs.versions.grpc.kotlin.get()}:jdk8@jar"
        }
    }
    generateProtoTasks {
        ofSourceSet("main").forEach { task ->
            task.addSourceDirs(files(protocolSources))
            task.generateDescriptorSet = true
            task.descriptorSetOptions.path = protocolDescriptorSet.get().asFile.absolutePath
        }
        all().forEach { task ->
            task.addIncludeDir(files(protocolDirs))
            task.plugins {
                create("grpc")
                create("grpckt")
            }
            task.builtins {
                create("kotlin")
            }
        }
    }
}
