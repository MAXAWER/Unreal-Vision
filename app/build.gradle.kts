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
        testInstrumentationRunner = "com.unrealvision.preview.ScreenCapture"
        versionCode = 10
        versionName = "0.6.0"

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
        // A private key for builds handed to others: an update signed with the public debug key
        // could be made by anyone, and it would inherit the app's shell access. Given through
        // the environment (or Gradle properties), never stored in the repository.
        val privateStore = System.getenv("UV_KEYSTORE") ?: (project.findProperty("UV_KEYSTORE") as String?)
        if (privateStore != null) {
            create("private") {
                storeFile = file(privateStore)
                storePassword = System.getenv("UV_KEYSTORE_PASSWORD") ?: project.findProperty("UV_KEYSTORE_PASSWORD") as String?
                keyAlias = System.getenv("UV_KEY_ALIAS") ?: project.findProperty("UV_KEY_ALIAS") as String?
                keyPassword = System.getenv("UV_KEY_PASSWORD") ?: project.findProperty("UV_KEY_PASSWORD") as String?
            }
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("debug")
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("private") ?: signingConfigs.getByName("debug")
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

    // The UVLink test vectors (docs/uvlink/vectors.json) are read by the stream package's unit
    // tests from the test classpath, so the phone and the PC program check the same bytes.
    sourceSets["test"].resources.srcDir(rootProject.file("docs/uvlink"))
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
    // The VR player: files and links (progressive, HLS, DASH) decoded straight into a GL texture.
    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.5.1")
    implementation("androidx.media3:media3-exoplayer-dash:1.5.1")

    testImplementation("junit:junit:4.13.2")
}
