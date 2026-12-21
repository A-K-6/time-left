plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}
// Keep the large Android framework images out of ordinary builds and device tests.
val uiTests = providers.gradleProperty("timeLeftUiTests").orNull == "true"
android {
    namespace = "dev.calendarquiet"
    compileSdk = 36
    defaultConfig {
        applicationId = "dev.calendarquiet"
        testInstrumentationRunner = if (providers.gradleProperty("performanceTests").orNull == "true")
            "dev.calendarquiet.PerformanceRunner" else "dev.calendarquiet.TimerSmokeRunner"
        minSdk = 33
        targetSdk = 36
        versionCode = 28
        versionName = "0.9.11"
    }
    // Opt in for a separate assembleRelease run. App bundles handle ABI selection themselves.
    if (providers.gradleProperty("timeLeftAbiSplits").orNull == "true") {
        splits.abi {
            isEnable = true
            reset()
            include("armeabi-v7a", "arm64-v8a", "x86", "x86_64")
            isUniversalApk = true
        }
    }
    buildFeatures { compose = true }
    if (uiTests) {
        testOptions.unitTests.isIncludeAndroidResources = true
        sourceSets["test"].java.srcDir("src/uiTest/kotlin")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }
}
kotlin { jvmToolchain(17) }
dependencies {
    implementation(project(":core"))
    implementation(platform("androidx.compose:compose-bom:2025.10.01"))
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.core:core:1.15.0")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    if (uiTests) {
        testImplementation("junit:junit:4.13.2")
        testImplementation("com.squareup.okhttp3:okhttp-tls:4.12.0")
        testImplementation("org.robolectric:robolectric:4.18.1")
        testImplementation("androidx.compose.ui:ui-test-junit4")
        testImplementation("androidx.test.ext:junit:1.1.5")
    }
}
