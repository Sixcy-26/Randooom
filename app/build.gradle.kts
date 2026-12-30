import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Apply google-services only when google-services.json is present AND matches this appId.
val googleServicesJson = file("google-services.json")
val googleServicesMatchesAppId = googleServicesJson.exists() && runCatching {
    val text = googleServicesJson.readText()
    text.contains("\"package_name\": \"com.sixcy.randooom2\"")
}.getOrDefault(false)
if (googleServicesMatchesAppId) {
    apply(plugin = "com.google.gms.google-services")
} else if (googleServicesJson.exists()) {
    logger.warn("Randooom 2.0: google-services.json belum berisi package com.sixcy.randooom2. Unduh google-services.json baru dari Firebase Console (project randooom-41660) setelah mendaftarkan app com.sixcy.randooom2, lalu taruh di app/google-services.json.")
}
val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun localProp(name: String, default: String = ""): String =
    (localProps.getProperty(name) ?: default).trim()

android {
    // Namespace tetap mengikuti package Kotlin sumber agar tidak memecah R/import.
    namespace = "com.sixcy.randooom"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.sixcy.randooom2"
        minSdk = 26
        targetSdk = 37
        versionCode = 37
        versionName = "2.4.1"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }

        val backendBaseUrl = localProp("BACKEND_BASE_URL", "")
        val backendWsUrl = localProp("BACKEND_WS_URL", "")
        val livekitUrl = localProp("LIVEKIT_URL", "")
        val geminiApiKey = localProp("GEMINI_API_KEY", "")
        val geminiModel = localProp("GEMINI_MODEL", "gemini-3.1-flash-lite").ifBlank { "gemini-3.1-flash-lite" }
        if (backendBaseUrl.isBlank() || backendWsUrl.isBlank() || livekitUrl.isBlank()) {
            logger.warn("Randooom: BACKEND_BASE_URL/BACKEND_WS_URL/LIVEKIT_URL belum diset di local.properties. Build akan memakai nilai kosong (fitur backend/call butuh konfigurasi).")
        }
        if (geminiApiKey.isBlank()) {
            logger.warn("Randooom: GEMINI_API_KEY belum diset di local.properties. Fitur AI akan menampilkan pesan konfigurasi sampai key ditambahkan.")
        }
        buildConfigField("String", "BACKEND_BASE_URL", "\"$backendBaseUrl\"")
        buildConfigField("String", "BACKEND_WS_URL", "\"$backendWsUrl\"")
        buildConfigField("String", "LIVEKIT_URL", "\"$livekitUrl\"")
        buildConfigField("String", "GEMINI_API_KEY", "\"${geminiApiKey.replace("\\", "\\\\").replace("\"", "\\\"")}\"")
        buildConfigField("String", "GEMINI_MODEL", "\"${geminiModel.replace("\\", "\\\\").replace("\"", "\\\"")}\"")
    }

    testOptions {
        unitTests {
            isReturnDefaultValues = true
        }
    }

    // Keystore debug untuk build release/debug. SHA-1 project keystore ini sudah
    // terdaftar di google-services.json (oauth_client type 1, com.sixcy.randooom2).
    signingConfigs {
        getByName("debug") {
            storeFile = rootProject.file("keystore/debug-release.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }
    buildTypes {
        debug {
            // Tag lama global chat: randooom-v3-dev / randooom-v3-v2 / randooom-v4 (versi lama, jangan dipakai).
            buildConfigField("String", "GLOBAL_CHAT_TAG", "\"randooom2-global\"")
        }
        release {
            // Tag lama global chat: randooom-v3-dev / randooom-v3-v2 / randooom-v4 (versi lama, jangan dipakai).
            buildConfigField("String", "GLOBAL_CHAT_TAG", "\"randooom2-global\"")
            signingConfig = signingConfigs.getByName("debug")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    lint {
        // App uses Credential Manager for local credential save, not password sign-in with Digital Asset Links.
        disable += "CredManMissingDal"
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)

    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.extended)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)

    // Nostr
    implementation(libs.okhttp)
    implementation(libs.quartz.android)

    // LiveKit (voice/video calls) - replaces legacy WebRTC mesh
    implementation(libs.livekit.android)

    // Firebase (Auth + FCM)
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.messaging)
    implementation(libs.firebase.auth)
    implementation(libs.firebase.firestore)
    implementation(libs.kotlinx.coroutines.play.services)

    // Credential Manager (Google Sign-In + simpan kredensial)
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.play.services.auth)
    implementation(libs.googleid)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.play.services.auth)

    // EXIF orientation handling for profile photos
    implementation(libs.androidx.exifinterface)
    implementation(libs.androidx.biometric)

    testImplementation(libs.junit)
    testImplementation(libs.json)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.ui.test.junit4)
    debugImplementation(libs.androidx.ui.tooling)
    debugImplementation(libs.androidx.ui.test.manifest)
}
