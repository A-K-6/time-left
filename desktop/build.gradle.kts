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
