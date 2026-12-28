// Describes car models as data. Plain Kotlin. Nothing here can send a request.
plugins {
    `java-test-fixtures`
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.serialization")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    api(project(":obd-core"))
    // 1.7.3 is the last version made for Kotlin 2.0. Raise both together.
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    testFixturesImplementation(kotlin("test"))
    testFixturesApi("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    testImplementation(kotlin("test"))
}
tasks.test { useJUnitPlatform() }
