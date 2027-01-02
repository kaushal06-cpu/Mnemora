plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

android {
    namespace = "app.mnemora"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.mnemora"
        minSdk = 30 // Android 11+
        targetSdk = 35
        versionCode = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull()?.coerceAtLeast(1) ?: 1
        versionName = "0.1.0-phase0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
        // Drops unused foreign locale string tables from bundled libraries on AGP 8.7.x.
        resourceConfigurations.add("en")
    }

    packaging {
        jniLibs {
            // Compresses SQLCipher & ML Kit native libraries inside the APK (~25-35% smaller download, zero features removed).
            useLegacyPackaging = true
        }
        resources {
            excludes += setOf(
                "META-INF/LICENSE*",
                "META-INF/NOTICE*",
                "META-INF/DEPENDENCIES",
                "META-INF/*.kotlin_module",
                "META-INF/AL2.0",
                "META-INF/LGPL2.1",
            )
        }
    }

    signingConfigs {
        getByName("debug") {
            val keystorePath = System.getenv("MNEMORA_KEYSTORE_PATH")
            val keystorePassword = System.getenv("MNEMORA_KEYSTORE_PASSWORD")
            val keyAliasEnv = System.getenv("MNEMORA_KEY_ALIAS")
            val keyPasswordEnv = System.getenv("MNEMORA_KEY_PASSWORD")
            val cachedDebugPath = System.getenv("MNEMORA_DEBUG_KEYSTORE_PATH")
            if (!keystorePath.isNullOrBlank() &&
                !keystorePassword.isNullOrBlank() &&
                !keyAliasEnv.isNullOrBlank() &&
                !keyPasswordEnv.isNullOrBlank() &&
                file(keystorePath).exists()
            ) {
                storeFile = file(keystorePath)
                storePassword = keystorePassword
                keyAlias = keyAliasEnv
                keyPassword = keyPasswordEnv
            } else if (!cachedDebugPath.isNullOrBlank() && file(cachedDebugPath).exists()) {
                storeFile = file(cachedDebugPath)
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            }
        }
        create("release") {
            val keystorePath = System.getenv("MNEMORA_KEYSTORE_PATH")
            val keystorePassword = System.getenv("MNEMORA_KEYSTORE_PASSWORD")
            val keyAliasEnv = System.getenv("MNEMORA_KEY_ALIAS")
            val keyPasswordEnv = System.getenv("MNEMORA_KEY_PASSWORD")
            if (!keystorePath.isNullOrBlank() &&
                !keystorePassword.isNullOrBlank() &&
                !keyAliasEnv.isNullOrBlank() &&
                !keyPasswordEnv.isNullOrBlank() &&
                file(keystorePath).exists()
            ) {
                storeFile = file(keystorePath)
                storePassword = keystorePassword
                keyAlias = keyAliasEnv
                keyPassword = keyPasswordEnv
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            val releaseKey = signingConfigs.findByName("release")
            if (releaseKey?.storeFile != null) {
                signingConfig = releaseKey
            }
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
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.navigation:navigation-compose:2.8.5")

    // Encrypted SQLite (verify SQLCipher + vector extension native ABI compatibility in Phase 0)
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")
    implementation("net.zetetic:sqlcipher-android:4.6.1@aar")
    implementation("androidx.sqlite:sqlite:2.4.0")

    // Encrypted local image files wrapped by Android Keystore
    implementation("androidx.security:security-crypto:1.1.0-alpha06")

    // Background classification queue while charging/idle
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    // Explicit modern Fragment library for FragmentActivity + BiometricPrompt + permission/voice launchers
    implementation("androidx.fragment:fragment-ktx:1.8.5")

    // Biometric / PIN app lock
    implementation("androidx.biometric:biometric:1.1.0")

    // Bundled on-device OCR and image labels (models shipped inside APK).
    // Note: Google ML Kit sends non-content diagnostic/latency metrics to Google.
    implementation("com.google.mlkit:text-recognition:16.0.1")
    implementation("com.google.mlkit:image-labeling:17.0.9")

    // Unit tests (fixtures live ONLY in src/test)
    testImplementation("junit:junit:4.13.2")
}
