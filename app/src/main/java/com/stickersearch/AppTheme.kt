package com.stickersearch

import android.content.Context
import android.content.res.Configuration
import android.view.ContextThemeWrapper
import androidx.core.content.edit

/** The app's own light or dark look, chosen in Settings. The keyboard always follows the phone. */
enum class AppTheme(val label: String, private val night: Int?) {
    SYSTEM("System", null), LIGHT("Light", Configuration.UI_MODE_NIGHT_NO), DARK("Dark", Configuration.UI_MODE_NIGHT_YES);

    /**
     * Makes the whole screen (Compose, resources, system bars) use this look. Call it from attachBaseContext;
     * a changed choice needs recreate().
     */
    fun applyTo(screen: ContextThemeWrapper) {
        val n = night ?: return
        screen.applyOverrideConfiguration(Configuration().apply {
            fontScale = 0f   // 0 is "not set": the phone's font size stays
            uiMode = n or (screen.baseContext.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv())
        })
    }

    companion object {
        private fun prefs(ctx: Context) = ctx.getSharedPreferences("look", Context.MODE_PRIVATE)
        fun of(ctx: Context) = entries.firstOrNull { it.name == prefs(ctx).getString("theme", null) } ?: SYSTEM
        fun set(ctx: Context, t: AppTheme) = prefs(ctx).edit { putString("theme", t.name) }
    }
}
