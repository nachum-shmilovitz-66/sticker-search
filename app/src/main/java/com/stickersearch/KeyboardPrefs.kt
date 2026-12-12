package com.stickersearch

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit

/** Keyboard settings, shared by the settings screen and the keyboard. */
class KeyboardPrefs(ctx: Context) {
    private val p: SharedPreferences = ctx.getSharedPreferences(StickerKeyboardService.PREFS, Context.MODE_PRIVATE)

    enum class Size(val label: String) { SMALL("Small"), MEDIUM("Medium"), LARGE("Large") }

    var hebrew: Boolean
        get() = p.getBoolean(StickerKeyboardService.KEY_HEBREW, true)
        set(v) = p.edit { putBoolean(StickerKeyboardService.KEY_HEBREW, v) }

    var keyHeight: Size
        get() = size("key_height")
        set(v) = put("key_height", v.name)

    var stickerSize: Size
        get() = size("sticker_size")
        set(v) = put("sticker_size", v.name)

    var numberRow: Boolean
        get() = p.getBoolean("number_row", true)
        set(v) = put("number_row", v)

    var vibrate: Boolean
        get() = p.getBoolean("key_vibrate", true)
        set(v) = put("key_vibrate", v)

    var sound: Boolean
        get() = p.getBoolean("key_sound", false)
        set(v) = put("key_sound", v)

    /** Bumped on every change, so an open keyboard knows to rebuild itself. */
    val version: Int get() = p.getInt("kb_version", 0)

    val lastTarget: String? get() = p.getString(StickerKeyboardService.KEY_LAST_TARGET, null)

    private fun size(key: String) = runCatching { Size.valueOf(p.getString(key, null) ?: "MEDIUM") }.getOrDefault(Size.MEDIUM)

    private fun put(key: String, v: Any) = p.edit {
        when (v) {
            is Boolean -> putBoolean(key, v)
            is String -> putString(key, v)
        }
        putInt("kb_version", version + 1)
    }
}
