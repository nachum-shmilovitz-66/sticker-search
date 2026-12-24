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
        versionCode = 20
        versionName = "0.6.3"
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
    // The SDK brings Jackson 2.19.4 and OpenTelemetry 1.62, which have published advisories
    // (parser DoS, polymorphic-typing bypasses). Pin the fixed releases.
    implementation(platform("com.fasterxml.jackson:jackson-bom:2.21.7"))
    constraints {
        implementation("io.opentelemetry:opentelemetry-api:1.67.0") { because("GHSA-ccrj-gw8r-854m") }
        implementation("io.opentelemetry:opentelemetry-context:1.67.0") { because("GHSA-ccrj-gw8r-854m") }
        implementation("io.opentelemetry:opentelemetry-common:1.67.0") { because("GHSA-ccrj-gw8r-854m") }
    }
    implementation(bom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.core:core-ktx:1.13.1")
    // Sends kept feedback when the network is back, and the daily new-version check
    implementation("androidx.work:work-runtime:2.10.5")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.11.1")
    testImplementation("androidx.test:core:1.5.0")
    testImplementation("androidx.work:work-testing:2.10.5")
}
