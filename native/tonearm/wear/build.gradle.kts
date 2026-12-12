// :wear — the Galaxy Watch lesson app: lessons any time from the app or its tile, a nudge a few
// times a day, a due count for Tonearm's face, and the four ways to answer (tap, draw, say,
// match the tone).
//
// The applicationId MUST be Tonearm's phone app's own, signed with the same key: the Wear Data
// Layer only joins a phone app and a watch app that share both. Set it once in
// gradle.properties (or -P):  tonearm.applicationId=<Tonearm's package>
//
// ⚠️ Not compiled yet (no Android SDK where it was written); confirm the Wear library versions
// in gradle/libs.versions.toml on the first build.
plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val tonearmId = providers.gradleProperty("tonearm.applicationId").get() // settings.gradle.kts includes :wear only when it is set

android {
    namespace = "net.jkos.tonearm.wear"
    compileSdk = 37 // native/android/toolchain.json
    defaultConfig {
        applicationId = tonearmId
        minSdk = 33 // Wear OS 4; the Galaxy Watch 9 runs newer
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
    }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
}

dependencies {
    implementation(project(":lessons-core")) // its org.json comes from Android itself
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.androidx.activity.compose)
    implementation(libs.wear.compose.material3)
    implementation(libs.wear.compose.foundation)
    implementation(libs.wear.tiles)
    implementation(libs.wear.protolayout)
    implementation(libs.wear.complications)
    implementation(libs.play.services.wearable)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.play.services)
}
