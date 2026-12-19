plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.unrealvision"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.unrealvision"
        minSdk = 30
        targetSdk = 34
        versionCode = 2
        versionName = "0.2.0"

        // Phones with a DisplayPort output are all 64-bit ARM; this keeps the bundled TLS
        // library (needed to pair with wireless debugging) from quadrupling the APK.
        ndk { abiFilters += "arm64-v8a" }
    }

    signingConfigs {
        // A fixed, public debug key so that every build (local or CI) can be installed
        // over the previous one. Not a secret; do not use it for store releases.
        getByName("debug") {
            storeFile = rootProject.file("keystore/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("debug")
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    buildFeatures {
        aidl = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

kotlin {
    jvmToolchain(21)
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    // ADB client used to start our own shell-uid helper through the phone's wireless debugging.
    implementation("com.github.MuntashirAkon:libadb-android:3.1.1")
    // Its pairing handshake needs TLS keying-material export, which only Conscrypt offers publicly.
    implementation("org.conscrypt:conscrypt-android:2.10.0")
    implementation("androidx.annotation:annotation:1.9.1")

    testImplementation("junit:junit:4.13.2")
}
