plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Nomor versi dari GitHub Actions (run number); di komputer sendiri = 1
val nomorBuild = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
// Kunci tanda tangan dari GitHub Secrets (lihat PANDUAN.md). Tanpa kunci → APK debug.
val fileKunci = System.getenv("KEYSTORE_FILE")?.let { file(it) }?.takeIf { it.exists() }

android {
    namespace = "net.cendekiaa.ujian"
    compileSdk = 34

    defaultConfig {
        applicationId = "net.cendekiaa.ujian"
        minSdk = 26
        targetSdk = 34
        versionCode = nomorBuild
        versionName = "1.0.$nomorBuild"
    }

    signingConfigs {
        if (fileKunci != null) {
            create("rilis") {
                storeFile = fileKunci
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")?.takeIf { it.isNotBlank() } ?: System.getenv("KEYSTORE_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = if (fileKunci != null) signingConfigs.getByName("rilis") else signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.lifecycle:lifecycle-process:2.8.4")
}
