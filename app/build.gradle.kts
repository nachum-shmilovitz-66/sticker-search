plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.stickersearch"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.stickersearch"
        // 28: ImageDecoder + InputMethodService.switchToPreviousInputMethod()
        minSdk = 28
        targetSdk = 35
        versionCode = 11
        versionName = "0.3.6"
    }

    // Release key: ~/.android/sticker-search-release.jks (never in the repo). Its password comes
    // from STICKER_KEYSTORE_PASSWORD, or on a Mac from the login Keychain item
    // "sticker-search-release". Without either (CI, another machine) only debug builds work.
    val releaseKeystore = file(System.getenv("STICKER_KEYSTORE") ?: "${System.getProperty("user.home")}/.android/sticker-search-release.jks")
    // Looked up only when a release build is asked for, so debug builds never touch the Keychain.
    val wantsRelease = gradle.startParameter.taskNames.any { it.contains("Release", ignoreCase = true) }
    val releasePassword: String? = if (!wantsRelease) null else System.getenv("STICKER_KEYSTORE_PASSWORD") ?: runCatching {
        val p = ProcessBuilder("security", "find-generic-password", "-s", "sticker-search-release", "-w")
            .redirectErrorStream(false).start()
        p.inputStream.bufferedReader().readText().trim().takeIf { p.waitFor() == 0 && it.isNotEmpty() }
    }.getOrNull()

    signingConfigs {
        create("release") {
            if (releaseKeystore.isFile && releasePassword != null) {
                storeFile = releaseKeystore
                storePassword = releasePassword
                keyAlias = "androiddebugkey"
                keyPassword = releasePassword
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // No silent fallback to the debug key: without the release key, release builds fail.
            signingConfig = signingConfigs.getByName("release")
        }
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }

    buildFeatures {
        compose = true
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
    val bom = platform("androidx.compose:compose-bom:2024.12.01")
    // Claude API (Describe with Claude, owner's own key)
    implementation("com.anthropic:anthropic-java:3.16.0")
    implementation(bom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.core:core-ktx:1.13.1")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.11.1")
    testImplementation("androidx.test:core:1.5.0")
}
