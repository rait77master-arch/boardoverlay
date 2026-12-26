plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.example.boardoverlay"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.example.boardoverlay"
        minSdk = 26
        targetSdk = 34
        versionCode = 11
        versionName = "1.10"
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        buildConfig = true
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
            keepDebugSymbols += "**/*.so"
        }
        resources {
            excludes += "META-INF/**"
            excludes += "**/*.kotlin_metadata"
        }
    }
}

tasks.configureEach {
    if (name.contains("strip", ignoreCase = true)) {
        enabled = false
    }
}

dependencies {
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.core:core-ktx:1.13.1")
}
