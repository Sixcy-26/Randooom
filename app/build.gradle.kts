import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Apply google-services only when google-services.json is present (FCM).
if (file("google-services.json").exists()) {
    apply(plugin = "com.google.gms.google-services")
}

val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun localProp(name: String, default: String = ""): String =
    (localProps.getProperty(name) ?: default).trim()

android {
    namespace = "com.sixcy.randooom"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.sixcy.randooom"
        minSdk = 26
        targetSdk = 37
        versionCode = 23
        versionName = "2.2.5"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }

        val backendBaseUrl = localProp("BACKEND_BASE_URL", "")
        val backendWsUrl = localProp("BACKEND_WS_URL", "")
        val livekitUrl = localProp("LIVEKIT_URL", "")
        if (backendBaseUrl.isBlank() || backendWsUrl.isBlank() || livekitUrl.isBlank()) {
            logger.warn("Randooom: BACKEND_BASE_URL/BACKEND_WS_URL/LIVEKIT_URL belum diset di local.properties. Build akan memakai nilai kosong (fitur backend/call butuh konfigurasi).")
        }
        buildConfigField("String", "BACKEND_BASE_URL", "\"$backendBaseUrl\"")
        buildConfigField("String", "BACKEND_WS_URL", "\"$backendWsUrl\"")
        buildConfigField("String", "LIVEKIT_URL", "\"$livekitUrl\"")
    }

    testOptions {
        unitTests {
            isReturnDefaultValues = true
        }
    }

    buildTypes {
        debug {
            // Tag lama global chat: randooom-v3-dev / randooom-v3-v2 (jangan dipakai lagi untuk chat global; simpan untuk rollback/manual debug)
            buildConfigField("String", "GLOBAL_CHAT_TAG", "\"randooom-v4\"")
        }
        release {
            // Tag lama global chat: randooom-v3-dev / randooom-v3-v2 (jangan dipakai lagi untuk chat global; simpan untuk rollback/manual debug)
            buildConfigField("String", "GLOBAL_CHAT_TAG", "\"randooom-v4\"")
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

    // FCM (data-only wake-up ping)
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.messaging)


    // Credential Manager (save Nostr keys to Google Password Manager)
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.play.services.auth)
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
