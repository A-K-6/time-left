plugins {
    id("org.jetbrains.kotlin.jvm")
    application
}

kotlin { jvmToolchain(17) }

application {
    applicationName = "time-left"
    mainClass.set("dev.calendarquiet.desktop.MainKt")
}

dependencies {
    implementation(project(":core"))
    implementation("com.google.code.gson:gson:2.11.0")
    implementation("com.formdev:flatlaf:3.6.1")
    implementation("com.formdev:flatlaf-fonts-inter:4.1")
    implementation("com.miglayout:miglayout-swing:11.4.2")
    implementation("net.sf.biweekly:biweekly:0.6.8")
    testImplementation("junit:junit:4.13.2")
}

tasks.jar {
    from(rootProject.file("LICENSE")) { into("META-INF") }
}

// The installed-app checks call Kotlin from Java without Kotlin's default arguments.
val compileDesktopProbes by tasks.registering(JavaCompile::class) {
    source(rootProject.fileTree("scripts") { include("*.java") })
    classpath = sourceSets.main.get().runtimeClasspath
    destinationDirectory.set(layout.buildDirectory.dir("classes/java/desktopProbes"))
    options.release.set(17)
}

// A headless or non-Robot run can skip entire suites. Don't reuse it for a display run.
tasks.test {
    dependsOn(compileDesktopProbes)
    inputs.property("gestures", providers.environmentVariable("TIME_LEFT_GESTURE_TESTS").orElse("0"))
    inputs.property("display", providers.environmentVariable("DISPLAY").map { it.isNotBlank() }.orElse(false))
    inputs.property("windowManager", providers.environmentVariable("TIME_LEFT_TEST_WM").orElse("none"))
}
