plugins {
    id("com.android.application") version "8.7.3" apply false
    // Kotlin 2.0.21: matches the Compose compiler plugin and Compose BOM 2024.12.01 already in the Gradle cache.
    id("org.jetbrains.kotlin.android") version "2.0.21" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.21" apply false
}
