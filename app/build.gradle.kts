import java.net.URI
import java.security.MessageDigest
import java.util.Properties
import java.util.zip.ZipInputStream

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

val localProperties: Properties = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}

/**
 * A native library with its Kotlin bindings, from a GitHub release pinned by version and SHA-256 and unpacked into
 * .deps/. A local build can stand in for it with [property] in local.properties.
 */
fun pinnedLibrary(property: String, repo: String, name: String, version: String, sha256: String): File =
    localProperties.getProperty(property)?.let(::File)
        ?: rootProject.file(".deps/$name-$version/$name").also { dir ->
            if (dir.resolve("src/main/kotlin").isDirectory) return@also
            val url = "https://github.com/VaultSpec/$repo/releases/download/v$version/$name-android.zip"
            val bytes = URI(url).toURL().openStream().use { it.readBytes() }
            val sum = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
            check(sum == sha256) { "$name-android.zip $version: SHA-256 $sum, expected $sha256" }
            val root = dir.parentFile.canonicalFile
            ZipInputStream(bytes.inputStream()).use { zip ->
                generateSequence { zip.nextEntry }.forEach { entry ->
                    val out = root.resolve(entry.name).canonicalFile
                    check(out.path.startsWith(root.path + File.separator)) { "Unexpected path in the archive: ${entry.name}" }
                    if (entry.isDirectory) out.mkdirs() else { out.parentFile.mkdirs(); out.writeBytes(zip.readBytes()) }
                }
            }
        }

// VaultSpec accounts (version 2): the Rust core and its Kotlin client, from github.com/VaultSpec/vaultspec-account.
// Local build: account.lib.dir (vaultspec-account/ffi/dist/android/vaultspec-account).
val accountLib = pinnedLibrary("account.lib.dir", "vaultspec-account", "vaultspec-account", "0.1.2",
    "8c3e38bf9323146ad039434091e0a006c0ae415e8c15dea54c48a4fc39556889")

// VaultSpec Pass core: the Rust library every native Pass app shares (protocol, crypto, sync), from
// github.com/VaultSpec/pass-core. Local build: passcore.lib.dir (pass-core/dist/android/vaultspec-pass-core,
// from its scripts/android.sh).
val passCoreLib = pinnedLibrary("passcore.lib.dir", "pass-core", "vaultspec-pass-core", "0.4.0",
    "154909bd5e11fc645d80a4ce5db7d681c9d0a397d34f83aa267f90c0d4c6b40e")

android {
    namespace = "com.vaultspec.pass"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.vaultspec.pass"
        minSdk = 29
        targetSdk = 36
        versionCode = 4
        versionName = "1.2"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // The processors our Rust libraries are built for. JNA also brings 32-bit x86, and with that in the bundle
        // Play would offer the app to devices it can't start on.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }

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

    sourceSets["main"].kotlin.directories.add(accountLib.resolve("src/main/kotlin").path)
    sourceSets["main"].jniLibs.directories.add(accountLib.resolve("src/main/jniLibs").path)
    sourceSets["main"].kotlin.directories.add(passCoreLib.resolve("src/main/kotlin").path)
    sourceSets["main"].jniLibs.directories.add(passCoreLib.resolve("src/main/jniLibs").path)

    // Unit tests run on the computer, so they load the core built for it
    testOptions.unitTests.all { it.systemProperty("jna.library.path", passCoreLib.resolve("host").path) }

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

    // Passkeys (P-256) and SSH keys, until they move onto pass-core like the rest of the protocol
    implementation("org.bouncycastle:bcprov-jdk18on:1.86")

    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    // The account library's bindings call the Rust core through JNA
    implementation("net.java.dev.jna:jna:5.17.0@aar")

    testImplementation("junit:junit:4.13.2")
    testImplementation("net.java.dev.jna:jna:5.17.0")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
}
