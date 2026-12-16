plugins {
    id("java-conventions")
    kotlin("jvm")
    kotlin("plugin.serialization")
}

dependencies {
    api(project(":common"))
    implementation(libs.com.github.ben.manes.caffeine.caffeine)
    testImplementation(kotlin("test-junit5"))
}
