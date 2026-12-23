import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.unofficial.unlimcloud"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.unofficial.unlimcloud"
        minSdk = 24
        targetSdk = 34
        // প্রতিটি GitHub build-এ সংখ্যা বাড়ে, তাই নতুন APK সবসময় পুরনোটির ওপর আপডেট হয়
        // 1000 যোগ করা: নতুন repo-তে run number আবার ১ থেকে শুরু হলেও আগের APK-র চেয়ে বড় থাকে
        versionCode = 1000 + (System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 0)
        versionName = "1.0.0"
        // Telegram API credentials: ইউজারকে দিতে হয় না। বিল্ডের সময় ঢোকে (GitHub Secrets / local.properties)
        val localProps = Properties().apply {
            val f = rootProject.file("local.properties")
            if (f.exists()) f.inputStream().use { load(it) }
        }
        fun cred(name: String): String =
            (System.getenv(name) ?: localProps.getProperty(name) ?: "").trim()
        buildConfigField("int", "TG_API_ID", (cred("TG_API_ID").toIntOrNull() ?: 0).toString())
        buildConfigField("String", "TG_API_HASH", "\"" + cred("TG_API_HASH").replace("\\", "").replace("\"", "") + "\"")
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    // স্থায়ী signing key: CI-তে GitHub Secrets থেকে আসে। না থাকলে debug key (আপডেট-সামঞ্জস্য থাকবে না)
    val keystorePath: String? = System.getenv("KEYSTORE_FILE")
    val hasReleaseKey = keystorePath != null && File(keystorePath).exists()

    signingConfigs {
        if (hasReleaseKey) {
            create("release") {
                storeFile = File(keystorePath!!)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            // TDLib JNI নাম ধরে ক্লাস খোঁজে, তাই minify বন্ধ রাখা জরুরি
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
        debug {
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.14"
    }
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.fragment:fragment-ktx:1.8.2")
    implementation("androidx.activity:activity-compose:1.9.0")
    implementation(platform("androidx.compose:compose-bom:2024.06.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    // ভিডিও প্লেয়ার (ইনস্ট্যান্ট স্ট্রিমিং)
    implementation("androidx.media3:media3-exoplayer:1.3.1")
    implementation("androidx.media3:media3-ui:1.3.1")
    // বিজ্ঞাপন (AdMob + সম্মতি ফর্ম)
    implementation("com.google.android.gms:play-services-ads:23.2.0")
    implementation("com.google.android.ump:user-messaging-platform:2.2.0")
}
