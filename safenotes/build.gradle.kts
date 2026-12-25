import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.example.safenotes"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.example.safenotes"
        minSdk = 26
        targetSdk = 35
        // The cloud build passes these in, so every release counts up automatically.
        versionCode = (project.findProperty("appVersionCode") as String?)?.toInt() ?: 1
        versionName = (project.findProperty("appVersionName") as String?) ?: "1.0.0"

        // Where the app looks for new versions: the newest GitHub release.
        buildConfigField(
            "String",
            "UPDATE_URL",
            "\"https://github.com/eddybaker016-del/claudeapps/releases/latest/download/safenotes-version.json\"",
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

    packaging {
        resources.excludes += setOf("META-INF/versions/9/OSGI-INF/MANIFEST.MF", "META-INF/BCKEY.DSA", "META-INF/BCKEY.SF")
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
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    // Fingerprint / face unlock tied to a hardware-backed key (BiometricPrompt + CryptoObject).
    implementation("androidx.biometric:biometric:1.1.0")
    implementation("androidx.fragment:fragment-ktx:1.8.5")
    // Argon2id, the memory-hard password hash that turns your password into the vault key.
    implementation("org.bouncycastle:bcprov-jdk15to18:1.80")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303") // Android's own version is only a stub in tests
}
