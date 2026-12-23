// :launcher — jkOS Launcher, a NATIVE shell (native/shells.js: android: 'native', module: 'launcher').
//
// A phone's home screen: Compose, no WebView, no page. It reaches BeigeBoard's API and jkAuth
// with a Bearer token from jkAuth's native sign-in, under its own client id. Its package and
// every URL it trusts are generated (shells.json + src/<debug|release>/res/values/shell.xml).

import com.android.build.api.artifact.SingleArtifact
import groovy.json.JsonSlurper

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// ── What the APK may ask for ──────────────────────────────────────────────────
// Held against the MERGED manifest of every variant, and `assemble` can't run without the
// check: a library that merges in a permission fails the build instead of shipping it.
// check:native pins this list to the source manifest, so neither can change alone.
val ALLOWED_PERMISSIONS = listOf(
    "android.permission.ACCESS_COARSE_LOCATION",
    "android.permission.EXPAND_STATUS_BAR",
    "android.permission.INTERNET",
    "android.permission.READ_CALENDAR",
    "android.permission.REQUEST_DELETE_PACKAGES",
    "android.permission.SET_WALLPAPER",
    "android.permission.health.READ_STEPS",
    "android.permission.health.READ_TOTAL_CALORIES_BURNED",
)
// androidx.core's own, per package: a signature-level permission that keeps the app's receivers
// private on API < 33. Granted to no other app.
val SELF_PERMISSION = ".DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"

abstract class CheckMergedPermissions : DefaultTask() {
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val mergedManifest: RegularFileProperty
    @get:Input abstract val allowed: ListProperty<String>
    @get:OutputFile abstract val report: RegularFileProperty

    @TaskAction fun check() {
        val xml = mergedManifest.get().asFile.readText()
        val asked = Regex("""<uses-permission(?:-sdk-23)?\s[^>]*?android:name="([^"]+)"""")
            .findAll(xml).map { it.groupValues[1] }.toSortedSet()
        val want = allowed.get().toSortedSet()
        if (asked != want) {
            throw GradleException(
                "The merged manifest asks for permissions that aren't allowed.\n" +
                "  extra:   ${asked - want}\n  missing: ${want - asked}\n" +
                "Remove it with tools:node=\"remove\" in src/main/AndroidManifest.xml, or allow it in " +
                "ALLOWED_PERMISSIONS (launcher/build.gradle.kts) and check:native together.")
        }
        report.get().asFile.writeText(asked.joinToString("\n", postfix = "\n"))
    }
}

androidComponents {
    onVariants { variant ->
        val cap = variant.name.replaceFirstChar { it.uppercase() }
        val check = tasks.register<CheckMergedPermissions>("check${cap}Permissions") {
            mergedManifest.set(variant.artifacts.get(SingleArtifact.MERGED_MANIFEST))
            allowed.set(variant.applicationId.map { id -> ALLOWED_PERMISSIONS + (id + SELF_PERMISSION) })
            report.set(layout.buildDirectory.file("permissions/${variant.name}.txt"))
        }
        tasks.matching { it.name == "assemble$cap" }.configureEach { dependsOn(check) }
    }
}

@Suppress("UNCHECKED_CAST")
val shell = ((JsonSlurper().parse(rootProject.file("shells.json")) as Map<String, Any>)["native"] as List<Map<String, Any>>)
    .single { it["module"] == project.name }

android {
    namespace = "net.jkos.launcher"

    defaultConfig {
        applicationId = shell["package"] as String
        versionNameSuffix = shell["versionSuffix"] as String
    }

    buildTypes {
        // A home screen is opened a hundred times a day, so even the staging build is the fast
        // one: not debuggable (ART runs a debuggable app's Compose several times slower) and
        // shrunk by R8. It is still the staging app — its own package, staging.jkos.net, the
        // debug key — just not one a debugger can attach to.
        getByName("debug") {
            isDebuggable = false
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
        getByName("release") {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }

    buildFeatures {
        compose = true
    }

    testOptions {
        unitTests.all { test ->
            test.dependsOn(robolectricJars)
            test.systemProperty("robolectric.offline", "true")
            test.systemProperty("robolectric.dependency.dir", robolectricJars.get().destinationDir.absolutePath)
            // Robolectric, for the renders and for NewsTest's XML and JSON.
            test.jvmArgs(
                "--add-exports=java.base/jdk.internal.access=ALL-UNNAMED",
                "--add-opens=java.base/jdk.internal.access=ALL-UNNAMED",
                "--add-opens=java.base/java.io=ALL-UNNAMED",
                "--add-opens=java.base/java.lang=ALL-UNNAMED",
            )
            // The screenshot renders run only when asked for (-Pjkos.screens), and write PNGs.
            if (project.hasProperty("jkos.screens")) {
                test.systemProperty("roborazzi.test.record", "true")
                test.systemProperty("jkos.screensDir", layout.buildDirectory.dir("screens").get().asFile.absolutePath)
                test.filter.includeTestsMatching("*ScreensTest*")
            } else {
                test.exclude("**/ScreensTest*")
            }
        }
        unitTests.isIncludeAndroidResources = true
    }
}

/** Robolectric's runtime, pinned and copied out of the repo (the space in "The Forge": TRAPS.md). */
val robolectricAndroidAll: Configuration by configurations.creating { isTransitive = false }
val robolectricJars = tasks.register<Sync>("launcherRobolectricJars") {
    from(robolectricAndroidAll)
    into(File(System.getProperty("java.io.tmpdir"), "jkos-robolectric-jars"))
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.androidx.activity.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.health.connect)
    implementation(libs.profileinstaller)
    implementation(libs.play.services.wearable)
    implementation(libs.androidx.fragment)
    implementation(libs.coroutines.play.services)
    testImplementation(libs.junit)
    testImplementation(libs.json)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.compose.ui.test.junit4)
    robolectricAndroidAll(libs.robolectric.android.all)
}
