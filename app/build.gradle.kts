plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.roadwatch.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.roadwatch.app"
        minSdk = 31          // Android 12+; Pixel 9 ships with Android 14
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"

        // Pixel 9 (Tensor G4) is arm64; dropping other ABIs shrinks the APK a lot.
        ndk { abiFilters += "arm64-v8a" }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    // Keep the .tflite model uncompressed so it can be memory-mapped.
    androidResources {
        noCompress += "tflite"
    }
}

dependencies {
    val cameraX = "1.4.1"
    implementation("androidx.camera:camera-core:$cameraX")
    implementation("androidx.camera:camera-camera2:$cameraX")
    implementation("androidx.camera:camera-lifecycle:$cameraX")
    implementation("androidx.camera:camera-view:$cameraX")

    // MediaPipe Tasks runs the EfficientDet-Lite0 model on Google's LiteRT (TFLite) runtime.
    implementation("com.google.mediapipe:tasks-vision:0.10.20")

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("com.google.android.material:material:1.12.0")
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}
