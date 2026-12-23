// :kouros — KourOS, a NATIVE app (native/shells.js: android: 'native', module: 'kouros').
//
// Music and audiobooks, meant to replace Plexamp. This module is the look and the screens; the
// player, the API and the sign-in are :listen's, shared with jkOS Alpha. Its package, channel and
// every URL it trusts are generated (shells.json + src/<debug|release>/res/values/shell.xml).

import com.android.build.api.artifact.SingleArtifact
import groovy.json.JsonSlurper

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// ── What the APK may ask for ──────────────────────────────────────────────────
// Held against the MERGED manifest of every variant, and `assemble` can't run without the check: a
// library that merges in a permission fails the build instead of shipping it. check:native pins
// this list to the source manifest, so neither can change alone.
val ALLOWED_PERMISSIONS = listOf(
    "android.permission.FOREGROUND_SERVICE",
    "android.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK",
    "android.permission.INTERNET",
    "android.permission.WAKE_LOCK",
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
                "A library merged one in, or the source manifest changed. Remove it with " +
                "tools:node=\"remove\" in src/main/AndroidManifest.xml, or allow it in " +
                "ALLOWED_PERMISSIONS (kouros/build.gradle.kts) and check:native together.")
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
// The KourOS Home's sample: the web widget's own fixture, which home.smoke holds to the
// server's answer. The app's parser reads it (CoreTest) and the renders draw it.
val homeFixture: File = rootProject.file("../../apps/kouros/widgets/kouros-home.fixtures.json")

android {
    namespace = "net.jkos.kouros"

    defaultConfig {
        applicationId = shell["package"] as String
        // 0.1.0 → 0.1.0-alpha; the debug build type then appends -staging (root build.gradle.kts).
        versionNameSuffix = shell["versionSuffix"] as String
    }

    // Shrunk and not debuggable even as the staging build: ART runs a debuggable app's Compose
    // several times slower, and this app is judged on how it scrolls.
    buildTypes {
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
            test.inputs.file(homeFixture)
            test.systemProperty("jkos.homeFixture", homeFixture.absolutePath)
            // Robolectric runs offline, on the runtime jar Gradle resolved and verified.
            test.dependsOn(robolectricJars)
            test.systemProperty("robolectric.offline", "true")
            test.systemProperty("robolectric.dependency.dir", robolectricJars.get().destinationDir.absolutePath)
            // The screenshot renders run only when asked for (-Pjkos.screens), and write PNGs.
            if (project.hasProperty("jkos.screens")) {
                // Robolectric reaches into the JDK's internals, which JDK 21 closes by default.
                test.jvmArgs(
                    "--add-exports=java.base/jdk.internal.access=ALL-UNNAMED",
                    "--add-opens=java.base/jdk.internal.access=ALL-UNNAMED",
                    "--add-opens=java.base/java.io=ALL-UNNAMED",
                    "--add-opens=java.base/java.lang=ALL-UNNAMED",
                )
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

/**
 * Robolectric's Android runtime, resolved here so its checksum is pinned (verification-metadata.xml).
 * ⚠️ Copied OUT of the repo: Robolectric percent-encodes the path it loads the runtime from, and
 * "The Forge" becomes "The%20Forge", a directory that doesn't exist (TRAPS.md: the space).
 */
val robolectricAndroidAll: Configuration by configurations.creating { isTransitive = false }
val robolectricJars = tasks.register<Sync>("kourosRobolectricJars") {
    from(robolectricAndroidAll)
    into(File(System.getProperty("java.io.tmpdir"), "jkos-robolectric-jars"))
}

dependencies {
    implementation(project(":listen"))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.androidx.activity.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.profileinstaller)
    testImplementation(libs.junit)
    testImplementation(libs.json)
    // Screenshot renders (ScreensTest): test-only.
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.compose.ui.test.junit4)
    robolectricAndroidAll(libs.robolectric.android.all)
}
