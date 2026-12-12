// Pure Kotlin, no Android, so it builds and tests with only a JDK:
//   ./gradlew :lessons-core:test
// The engine tests read native/sylibos-engine-cases.json, the file the server's engine writes.
plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin { jvmToolchain(21) }

dependencies {
    testImplementation(libs.junit)
    testImplementation(libs.json)
}

tasks.test {
    systemProperty("sylibos.cases", rootProject.file("../sylibos-engine-cases.json").absolutePath)
    inputs.file(rootProject.file("../sylibos-engine-cases.json"))
}
