// :lessons-phone — an Android LIBRARY for Tonearm's phone companion. Tonearm adds it with
//   implementation(project(":lessons-phone"))   (or a published artifact)
// and calls Lessons.init(...) from its Application. It signs in to jkOS, keeps the enrolled
// courses fresh, hands them to the watch and posts the watch's answers back.
//
// ⚠️ Not compiled yet: the machine this was written on has no Android SDK. Versions for the
// Wear and Play services libraries in libs.versions.toml were not checked against Google's
// repository either; confirm them on the first build.
// AGP 9 compiles Kotlin itself (as :ordeck does), so no Kotlin Android plugin is applied.
plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "net.jkos.tonearm.lessons.phone"
    compileSdk = 37 // native/android/toolchain.json
    defaultConfig { minSdk = 30 } // Wear Data Layer on Wear OS 3+ phones
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
}

dependencies {
    api(project(":lessons-core"))
    implementation(libs.androidx.browser)
    implementation(libs.work.runtime)
    implementation(libs.play.services.wearable)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.play.services)
}
