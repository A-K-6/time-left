// Standalone experiment. No extra serializer or compiler plugin ships with the apps.
plugins {
    kotlin("jvm") version "2.2.21"
    kotlin("plugin.serialization") version "2.2.21"
    application
}
repositories { mavenCentral() }
dependencies {
    implementation(files("../../core/build/libs/core.jar"))
    implementation("com.google.code.gson:gson:2.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-cbor:1.7.3")
}
kotlin { jvmToolchain(17) }
application {
    mainClass.set("WireBenchKt")
    applicationDefaultJvmArgs = listOf("-Xms256m", "-Xmx512m")
}
