plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// The GitHub build passes these in. A local build without them still works.
val buildNumber = (project.findProperty("versionCode") as String?)?.toIntOrNull() ?: 1
val updateRepo = (project.findProperty("updateRepo") as String?) ?: ""

// The signing key lives in the repo; its password comes from a GitHub secret.
val keystoreFile = rootProject.file("signing/release.jks")
val keystorePassword: String? = System.getenv("KEYSTORE_PASSWORD")
val canSign = keystoreFile.exists() && !keystorePassword.isNullOrEmpty()

android {
    namespace = "com.yardshooter.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.yardshooter.app"
        minSdk = 26
        targetSdk = 35
        versionCode = buildNumber
        versionName = "0.1.$buildNumber"
        // "owner/repo" the app checks for a newer APK. Empty = no update check.
        buildConfigField("String", "UPDATE_REPO", "\"$updateRepo\"")
        // Phones only: leaving out the emulator (x86) builds of the camera and detector libraries
        // takes a big bite out of the download.
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    signingConfigs {
        if (canSign) {
            create("release") {
                storeFile = keystoreFile
                storePassword = keystorePassword
                keyAlias = "yardshooter"
                keyPassword = keystorePassword
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            if (canSign) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-ktx:1.9.3")

    // Camera
    implementation("androidx.camera:camera-core:1.4.1")
    implementation("androidx.camera:camera-camera2:1.4.1")
    implementation("androidx.camera:camera-lifecycle:1.4.1")
    implementation("androidx.camera:camera-view:1.4.1")

    // Spots a human body in the camera picture (runs on the phone, no internet)
    implementation("com.google.mlkit:pose-detection:18.0.0-beta5")

    // Phone-to-phone link (Bluetooth / Wi-Fi Direct, no router or internet needed)
    implementation("com.google.android.gms:play-services-nearby:19.3.0")
}
