plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.google.devtools.ksp)
    alias(libs.plugins.roborazzi)
    alias(libs.plugins.secrets)
}

android {
    namespace = "com.example"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.aistudio.surgeai.xwvtrq"
        minSdk = 24
        targetSdk = 36
        versionCode = 2
        versionName = "2.00"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // ONNX Runtime ships ~28MB of native libs per ABI. Local TTS targets
        // modern 64-bit devices (arm64) plus the common emulator ABI (x86_64);
        // shipping 32-bit ARM would roughly double the APK for nearly no users.
        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
    }

    signingConfigs {
        create("release") {
            // Read signing credentials from the environment or Gradle
            // properties first, then fall back to the project's .env file
            // (which is gitignored). This keeps the actual passwords out of
            // version control while still letting a release build sign the
            // generated my-upload-key.jks without extra shell setup.
            val envValues = run {
                val envFile = rootProject.file(".env")
                if (envFile.exists()) {
                    envFile.readLines()
                        .mapNotNull { line ->
                            val trimmed = line.trim()
                            if (trimmed.isBlank() || trimmed.startsWith("#") || '=' !in trimmed) return@mapNotNull null
                            val idx = trimmed.indexOf('=')
                            trimmed.substring(0, idx).trim() to trimmed.substring(idx + 1).trim()
                        }
                        .toMap()
                } else emptyMap()
            }
            val keystorePath = System.getenv("KEYSTORE_PATH") ?: "${rootDir}/my-upload-key.jks"
            storeFile = file(keystorePath)
            storePassword = System.getenv("STORE_PASSWORD")
                ?: project.findProperty("STORE_PASSWORD")?.toString()
                ?: envValues["STORE_PASSWORD"]
            keyAlias = "upload"
            keyPassword = System.getenv("KEY_PASSWORD")
                ?: project.findProperty("KEY_PASSWORD")?.toString()
                ?: envValues["KEY_PASSWORD"]
        }
    }

    buildTypes {
        release {
            isCrunchPngs = false
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("release")
        }
        debug {
            // Debug-specific configurations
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
    
    testOptions { 
        unitTests { 
            isIncludeAndroidResources = true 
        } 
    }
}

// Configure the Secrets Gradle Plugin to use .env
secrets {
    propertiesFileName = ".env"
    defaultPropertiesFileName = ".env.example"
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))

    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material.icons.core)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    // Tracks whether the whole app (not just one Activity) is in the
    // foreground, needed to decide whether a finished response should show
    // a system notification or just update the screen normally.
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.room.ktx)
    implementation(libs.androidx.room.runtime)
    implementation(libs.coil.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.okhttp)
    // Real PDF text extraction (PdfBox-Android  a fork of Apache PDFBox that
    // works on the Android runtime). Previously .pdf files were never actually
    // read: DocumentAnalyzer just fabricated placeholder "BINARY METADATA
    // EXTRACTED" text and fed THAT to the AI as if it were the real document.
    implementation(libs.pdfbox.android) {
        // PdfBox-Android pulls BouncyCastle's PKIX/EST support, which contains
        // an opt-in TrustAllX509TrustManager that Android lint flags. Surge only
        // uses PDFBox for text extraction (PDDocument.load + PDFTextStripper),
        // which relies on bcprov/bcutil; the PKIX module is only needed for
        // CMS signature verification and public-key-encrypted PDFs, neither of
        // which the app exposes. Excluding it removes the dead trust-all code
        // instead of suppressing the warning globally.
        exclude(group = "org.bouncycastle", module = "bcpkix-jdk15to18")
    }
    // Local, fully offline TTS: Kokoro-82M (Apache-2.0) runs on-device
    // through ONNX Runtime. No text/audio ever leaves the device.
    implementation(libs.onnxruntime.android)
    // API keys and the app-lock PIN were stored as plaintext in the Room DB
    // despite a comment claiming they were encrypted. This gives real
    // encryption backed by the Android Keystore.
    implementation(libs.androidx.security.crypto)
    // Constraint-aware background sync scheduling (network + battery aware),
    // separate from the in-app/AI background work. Not a permanent service: it
    // only runs on the OS's schedule when the device constraints are met.
    implementation(libs.androidx.work.runtime.ktx)
    // Stable BiometricPrompt for App Lock (STRONG + device credential).
    implementation(libs.androidx.biometric)
    implementation(libs.androidx.fragment.ktx)
    
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.androidx.core)
    testImplementation(libs.androidx.junit)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.roborazzi.junit.rule)
    
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.runner)
    
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
    
    ksp(libs.androidx.room.compiler)
}