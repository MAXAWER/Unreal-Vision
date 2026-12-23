plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val uiShots = project.hasProperty("uiShots")

android {
    namespace = "com.unrealvision"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.unrealvision"
        minSdk = 30
        targetSdk = 34
        testInstrumentationRunner = "com.unrealvision.preview.ScreenCapture"
        versionCode = 11
        versionName = "0.7.0"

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
        // Pictures of the real screens, drawn on the JVM (see src/test/.../preview). They need a
        // whole Android runtime, so they only run when asked for: ./gradlew testDebugUnitTest -PuiShots
        unitTests.isIncludeAndroidResources = uiShots
        unitTests.all {
            if (uiShots) {
                it.include("**/preview/**")
                it.systemProperty("robolectric.graphicsMode", "NATIVE")
                it.systemProperty("robolectric.conscryptMode", "OFF")
                it.systemProperty("robolectric.pixelCopyRenderMode", "hardware")
                // -ProbolectricJars=<folder with android-all-instrumented-*.jar> works offline.
                project.findProperty("robolectricJars")?.let { folder ->
                    it.systemProperty("robolectric.offline", "true")
                    it.systemProperty("robolectric.dependency.dir", folder)
                }
                it.systemProperty("uiShots.dir", rootProject.file("build/ui-shots").path)
                project.findProperty("uiShotsOnly")?.let { names -> it.systemProperty("uiShots.only", names) }
                it.maxHeapSize = "3g"
                it.outputs.upToDateWhen { false }
            } else {
                it.exclude("**/preview/**")
            }
        }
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
    // Runs the two small networks that find the wearer's face in the phone's front camera.
    implementation("com.google.ai.edge.litert:litert:1.4.2")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.15.1")
}
