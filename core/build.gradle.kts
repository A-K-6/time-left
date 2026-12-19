plugins { id("org.jetbrains.kotlin.jvm") }
kotlin { jvmToolchain(17) }
dependencies {
    implementation("com.google.zxing:core:3.5.3")
    implementation("com.squareup.okhttp3:okhttp-tls:4.12.0")
    implementation("com.google.code.gson:gson:2.11.0")
    testImplementation("junit:junit:4.13.2")
}

// Isolated network probes run with the shared code and its own dependencies.
tasks.register<Sync>("nearbyProbes") {
    from(sourceSets["test"].output, sourceSets["main"].output, configurations.runtimeClasspath)
    into(layout.buildDirectory.dir("nearby-probes"))
}
