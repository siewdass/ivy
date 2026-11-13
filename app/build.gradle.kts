import java.util.Properties

plugins {
    id("com.android.application")
    kotlin("android")
}

android {
    namespace = "com.nexus.voice"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.nexus.voice"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1"

        ndkVersion = "27.3.13750724"
        externalNativeBuild { cmake { arguments += "-DCMAKE_BUILD_TYPE=Release" } }

        val props = Properties()
        rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { props.load(it) }
        val key = props.getProperty("DEEPSEEK_KEY", "")
        buildConfigField("String", "LLM_KEY", "\"$key\"")
        val base = props.getProperty("MODEL_BASE_URL", "")
        buildConfigField("String", "MODEL_BASE_URL", "\"$base\"")
    }

    buildTypes {
        debug {
            // x86_64 solo para el emulador
            ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
        }
        release {
            ndk { abiFilters += "arm64-v8a" }
        }
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    androidResources {
        noCompress += "tflite"
    }

    externalNativeBuild {
        cmake { path = file("src/main/cpp/CMakeLists.txt") }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation("org.tensorflow:tensorflow-lite:2.17.0")
    testImplementation("junit:junit:4.13.2")
}
