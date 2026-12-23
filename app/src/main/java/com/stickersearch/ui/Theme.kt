package com.stickersearch.ui

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

// Fallback palette (Android 11 and older): a soft WhatsApp-like green.
private val Light = lightColorScheme(
    primary = Color(0xFF006D3B),
    onPrimary = Color.White,
    primaryContainer = Color(0xFF98F7B5),
    onPrimaryContainer = Color(0xFF00210F),
    secondaryContainer = Color(0xFFD1E8D5),
    surface = Color(0xFFFBFDF9),
    surfaceContainer = Color(0xFFEFF1EC),
    surfaceContainerHigh = Color(0xFFE9ECE6),
)
private val Dark = darkColorScheme(
    primary = Color(0xFF7CDA9B),
    onPrimary = Color(0xFF00391C),
    primaryContainer = Color(0xFF00522B),
    onPrimaryContainer = Color(0xFF98F7B5),
    secondaryContainer = Color(0xFF374B3D),
    surface = Color(0xFF101411),
    surfaceContainer = Color(0xFF1C201C),
    surfaceContainerHigh = Color(0xFF262B26),
)

private val AppShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

private val WaDark = Color(0xFF13181C)        // WhatsApp dark sticker panel
private val WaDarkRaised = Color(0xFF23292E)  // its search bar and sheets
private val WaLightRaised = Color(0xFFF0F2F5)

/** The "good news" green of the update dot, readable on this app's light and dark backgrounds. */
fun successGreen(dark: Boolean): Int = if (dark) 0xFF7CDA9B.toInt() else 0xFF2E7D32.toInt()

/** Material You: follows the wallpaper colours on Android 12+, and light/dark with the system. */
@Composable
fun StickerTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val ctx = LocalContext.current
    val base = when {
        Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        dark -> Dark
        else -> Light
    }
    // Backgrounds as in WhatsApp's sticker panel; accents still follow the wallpaper.
    val scheme = if (dark) base.copy(
        background = WaDark, surface = WaDark, surfaceContainer = WaDark,
        surfaceContainerLow = WaDark, surfaceContainerHigh = WaDarkRaised, surfaceContainerHighest = WaDarkRaised,
    ) else base.copy(
        background = Color.White, surface = Color.White, surfaceContainer = Color.White,
        surfaceContainerLow = Color.White, surfaceContainerHigh = WaLightRaised, surfaceContainerHighest = WaLightRaised,
    )
    MaterialTheme(colorScheme = scheme, shapes = AppShapes, content = content)
}
