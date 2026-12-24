package com.stickersearch

import android.content.ClipDescription
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.inputmethodservice.InputMethodService
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputContentInfo
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/**
 * The sticker keyboard, laid out and coloured like Gboard (Material You on Android 12+).
 *
 * Top: a search bar. Middle: matching stickers. Bottom: Gboard-style English / Hebrew / ?123
 * keys that type into the search bar (a keyboard can't use another keyboard for its own search).
 * Tapping a sticker sends it into the chat. It works only in WhatsApp and WhatsApp Business;
 * opened anywhere else, it switches back to the previous keyboard.
 *
 * Gboard conventions kept: the globe switches language, holding the space bar opens the
 * keyboard picker, holding a top-row letter types its digit, holding delete repeats.
 * The ↓ key hides the keys to show more stickers; tapping the search bar brings them back.
 */
class StickerKeyboardService : InputMethodService() {
    private enum class Layout { EN, HE, SYMBOLS }

    private val query = StringBuilder()
    private var layout = Layout.HE
    private var lastLetters = Layout.HE
    private var shift = false
    private var keysVisible = true
    private lateinit var prefs: KeyboardPrefs
    private var builtVersion = -1
    private var landscape = false
    private var tablet = false

    private lateinit var pal: KeyboardPalette
    private lateinit var queryView: TextView
    private lateinit var clearBtn: ImageView
    private var settingsBtn: ImageView? = null
    private lateinit var emptyView: TextView
    private lateinit var results: FrameLayout
    private lateinit var keys: LinearLayout
    private lateinit var adapter: StickerAdapter

    private val enRows = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
    private val heRows = listOf("'-קראטוןםפ", "שדגכעיחלךף", "זסבהנמצתץ")
    private val symRows = listOf("1234567890", "@#₪_&-+()/", "*\"':;!?")
    private val digits = "1234567890"

    private fun dp(v: Number) = (v.toFloat() * resources.displayMetrics.density).toInt()

    override fun onCreateInputView(): View {
        pal = KeyboardPalette.from(this)
        prefs = KeyboardPrefs(this)
        builtVersion = prefs.version
        landscape = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        tablet = resources.configuration.smallestScreenWidthDp >= 600
        keysVisible = true
        lastLetters = if (prefs.hebrew) Layout.HE else Layout.EN
        layout = lastLetters

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(pal.background)
            setPadding(dp(4), dp(6), dp(4), dp(6))
        }

