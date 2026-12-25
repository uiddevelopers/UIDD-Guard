plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
fun prop(name: String): String? = System.getenv(name) ?: (project.findProperty(name) as String?)

// Version comes from the git tag in CI (e.g. v2.4 → 2.4 / 20400); local builds use the defaults.
val appVersionName = prop("APP_VERSION_NAME") ?: "2.5"
val appVersionCode = prop("APP_VERSION_CODE")?.toInt() ?: 20500

android {
    namespace = "com.uidd.guard"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.uidd.guard"
        minSdk = 24
        targetSdk = 36
        versionCode = appVersionCode
        versionName = appVersionName
        ndk { abiFilters += "arm64-v8a" }
    }
    signingConfigs {
        create("release") {
            val ks = prop("UIDD_KEYSTORE")
            if (ks != null && file(ks).exists()) {
                storeFile = file(ks)
                storePassword = prop("UIDD_KEYSTORE_PASSWORD")
                keyAlias = prop("UIDD_KEY_ALIAS") ?: "uidd"
                keyPassword = prop("UIDD_KEY_PASSWORD") ?: prop("UIDD_KEYSTORE_PASSWORD")
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            val rel = signingConfigs.getByName("release")
            // Uses the UIDD release key when provided (CI secrets or local env); otherwise the debug key.
            signingConfig = if (rel.storeFile != null) rel else signingConfigs.getByName("debug")
        }
    }
    buildFeatures { buildConfig = true }

    // Two versions from one codebase:
    //  github → sideloaded APK that updates itself from GitHub Releases
    //  play   → Google Play build: no self-update, no install-packages permission (Play policy)
    flavorDimensions += "store"
    productFlavors {
        create("github") {
            dimension = "store"
            buildConfigField("boolean", "SELF_UPDATE", "true")
            buildConfigField("String", "STORE", "\"GitHub\"")
            buildConfigField("boolean", "LICENCE_REQUIRED", "true")
        }
        create("play") {
            dimension = "store"
            buildConfigField("boolean", "SELF_UPDATE", "false")
            buildConfigField("String", "STORE", "\"Google Play\"")
            // Play's Payments policy requires Google Play billing for paid features, so the Play edition
            // does not ask for the website licence. Set to "true" only after adding Play billing.
            buildConfigField("boolean", "LICENCE_REQUIRED", "false")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    androidResources { noCompress += listOf("tflite", "onnx") }
}
dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.6")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    val camerax = "1.3.4"
    implementation("androidx.camera:camera-core:$camerax")
    implementation("androidx.camera:camera-camera2:$camerax")
    implementation("androidx.camera:camera-lifecycle:$camerax")
    implementation("androidx.camera:camera-view:$camerax")
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.20.0")
    implementation("com.google.mlkit:image-labeling:17.0.9")
    implementation("com.google.mlkit:object-detection:17.0.2")
    implementation("com.google.mlkit:text-recognition:16.0.1")
    implementation("com.google.mlkit:barcode-scanning:17.3.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.8.1")
    implementation("androidx.exifinterface:exifinterface:1.3.7")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.preference:preference-ktx:1.2.1")
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    implementation("androidx.security:security-crypto:1.1.0-alpha06")
}
