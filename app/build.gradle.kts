plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.concept1.upscale10x"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.concept1.upscale10x"
        minSdk = 28
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }

    buildFeatures {
        compose = true
    }

    lint {
        abortOnError = false
    }

    // If you have the Qualcomm QNN SDK installed, also package its native libs so the
    // QNN/HTP delegate (used via reflection in Backends.kt) can load at runtime:
    //
    // sourceSets {
    //     getByName("main") {
    //         jniLibs.srcDir("C:/Qualcomm/AIStack/QNN/2.30/lib/aarch64-android")
    //     }
    // }
    // packagingOptions {
    //     jniLibs { useLegacyPackaging = true }
    // }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.02.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")

    // TensorFlow Lite runtime + accelerators.
    // - NNAPI delegate  -> Exynos NPU (Samsung) and vendor NPU in general
    // - GPU delegate    -> Adreno (Snapdragon) / Mali (Exynos) via OpenGL/Vulkan
    // - QNN delegate    -> Snapdragon Hexagon NPU (loaded reflectively, see README)
    implementation("org.tensorflow:tensorflow-lite:2.16.1")
    implementation("org.tensorflow:tensorflow-lite-gpu:2.16.1")
    implementation("org.tensorflow:tensorflow-lite-support:0.4.4")

    // CameraX — shoot directly from a chosen lens (0.6x / 1x / 3x / 5x ...)
    val cameraX = "1.4.1"
    implementation("androidx.camera:camera-core:$cameraX")
    implementation("androidx.camera:camera-camera2:$cameraX")
    implementation("androidx.camera:camera-lifecycle:$cameraX")
    implementation("androidx.camera:camera-view:$cameraX")

    // Optional compile-time QNN delegate (needs QNN SDK maven repo in settings.gradle.kts):
    // implementation("com.qualcomm.qti:qnn-tflite-delegate:2.30.0")

    debugImplementation("androidx.compose.ui:ui-tooling")
}
