plugins {
    id("java-conventions")
    kotlin("jvm")
    kotlin("plugin.serialization")
}

dependencies {
    api(project(":common"))
    testImplementation(kotlin("test-junit5"))
}
