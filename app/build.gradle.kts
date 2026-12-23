plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.sixcy.randooom"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.sixcy.randooom"
        minSdk = 26
        targetSdk = 37
        versionCode = 17
        versionName = "2.1.9"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }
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

    // Nostr + WebRTC (native)
    implementation(libs.okhttp)
    implementation(libs.stream.webrtc.android)
    implementation(libs.quartz.android)

    // Credential Manager (save Nostr keys to Google Password Manager)
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.play.services.auth)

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
