// Test harness for the emulator only: a chat box that accepts stickers like WhatsApp's does.
// Its applicationId is "com.whatsapp" so Sticker Search's WhatsApp-only keyboard opens in it.
// Never install it on a phone that has the real WhatsApp, and never release it.
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.stickersearch.testharness"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.whatsapp"
        minSdk = 28
        targetSdk = 35
        versionCode = 1
        versionName = "test"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
