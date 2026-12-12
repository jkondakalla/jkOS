// Tonearm's lesson half — see native/tonearm/README.md.
//
//   :lessons-core  pure Kotlin (JVM), no Android: the SylibOS engine's twin, the stroke grader
//                  and the tone detector. Builds and tests anywhere with a JDK.
//   :lessons-phone, :wear  the Android halves. Included only when an Android SDK is present
//                  (local.properties or ANDROID_HOME), so lessons-core still builds without one.

pluginManagement {
    repositories {
        // Content-filtered on purpose, as in native/android: Google's repo serves only
        // Google/AndroidX groups, so a same-named package elsewhere cannot win.
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
    }
}

rootProject.name = "tonearm"
include(":lessons-core")

val hasSdk = System.getenv("ANDROID_HOME") != null || file("local.properties").let { it.exists() && it.readText().contains("sdk.dir") }
if (hasSdk) include(":lessons-phone")
// The watch app's applicationId must be Tonearm's own (wear/build.gradle.kts says why), and
// there is no safe default, so :wear joins the build only once it is set.
if (hasSdk && providers.gradleProperty("tonearm.applicationId").isPresent) include(":wear")
