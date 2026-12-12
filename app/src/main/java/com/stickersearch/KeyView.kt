package com.stickersearch

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View

/**
 * One keyboard key in the Gboard style: a flat rounded tile with a centred label or icon,
 * a darker tint while pressed, a key click, optional hold-to-repeat (delete) and long-press.
 */
@SuppressLint("ViewConstructor")
class KeyView(ctx: Context, private val pal: KeyboardPalette) : View(ctx) {
    var label: String? = null
        set(v) { field = v; invalidate() }
    var icon: Drawable? = null
        set(v) { field = v?.mutate(); invalidate() }
    var subLabel: String? = null          // small text, e.g. the language on the space bar
    var hint: String? = null              // tiny top-right digit; long-press types it
    var pill = false                      // fully rounded ends, like Gboard's ?123 and enter keys
    var haptics = true                    // vibrate on press (Settings)
    var onPress: (() -> Unit)? = null     // e.g. the key-press sound
    var role: Role = Role.LETTER
        set(v) { field = v; invalidate() }
    var repeat = false
    var onKey: (() -> Unit)? = null
    var onLong: (() -> Unit)? = null

    enum class Role { LETTER, FUNCTION, ACCENT, SPACE }

    private val d = resources.displayMetrics.density
    private val rect = RectF()
    private val bg = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Typeface.create("sans-serif", Typeface.NORMAL) }
    private var down = false
    private var longFired = false

    private val repeater = object : Runnable {
        override fun run() { onKey?.invoke(); postDelayed(this, 50) }
    }
    private val longPress = Runnable { longFired = true; performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); onLong?.invoke() }

    override fun onDraw(canvas: Canvas) {
        val (fill, ink) = when (role) {
            Role.LETTER, Role.SPACE -> pal.key to pal.keyText
            Role.FUNCTION -> pal.function to pal.functionText
            Role.ACCENT -> pal.accent to pal.onAccent
        }
        bg.color = if (down) pal.pressed(fill) else fill
        rect.set(0f, 0f, width.toFloat(), height.toFloat())
        val r = if (pill) height / 2f else 7 * d
        canvas.drawRoundRect(rect, r, r, bg)

        icon?.let {
            val s = (22 * d).toInt()
            val l = (width - s) / 2; val t = (height - s) / 2
            it.setBounds(l, t, l + s, t + s)
            it.setTint(ink)
            it.draw(canvas)
        }
        label?.let {
            text.color = ink
            text.textSize = (if (role == Role.LETTER) 23 else if (it.length > 3) 14 else 16) * d
            val y = height / 2f - (text.descent() + text.ascent()) / 2
            canvas.drawText(it, width / 2f, y, text)
        }
        hint?.let {
            text.color = pal.subText
            text.textSize = 10.5f * d
            canvas.drawText(it, width - 7 * d, 13 * d, text)
        }
        subLabel?.let {
            text.color = pal.subText
            text.textSize = 13 * d
            val y = height / 2f - (text.descent() + text.ascent()) / 2
            canvas.drawText(it, width / 2f, y, text)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                down = true; longFired = false; invalidate()
                if (haptics) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                onPress?.invoke()
                if (repeat) { onKey?.invoke(); postDelayed(repeater, 400) }
                else if (onLong != null) postDelayed(longPress, 450)
            }
            MotionEvent.ACTION_UP -> {
                val inside = e.x in 0f..width.toFloat() && e.y in 0f..height.toFloat()
                stop()
                if (inside && !repeat && !longFired) onKey?.invoke()
            }
            MotionEvent.ACTION_CANCEL -> stop()
        }
        return true
    }

    private fun stop() {
        down = false; invalidate()
        removeCallbacks(repeater); removeCallbacks(longPress)
    }
}

/** Keyboard colours: Material You (wallpaper-based) on Android 12+, Gboard-like defaults otherwise. */
data class KeyboardPalette(
    val background: Int,
    val key: Int,
    val keyText: Int,
    val function: Int,
    val functionText: Int,
    val accent: Int,
    val onAccent: Int,
    val subText: Int,
    val searchBar: Int,
    val dark: Boolean,
) {
    /** Pressed tint: a little darker in light mode, lighter in dark mode. */
    fun pressed(c: Int): Int {
        val f = if (dark) 1.25f else 0.88f
        fun ch(v: Int) = (v * f).toInt().coerceIn(0, 255)
        return (c and 0xFF000000.toInt()) or (ch(c shr 16 and 0xFF) shl 16) or (ch(c shr 8 and 0xFF) shl 8) or ch(c and 0xFF)
    }

    companion object {
        private fun blend(a: Int, b: Int): Int {
            fun ch(sh: Int) = (((a shr sh) and 0xFF) + ((b shr sh) and 0xFF)) / 2 shl sh
            return 0xFF000000.toInt() or ch(16) or ch(8) or ch(0)
        }

        fun from(ctx: Context): KeyboardPalette {
            val dark = (ctx.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                android.content.res.Configuration.UI_MODE_NIGHT_YES
            if (android.os.Build.VERSION.SDK_INT >= 31) {
                return if (dark) KeyboardPalette(
                    background = ctx.getColor(android.R.color.system_neutral1_900),
                    key = ctx.getColor(android.R.color.system_neutral2_800),
                    keyText = ctx.getColor(android.R.color.system_neutral1_50),
                    // Gboard's function keys sit between tones 20 and 30.
                    function = blend(ctx.getColor(android.R.color.system_accent2_700), ctx.getColor(android.R.color.system_accent2_800)),
                    functionText = ctx.getColor(android.R.color.system_accent2_50),
                    accent = ctx.getColor(android.R.color.system_accent1_200),
                    onAccent = ctx.getColor(android.R.color.system_accent1_900),
                    subText = ctx.getColor(android.R.color.system_neutral2_300),
                    searchBar = ctx.getColor(android.R.color.system_neutral2_800),
                    dark = true,
                ) else KeyboardPalette(
                    background = ctx.getColor(android.R.color.system_neutral1_50),
                    key = ctx.getColor(android.R.color.system_neutral1_10),
                    keyText = ctx.getColor(android.R.color.system_neutral1_900),
                    function = ctx.getColor(android.R.color.system_accent2_100),
                    functionText = ctx.getColor(android.R.color.system_accent2_900),
                    accent = ctx.getColor(android.R.color.system_accent1_200),
                    onAccent = ctx.getColor(android.R.color.system_accent1_900),
                    subText = ctx.getColor(android.R.color.system_neutral2_600),
                    searchBar = ctx.getColor(android.R.color.system_neutral1_10),
                    dark = false,
                )
            }
            fun h(s: String) = android.graphics.Color.parseColor(s)
            return if (dark) KeyboardPalette(h("#1F1F1F"), h("#3A3A3C"), h("#E6E1E5"), h("#4A4458"), h("#E8DEF8"),
                h("#A8C7FA"), h("#062E6F"), h("#C4C7C5"), h("#3A3A3C"), true)
            else KeyboardPalette(h("#EEF1F6"), h("#FFFFFF"), h("#1F1F1F"), h("#D3E3FD"), h("#041E49"),
                h("#A8C7FA"), h("#041E49"), h("#5F6368"), h("#FFFFFF"), false)
        }
    }
}