        // ---- toolbar: [switch keyboard] [ search bar ] [settings] ----
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        bar.addView(iconButton(R.drawable.ic_keyboard, "Back to your keyboard") { backToPreviousKeyboard() })
        val search = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = pill(pal.searchBar)
            setPadding(dp(14), 0, dp(6), 0)
            setOnClickListener { if (!keysVisible) setKeysVisible(true) }
        }
        search.addView(ImageView(this).apply { setImageResource(R.drawable.ic_search); setColorFilter(pal.subText) }, LinearLayout.LayoutParams(dp(20), dp(20)))
        queryView = TextView(this).apply {
            textSize = 16f
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.START
            setPadding(dp(10), 0, dp(4), 0)
        }
        search.addView(queryView, LinearLayout.LayoutParams(0, -2, 1f))
        clearBtn = iconButton(R.drawable.ic_close, "Clear search", size = 32) { query.clear(); refresh() }
        search.addView(clearBtn)
        bar.addView(search, LinearLayout.LayoutParams(0, dp(44), 1f).apply { setMargins(dp(4), 0, dp(4), 0) })
        settingsBtn = iconButton(R.drawable.ic_settings, "") { openManager() }
        bar.addView(settingsBtn)
        updateDot()
        root.addView(bar, LinearLayout.LayoutParams(-1, dp(48)))

        // ---- results ----
        val thumb = thumbPx
        adapter = StickerAdapter(this, thumb)
        val grid = GridView(this).apply {
            columnWidth = thumb
            numColumns = GridView.AUTO_FIT
            stretchMode = GridView.STRETCH_SPACING_UNIFORM
            verticalSpacing = dp(4)
            selector = ripple(0x00000000, dp(14).toFloat())
            setDrawSelectorOnTop(true)
            adapter = this@StickerKeyboardService.adapter
            setOnItemClickListener { _, _, pos, _ -> send(this@StickerKeyboardService.adapter.items[pos]) }
        }
        emptyView = TextView(this).apply {
            setTextColor(pal.subText)
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(dp(24), 0, dp(24), 0)
        }
        grid.emptyView = emptyView
        results = FrameLayout(this).apply { setPadding(0, dp(6), 0, dp(2)) }
        results.addView(grid, FrameLayout.LayoutParams(-1, -1))
        results.addView(emptyView, FrameLayout.LayoutParams(-1, -1))
        root.addView(results, LinearLayout.LayoutParams(-1, resultsHeight()))

        // Same height on every layer, so switching to ?123 doesn't make the keyboard jump.
        keys = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.BOTTOM; setPadding(0, dp(4), 0, 0); minimumHeight = keysHeight }
        root.addView(keys)
        buildKeys()
        refresh()
        // Android 15+ draws the keyboard window edge-to-edge: keep the keys above the system's
        // navigation bar (and its keyboard-switch / hide buttons).
        root.setOnApplyWindowInsetsListener { v, insets ->
            val nav = insets.getInsets(android.view.WindowInsets.Type.navigationBars()).bottom
            v.setPadding(dp(4), dp(6), dp(4), dp(6) + nav)
            insets
        }
        return root
    }

    // The default hides the view when a hardware keyboard is attached; the sticker grid is
    // still needed then.
    override fun onEvaluateInputViewShown(): Boolean {
        super.onEvaluateInputViewShown()
        return true
    }

    override fun onStartInputView(info: EditorInfo, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        updateDot()
        // WhatsApp only: anywhere else, hand the user straight back to their usual keyboard.
        // (Android always lists a keyboard for every app; this is as close to "only in WhatsApp" as it gets.)
        if (info.packageName !in WHATSAPP_APPS) {
            // Don't flash the last search and its stickers over another app while switching away.
            query.clear()
            if (::adapter.isInitialized) refresh()
            android.os.Handler(mainLooper).post {
                toast("Sticker Search works only in WhatsApp")
                // Previous keyboard, else the next one, else let the user pick.
                if (!switchToPreviousInputMethod() && !switchToNextInputMethod(false)) imm().showInputMethodPicker()
            }
            return
        }
        // Settings changed since this view was built: build it again with the new sizes.
        if (::prefs.isInitialized && prefs.version != builtVersion) setInputView(onCreateInputView())
        if (!restarting) {
            query.clear()
            if (::keys.isInitialized && !keysVisible) setKeysVisible(true)
        }
        rememberTarget(info)
        if (::adapter.isInitialized) refresh()
    }

    // ---- keys ----

    // Gboard's proportions: 38 dp keys, rows 46 dp apart, 5 rows with the number row.
    // Gboard's proportions at the default size: 38 dp keys, rows 46 dp apart. Settings make the
    // keys and stickers smaller or larger; landscape uses shorter keys and one row of stickers.
    private val keyH: Int get() {
        var h = when (prefs.keyHeight) { KeyboardPrefs.Size.SMALL -> 34; KeyboardPrefs.Size.MEDIUM -> 38; KeyboardPrefs.Size.LARGE -> 44 }
        if (landscape) h -= 6
        if (tablet) h += 6
        return dp(maxOf(h, 28))
    }
    private val rowGap get() = dp(if (landscape) 3 else 4)
    private val letterRows get() = if (prefs.numberRow) 5 else 4
    private val keysHeight get() = letterRows * (keyH + 2 * rowGap) + dp(4)
    private val thumbPx: Int get() {
        val t = when (prefs.stickerSize) { KeyboardPrefs.Size.SMALL -> 60; KeyboardPrefs.Size.MEDIUM -> 74; KeyboardPrefs.Size.LARGE -> 90 }
        return dp(if (tablet) t + 16 else t)
    }
    private val resultRows get() = if (landscape) 1 else 2
    private fun resultsHeight() = thumbPx * resultRows + dp(14) + if (keysVisible) 0 else keysHeight

    /** A key with the haptics and sound from Settings. */
    private fun newKey() = KeyView(this, pal).apply {
        haptics = prefs.vibrate
        if (prefs.sound) onPress = { (getSystemService(AUDIO_SERVICE) as android.media.AudioManager).playSoundEffect(android.media.AudioManager.FX_KEYPRESS_STANDARD, -1f) }
    }

    // Landscape: keep the chat visible instead of Android's full-screen text box.
    override fun onEvaluateFullscreenMode() = false

    private fun buildKeys() {
        keys.removeAllViews()
        val rows = when (layout) { Layout.EN -> enRows; Layout.HE -> heRows; Layout.SYMBOLS -> symRows }

        // Number row, as in Gboard with "Number row" on. The ?123 layer starts with digits already.
        if (layout != Layout.SYMBOLS && prefs.numberRow) keys.addView(row { digits.forEach { add(letterKey(it), 1f) } })
        keys.addView(row { rows[0].forEach { add(letterKey(it), 1f) } })
        // Row 2: English is indented half a key.
        keys.addView(row {
            if (layout == Layout.EN) spacer(0.5f)
            rows[1].forEach { add(letterKey(it), 1f) }
            if (layout == Layout.EN) spacer(0.5f)
        })
        // Row 3: shift / =\< on the left (not Hebrew), delete on the right.
        keys.addView(row {
            when (layout) {
                Layout.EN -> add(fnKey(icon = R.drawable.ic_shift) { shift = !shift; buildKeys() }.apply { if (shift) role = KeyView.Role.ACCENT }, 1.5f)
                Layout.SYMBOLS -> add(fnKey(label = "=\\<") {}, 1.5f)
                Layout.HE -> {}
            }
            rows[2].forEach { add(letterKey(it), 1f) }
            add(fnKey(icon = R.drawable.ic_backspace) { backspace() }.apply { repeat = true }, if (layout == Layout.HE) 1f else 1.5f)
        })
        // Row 4: ?123  ,  globe  [ space ]  .  ↓
        keys.addView(row {
            add(fnKey(label = if (layout == Layout.SYMBOLS) "ABC" else "?123") {
                layout = if (layout == Layout.SYMBOLS) lastLetters else Layout.SYMBOLS; buildKeys()
            }.apply { pill = true }, 1.5f)
            add(fnKey(label = ",") { type(",") }, 1f)
            add(fnKey(icon = R.drawable.ic_language) { toggleLanguage() }.apply { onLong = { backToPreviousKeyboard() } }, 1f)
            add(newKey().apply {
                role = KeyView.Role.SPACE
                subLabel = if (lastLetters == Layout.HE) "עברית" else "English"
                contentDescription = "Space. Hold to choose a keyboard"
                onKey = { type(" ") }
                onLong = { imm().showInputMethodPicker() }
            }, 4f)
            add(fnKey(label = ".") { type(".") }, 1f)
            add(newKey().apply {
                role = KeyView.Role.FUNCTION
                pill = true
                icon = getDrawable(R.drawable.ic_keyboard_hide)
                contentDescription = "Hide keys to see more stickers"
                onKey = { setKeysVisible(false) }
            }, 1.5f)
        })
    }

    private class RowBuilder(val row: LinearLayout, val keyH: Int, val gap: Int, val vGap: Int) {
        fun add(v: View, weight: Float) {
            row.addView(v, LinearLayout.LayoutParams(0, keyH, weight).apply { setMargins(gap, vGap, gap, vGap) })
        }
        fun spacer(weight: Float) = row.addView(View(row.context), LinearLayout.LayoutParams(0, keyH, weight))
        fun last(): KeyView = row.getChildAt(row.childCount - 1) as KeyView
    }

    private fun row(build: RowBuilder.() -> Unit): LinearLayout {
        val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        RowBuilder(r, keyH, dp(2.5f), rowGap).build()
        return r
    }

    private fun letterKey(c: Char) = newKey().apply {
        val s = if (shift && layout == Layout.EN) c.uppercaseChar().toString() else c.toString()
        label = s
        contentDescription = s
        onKey = { type(s); if (shift) { shift = false; buildKeys() } }
    }

    private fun fnKey(label: String? = null, icon: Int? = null, onClick: () -> Unit) = newKey().apply {
        role = KeyView.Role.FUNCTION
        this.label = label
        if (icon != null) this.icon = getDrawable(icon)
        contentDescription = label
        onKey = onClick
    }

    private fun iconButton(res: Int, desc: String, size: Int = 40, onClick: () -> Unit) = ImageView(this).apply {
        setImageResource(res)
        setColorFilter(pal.subText)
        contentDescription = desc
        val p = dp(size / 5); setPadding(p, p, p, p)
        background = ripple(0x00000000, dp(size).toFloat())
        layoutParams = LinearLayout.LayoutParams(dp(size), dp(size))
        setOnClickListener { onClick() }
    }

    private fun pill(color: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(22).toFloat() }

    private fun ripple(fill: Int, radius: Float): RippleDrawable {
        val mask = GradientDrawable().apply { setColor(0xFFFFFFFF.toInt()); cornerRadius = radius }
        val content = GradientDrawable().apply { setColor(fill); cornerRadius = radius }
        val tint = if (pal.dark) 0x33FFFFFF else 0x22000000
        return RippleDrawable(ColorStateList.valueOf(tint), content, mask)
    }

    // ---- typing ----

    private fun type(s: String) {
        if (s == " " && (query.isEmpty() || query.last() == ' ')) return
        query.append(s)
        refresh()
    }

    private fun backspace() {
        if (query.isNotEmpty()) { query.setLength(query.length - 1); refresh() }
    }

    private fun toggleLanguage() {
        lastLetters = if (lastLetters == Layout.HE) Layout.EN else Layout.HE
        layout = lastLetters
        shift = false
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_HEBREW, lastLetters == Layout.HE).apply() // not a settings change: no rebuild
        buildKeys()
        refresh()
    }

    private fun setKeysVisible(v: Boolean) {
        keysVisible = v
        keys.visibility = if (v) View.VISIBLE else View.GONE
        results.layoutParams = results.layoutParams.apply { height = resultsHeight() }
        results.requestLayout()
    }

    private fun refresh() {
        val q = query.toString()
        if (q.isEmpty()) {
            queryView.text = if (lastLetters == Layout.HE) "חיפוש מדבקות" else "Search stickers"
            queryView.setTextColor(pal.subText)
        } else {
            queryView.text = q
            queryView.setTextColor(pal.keyText)
        }
        clearBtn.visibility = if (q.isEmpty()) View.GONE else View.VISIBLE
        adapter.items = StickerStore.search(this, q)
        if (adapter.items.isEmpty()) {
            emptyView.text = if (StickerStore.all(this).isEmpty())
                "No stickers yet. Tap ⚙ to add yours from WhatsApp."
            else
                "No sticker matches \"$q\""
        }
    }

    // ---- sending ----

    /**
     * Sends through the Commit Content API, the same way Gboard sends stickers. WhatsApp lists
     * "image/webp.wasticker" among the types its chat box accepts; using it asks WhatsApp to
     * treat the image as a sticker rather than a photo. Other apps get plain image/webp.
     */
    private fun send(s: Sticker) {
        if (currentInputEditorInfo?.packageName !in WHATSAPP_APPS) return // WhatsApp only, even mid-switch
        val ic: InputConnection = currentInputConnection ?: return
        val types = currentInputEditorInfo?.contentMimeTypes ?: emptyArray()
        val mime = when {
            s.isWebp && types.contains(WA_STICKER) -> WA_STICKER
            s.isWebp && accepts(types, "image/webp") -> "image/webp"
            !s.isWebp && accepts(types, "image/png") -> "image/png"
            else -> null
        }
        if (mime == null) {
            toast("This text box doesn't accept stickers or images.")
            return
        }
        val info = InputContentInfo(
            StickerStore.uri(s),
            ClipDescription("sticker", arrayOf(mime)), // not the description: that stays private
            null,
        )
        val ok = ic.commitContent(info, InputConnection.INPUT_CONTENT_GRANT_READ_URI_PERMISSION, null)
        if (ok) {
            StickerStore.markUsed(this, s.id)
            query.clear()
            refresh()
        } else {
            toast("The app refused the sticker.")
        }
    }

    private fun accepts(types: Array<String>, mime: String) = types.any { ClipDescription.compareMimeTypes(mime, it) }

    /** Saved for the manager screen, to check what WhatsApp's chat box accepts. */
    private fun rememberTarget(info: EditorInfo) {
        if (info.packageName == packageName) return
        val types = info.contentMimeTypes?.joinToString() ?: "none"
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putString(KEY_LAST_TARGET, "${info.packageName}: $types")
            .apply()
    }

    private fun imm() = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager

    private fun backToPreviousKeyboard() {
        if (!switchToPreviousInputMethod()) imm().showInputMethodPicker()
    }

    /** The green dot on the gear while a newer version is known; the gear then opens Settings, where Updates is. */
    private fun updateDot() {
        val button = settingsBtn ?: return
        val new = Updates.available(this) != null
        button.contentDescription = if (new) "Sticker Search settings, update available" else "Sticker Search settings"
        button.foreground = if (!new) null else android.graphics.drawable.LayerDrawable(arrayOf(GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(com.stickersearch.ui.successGreen(pal.dark))
            setStroke(dp(2), pal.background)
        })).apply {
            setLayerSize(0, dp(16), dp(16))   // 12 and the ring; its middle is the gear's corner
            setLayerGravity(0, Gravity.TOP or Gravity.END)
        }
    }

    private fun openManager() {
        if (Updates.available(this) != null) { startActivities(Updates.screens(this)); return }
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    companion object {
        const val WA_STICKER = "image/webp.wasticker"
        const val PREFS = "sticker_search"
        const val KEY_LAST_TARGET = "last_target"
        const val KEY_HEBREW = "keyboard_hebrew"
        val WHATSAPP_APPS = setOf("com.whatsapp", "com.whatsapp.w4b")
    }
}
