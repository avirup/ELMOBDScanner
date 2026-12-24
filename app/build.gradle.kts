plugins {
    id("com.android.application") version "8.7.3"
    id("org.jetbrains.kotlin.android") version "2.0.21"
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.21"
}

android {
    namespace = "com.avirup.elmobdscanner"
    compileSdk = 35
    defaultConfig {
        buildConfigField("boolean", "DIAGNOSTICS", providers.gradleProperty("diagnostics").orNull
            ?.toBooleanStrict()?.toString() ?: "true")
        applicationId = "com.avirup.elmobdscanner"
        minSdk = 26
        targetSdk = 35
        versionCode = 28
        versionName = "0.1.0-alpha28"
    }
    buildFeatures { compose = true; buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation("com.google.code.gson:gson:2.10.1")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.material3:material3")
}
