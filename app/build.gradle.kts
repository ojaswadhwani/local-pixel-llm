plugins {
    id("com.android.application")
    kotlin("android")
}

android {
    namespace = "io.github.localpixelllm"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.localpixelllm"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
        ndk { abiFilters += "arm64-v8a" }
    }

    buildTypes {
        debug { applicationIdSuffix = ".debug" }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
            pickFirsts += setOf(
                "**/libLiteRt.so",
                "**/libLiteRtDispatch_GoogleTensor.so",
                "**/libLiteRtClGlAccelerator.so",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    jvmToolchain(21)
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

configurations.configureEach {
    exclude(group = "com.google.ai.edge.litert", module = "litert-api")
}

dependencies {
    implementation(project(":core"))
    implementation("com.google.ai.edge.litertlm:litertlm-android:0.20.1")
    implementation("com.google.ai.edge.litert:litert:2.4.2")
    runtimeOnly("com.google.ai.edge.litert:litert-npu-runtime-google-tensor:2.4.2")
    implementation("com.google.code.gson:gson:2.13.2")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
}
