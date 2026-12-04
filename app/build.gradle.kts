import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

android {
    namespace = "com.vaultspec.pass"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.vaultspec.pass"
        minSdk = 29
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"

        // Production by default, debug builds too. Override with -PapiBaseUrl / -PcloudBaseUrl, or in debug builds
        // with api.base.url / cloud.base.url in local.properties (emulator: http://10.0.2.2:8000 and :8080).
        val apiBaseUrl = (project.findProperty("apiBaseUrl") as String?) ?: "https://pass-api.vaultspec.in"
        buildConfigField("String", "API_BASE_URL", "\"$apiBaseUrl\"")
        // VaultSpec Cloud, where accounts live (the authenticator's backend)
        val cloudBaseUrl = (project.findProperty("cloudBaseUrl") as String?) ?: "https://api.vaultspec.in"
        buildConfigField("String", "CLOUD_BASE_URL", "\"$cloudBaseUrl\"")
    }

    buildTypes {
        debug {
            val localApiBaseUrl = rootProject.file("local.properties").takeIf { it.exists() }
                ?.let { file -> Properties().apply { file.inputStream().use { load(it) } } }
                ?.getProperty("api.base.url")
            val apiBaseUrl = (project.findProperty("apiBaseUrl") as String?) ?: localApiBaseUrl ?: "https://pass-api.vaultspec.in"
            buildConfigField("String", "API_BASE_URL", "\"$apiBaseUrl\"")
            val localCloudBaseUrl = rootProject.file("local.properties").takeIf { it.exists() }
                ?.let { file -> Properties().apply { file.inputStream().use { load(it) } } }
                ?.getProperty("cloud.base.url")
            val cloudBaseUrl = (project.findProperty("cloudBaseUrl") as String?) ?: localCloudBaseUrl ?: "https://api.vaultspec.in"
            buildConfigField("String", "CLOUD_BASE_URL", "\"$cloudBaseUrl\"")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "META-INF/versions/9/OSGI-INF/MANIFEST.MF"
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material3:material3-adaptive-navigation-suite")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-process:2.8.7")

    // Face / fingerprint unlock
    implementation("androidx.biometric:biometric:1.1.0")
    implementation("androidx.fragment:fragment-ktx:1.8.5")

    // Passkey and password provider for Credential Manager (Android 14+)
    implementation("androidx.credentials:credentials:1.5.0")
    // Autofill suggestions shown in the keyboard (Android 11+)
    implementation("androidx.autofill:autofill:1.1.0")

    // One-time code QR codes: the camera in the app (CameraX), read with ZXing, as are screenshots
    implementation("androidx.camera:camera-camera2:1.4.1")
    implementation("androidx.camera:camera-lifecycle:1.4.1")
    implementation("androidx.camera:camera-view:1.4.1")
    implementation("com.google.zxing:core:3.5.3")

    // Argon2id, ML-KEM, ML-DSA, Ed25519, X25519, HKDF, SHA-3
    implementation("org.bouncycastle:bcprov-jdk18on:1.86")

    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")

    testImplementation("junit:junit:4.13.2")
}
