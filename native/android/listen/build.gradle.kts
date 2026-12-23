// :listen — what the native apps that play KourOS share: jkAuth's native sign-in (auth/), and
// KourOS's API, player service, listening session and play history (kouros/). No screens and no
// look: each app draws its own. The apps are :ordeck (jkOS Alpha) and :kouros (KourOS).

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "net.jkos.listen"
    buildFeatures { compose = true }
}

dependencies {
    api(platform(libs.compose.bom))
    api(libs.compose.ui)
    api(libs.media3.exoplayer)
    api(libs.media3.session)
    api(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.browser)
    // Unused here. They make this module compile against the same AndroidX versions the apps ship.
    implementation(libs.androidx.activity.compose)
    implementation(libs.compose.material3)
}
