// Plain Kotlin without Android. The app, the build and the desktop checker share this code.
plugins {
    id("org.jetbrains.kotlin.jvm")
    application
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation("com.google.code.gson:gson:2.10.1")
}

application {
    mainClass.set("com.avirup.elmobdscanner.vehicles.CheckerKt")
}

tasks.named<JavaExec>("run") { workingDir = rootDir }
