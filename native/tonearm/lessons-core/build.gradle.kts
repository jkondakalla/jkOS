// Pure Kotlin, no Android, so it builds and tests with only a JDK:
//   ./gradlew :lessons-core:test
// The engine tests read native/sylibos-engine-cases.json, the file the server's engine writes.
plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin { jvmToolchain(21) }

dependencies {
    // org.json is part of Android, so the watch and phone get it from the platform; the JVM
    // build compiles against the same artifact native/android pins, and tests run with it.
    compileOnly(libs.json)
    testImplementation(libs.json)
    testImplementation(libs.junit)
}

tasks.test {
    systemProperty("sylibos.cases", rootProject.file("../sylibos-engine-cases.json").absolutePath)
    systemProperty("sylibos.samplePack", rootProject.file("../../apps/sylibos/packs/samples/aml-basics.pack.json").absolutePath)
    inputs.file(rootProject.file("../sylibos-engine-cases.json"))
    inputs.file(rootProject.file("../../apps/sylibos/packs/samples/aml-basics.pack.json"))
}
