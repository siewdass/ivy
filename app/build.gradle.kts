import java.util.Properties

plugins {
    id("com.android.application")
    kotlin("android")
}

val localProps = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}

android {
    namespace = "com.nexus.voice"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.ivy.launcher"
        minSdk = 26
        targetSdk = 36
        versionCode = 13
        versionName = "1.3"

        ndkVersion = "27.3.13750724"
        externalNativeBuild { cmake { arguments += "-DCMAKE_BUILD_TYPE=Release" } }

        buildConfigField("String", "MODEL_BASE_URL", "\"\"")
    }

    signingConfigs {
        create("release") {
            val store = localProps.getProperty("IVY_STORE")
            if (store != null && file(store).exists()) {
                storeFile = file(store)
                storePassword = localProps.getProperty("IVY_STORE_PASSWORD")
                keyAlias = localProps.getProperty("IVY_KEY_ALIAS")
                keyPassword = localProps.getProperty("IVY_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            // x86_64 solo para el emulador
            ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
            // la clave y el servidor de modelos se quedan en debug: el APK público no los lleva
            buildConfigField("String", "MODEL_BASE_URL", "\"${localProps.getProperty("MODEL_BASE_URL", "")}\"")
            buildConfigField("String", "LLM_KEY", "\"${localProps.getProperty("DEEPSEEK_KEY", "")}\"")
        }
        release {
            ndk { abiFilters += "arm64-v8a" }
            // la clave de nube solo entra en release si se pide a propósito en local.properties
            val releaseKey = if (localProps.getProperty("IVY_RELEASE_KEY", "false") == "true")
                localProps.getProperty("DEEPSEEK_KEY", "") else ""
            buildConfigField("String", "LLM_KEY", "\"$releaseKey\"")
            // paquetes públicos de modelos: wake, voz y oído se descargan al arrancar
            buildConfigField(
                "String", "MODEL_BASE_URL",
                "\"https://github.com/samuel-nextstation/ivy-releases/releases/download/models-v1\"",
            )
            if (localProps.getProperty("IVY_STORE") != null) signingConfig = signingConfigs.getByName("release")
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
    // oído alternativo: moonshine tiny streaming español (32 MB, MIT)
    implementation("ai.moonshine:moonshine-voice:0.1.6")
    testImplementation("junit:junit:4.13.2")
}
