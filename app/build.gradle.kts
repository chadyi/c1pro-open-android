plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.devtools.ksp")
}

android {
    namespace = "com.chadyi.c1pro"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.chadyi.c1pro"
        minSdk = 26
        targetSdk = 35
        versionCode = 13
        versionName = "0.6.5"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    signingConfigs {
        val ksPath = System.getenv("ANDROID_KEYSTORE_PATH")
        val ksPassword = System.getenv("ANDROID_KEYSTORE_PASSWORD")
        val ksAlias = System.getenv("ANDROID_KEY_ALIAS")
        val ksKeyPassword = System.getenv("ANDROID_KEY_PASSWORD")
        if (!ksPath.isNullOrBlank() && file(ksPath).exists() && !ksPassword.isNullOrBlank() && !ksAlias.isNullOrBlank()) {
            create("release") {
                storeFile = file(ksPath)
                storePassword = ksPassword
                keyAlias = ksAlias
                keyPassword = ksKeyPassword ?: ksPassword
                storeType = "PKCS12"
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")

    val composeBom = platform("androidx.compose:compose-bom:2024.10.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("androidx.navigation:navigation-compose:2.8.3")

    // Room local storage (Recordings, Transcripts, Highlights, Speaker Profiles)
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    // DataStore for Chatbox-style settings
    implementation("androidx.datastore:datastore-preferences:1.1.1")

    // USB OTG / SAF file import
    implementation("androidx.documentfile:documentfile:1.0.1")

    // MediaSession for screen-off volume key highlight bookmarking
    implementation("androidx.media:media:1.7.0")

    // Networking: OkHttp (HTTP/SSE/WebSocket) & kotlinx.serialization
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    // Pure-JVM/Android RFC 6716 Opus decoder (16kHz Stereo C1 Pro frames)
    implementation("io.github.jaredmdobson:concentus:1.0.2")

    // Embedded WebSocket server on port 8081 for C1 Pro Wi-Fi Fast Transfer
    implementation("org.java-websocket:Java-WebSocket:1.5.7")

    // On-device offline ASR, Silero VAD & CAM++ voiceprint runtime (models downloaded in-app)
    implementation(fileTree(mapOf("dir" to "libs", "include" to listOf("*.aar"))))

    // Pure-Java .tar.bz2 extractor for on-demand sherpa-onnx model archives
    implementation("org.apache.commons:commons-compress:1.27.1")

    // Unit testing
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
}
