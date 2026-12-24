import javax.inject.Inject
import org.gradle.process.ExecOperations

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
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
        versionCode = 29
        versionName = "0.1.0-alpha29"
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

// Checks every file in vehicles/ and packs them into the app with a short search list.
// One invalid file stops the build.
abstract class BundleVehicles @Inject constructor(private val processes: ExecOperations) : DefaultTask() {
    @get:Classpath abstract val checker: ConfigurableFileCollection
    @get:InputDirectory @get:PathSensitive(PathSensitivity.RELATIVE) abstract val files: DirectoryProperty
    @get:OutputDirectory abstract val assets: DirectoryProperty

    @TaskAction fun bundle() {
        processes.javaexec {
            classpath = checker
            mainClass.set("com.avirup.elmobdscanner.vehicles.CheckerKt")
            args("bundle", files.get().asFile, assets.get().dir("vehicles").asFile)
        }
    }
}

val vehicleChecker: Configuration by configurations.creating
val bundleVehicles = tasks.register<BundleVehicles>("bundleVehicles") {
    checker.from(vehicleChecker)
    files.set(rootProject.layout.projectDirectory.dir("vehicles"))
}

androidComponents {
    onVariants { it.sources.assets?.addGeneratedSourceDirectory(bundleVehicles, BundleVehicles::assets) }
}

dependencies {
    vehicleChecker(project(":vehicle-files"))
    implementation(project(":vehicle-files"))
    implementation("com.google.code.gson:gson:2.10.1")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.material3:material3")
}
