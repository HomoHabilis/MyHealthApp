import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    kotlin("android")
}

android {
    namespace = "io.github.homohabilis.myhealthapp"
    compileSdk = 35

    defaultConfig {
        applicationId = "io.github.homohabilis.myhealthapp"
        minSdk = 34
        targetSdk = 35
        versionCode = 10
        versionName = "0.10"
    }

    // The build workflow sets this, so that every build is signed with the same key and installs as an update.
    System.getenv("DEBUG_KEYSTORE")?.let { path ->
        signingConfigs.getByName("debug") { storeFile = file(path) }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    implementation(project(":garmin"))
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303") // the phone brings its own copy
}
