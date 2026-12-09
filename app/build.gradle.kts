import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.gms.google-services")
}

// Secrets that must not be committed (TURN credentials) live in local.properties.
val localProps = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}
fun localProp(key: String): String = localProps.getProperty(key, "").replace("\"", "\\\"")

android {
    namespace = "com.truevoice.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.truevoice.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"

        // ---- CONFIGURE THESE (all must be TLS: https / wss) ----
        buildConfigField("String", "DETECT_URL", "\"wss://3fhbbnwm-8000.asse.devtunnels.ms/ws/call\"")
        // Certificate pinning. Example: "sha256/AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="
        // Leave CERT_PIN empty ONLY for local development.
        buildConfigField("String", "PIN_HOST", "\"*.example.com\"")
        buildConfigField("String", "CERT_PIN", "\"\"")

        // TURN relay (needed when phones can't connect directly, e.g. mobile data). Set in local.properties:
        //   turn.urls=turn:host:3478?transport=udp,turns:host:443?transport=tcp
        //   turn.username=...
        //   turn.credential=...
        buildConfigField("String", "TURN_URLS", "\"${localProp("turn.urls")}\"")
        buildConfigField("String", "TURN_USERNAME", "\"${localProp("turn.username")}\"")
        buildConfigField("String", "TURN_CREDENTIAL", "\"${localProp("turn.credential")}\"")
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; buildConfig = true }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.10.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("androidx.security:security-crypto:1.1.0-alpha06")
    // Firebase (free Spark plan): Auth = accounts + email verification, Firestore = unique display names + search
    // Pinned to 33.x: BOM 34+ is compiled with newer Kotlin than this project's 2.0.21. Bump both together.
    implementation(platform("com.google.firebase:firebase-bom:33.16.0"))
    implementation("com.google.firebase:firebase-auth")
    implementation("com.google.firebase:firebase-firestore")
    implementation("com.google.firebase:firebase-storage")
    implementation("com.google.firebase:firebase-messaging")   // wake the app for incoming calls when it's closed
    implementation("com.google.android.gms:play-services-auth:21.2.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.9.0")
    // Prebuilt WebRTC for Android (check for the latest version)
    implementation("io.getstream:stream-webrtc-android:1.3.7")
    implementation("io.coil-kt:coil-compose:2.6.0")
}
