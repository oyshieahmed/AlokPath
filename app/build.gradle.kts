plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.oyshie.banglareader"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.oyshie.banglareader"
        minSdk = 24
        targetSdk = 36
        versionCode = 55
        versionName = "1.12.0"

        // Phones use ARM chips; x86_64 is kept so the app also runs in the PC emulator.
        ndk {
            abiFilters += listOf("armeabi-v7a", "arm64-v8a", "x86_64")
        }
    }

    // The key that signs the released app is private and is not in this repository.
    // Without app/compat.keystore, the app is signed with Android Studio's own debug key.
    val phoneKey = file("compat.keystore")
    signingConfigs {
        if (phoneKey.exists()) create("phone") {
            storeFile = phoneKey
            storePassword = "android"
            keyAlias = "compat"
            keyPassword = "android"
            enableV1Signing = true
            enableV2Signing = true
        }
    }

    buildTypes {
        getByName("debug") {
            signingConfig = signingConfigs.getByName(if (phoneKey.exists()) "phone" else "debug")
        }
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName(if (phoneKey.exists()) "phone" else "debug")
        }
    }

    androidResources {
        // OCR language files are read as streams; keep them uncompressed for speed.
        noCompress += "traineddata"
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }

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
    // On-device OCR engine (Tesseract 5) with Bangla + English language data in assets/tessdata.
    implementation("cz.adaptech.tesseract4android:tesseract4android:4.9.0")
    // FileProvider, used to hand a temporary file to the camera app.
    implementation("androidx.core:core:1.16.0")

    // The app's own camera, which talks the user into a good photo of the page.
    val camerax = "1.6.2"
    implementation("androidx.camera:camera-camera2:$camerax")
    implementation("androidx.camera:camera-lifecycle:$camerax")
    implementation("androidx.camera:camera-view:$camerax")

    testImplementation("junit:junit:4.13.2")
    // The real org.json for unit tests (Android's copy is a stub off-device).
    // Runs the real screens in tests, with TalkBack on or off, without a phone.
    testImplementation("org.robolectric:robolectric:4.16")
    testImplementation("org.json:json:20240303")
}
