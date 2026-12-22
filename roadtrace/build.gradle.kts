import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.example.roadtrace"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.example.roadtrace"
        minSdk = 26
        targetSdk = 35
        // The cloud build passes these in, so every release counts up automatically.
        versionCode = (project.findProperty("appVersionCode") as String?)?.toInt() ?: 1
        versionName = (project.findProperty("appVersionName") as String?) ?: "1.0.0"

        // Where the app looks for new versions: the newest GitHub release.
        buildConfigField(
            "String",
            "UPDATE_URL",
            "\"https://github.com/eddybaker016-del/claudeapps/releases/latest/download/roadtrace-version.json\"",
        )
    }

    // Every release must be signed with the SAME key, or Android refuses the update.
    // The cloud build reads the key from the repo's secrets (never stored in the code).
    // On your own computer you can use keystore.properties instead (see the README.md at the top of the repo).
    val envStore = System.getenv("KEYSTORE_FILE")
    val keystoreFile = rootProject.file("keystore.properties")
    signingConfigs {
        if (envStore != null) {
            create("release") {
                storeFile = file(envStore)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = "photos" // same signing key as the Photos app
                keyPassword = System.getenv("KEYSTORE_PASSWORD")
            }
        } else if (keystoreFile.exists()) {
            create("release") {
                val p = Properties().apply { keystoreFile.inputStream().use { load(it) } }
                storeFile = rootProject.file(p["storeFile"] as String)
                storePassword = p["storePassword"] as String
                keyAlias = p["keyAlias"] as String
                keyPassword = p["keyPassword"] as String
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")
    // The map (MapLibre with OpenFreeMap's free style, no account or key needed).
    // 13.0.0 is the newest release built with a Kotlin version this project's compiler can read.
    implementation("org.maplibre.gl:android-sdk:13.0.0")
    // Background uploads that wait for internet and retry by themselves.
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    // Photos on pins: showing them, and reading where/when a picture was taken.
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("androidx.exifinterface:exifinterface:1.3.7")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303") // Android's own version is only a stub in tests


}
