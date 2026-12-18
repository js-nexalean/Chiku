plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// AI key is baked into the app at build time:
// 1) GitHub secret GEMINI_API_KEY (recommended), else 2) local app/gemini_key.txt
val geminiKeyRaw: String = System.getenv("GEMINI_API_KEY")?.trim()?.takeIf { it.isNotEmpty() }
    ?: file("gemini_key.txt").takeIf { it.exists() }?.readText()?.trim()
    ?: ""
val geminiKeyEscaped: String = geminiKeyRaw.replace("\\", "\\\\").replace("\"", "\\\"")
println("AI-Writer build check -> GEMINI_API_KEY loaded: ${geminiKeyRaw.isNotEmpty()} (length=${geminiKeyRaw.length})")

android {
    namespace = "com.example.floatingball"
    compileSdk = 35

    defaultConfig {
        // Kept identical so existing installed builds update in place without uninstalling
        applicationId = "com.nexalean.chiku"
        minSdk = 26
        targetSdk = 35
        versionCode = 9
        versionName = "3.5"
        buildConfigField("String", "GEMINI_API_KEY", "\"$geminiKeyEscaped\"")
    }

    signingConfigs {
        create("release") {
            storeFile = file("release.jks")
            storePassword = "password123"
            keyAlias = "chiku"
            keyPassword = "password123"
        }
    }

    buildTypes {
        getByName("release") {
            isDebuggable = false
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
        }
    }

    buildFeatures {
        buildConfig = true
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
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
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
}
