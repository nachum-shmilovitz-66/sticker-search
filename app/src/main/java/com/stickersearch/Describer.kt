package com.stickersearch

import android.content.Context
import android.graphics.Bitmap
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Writes sticker descriptions with Google Gemini (free tier, the user's own API key from
 * aistudio.google.com) or Claude (the user's own API key, see [ClaudeDescriber]). Only the
 * sticker image is sent, and only when the user asks.
 */
object Describer {
    /** Flash-Lite: the free tier allows about 500 a day and 15 a minute (Flash: about 20 a day). */
    const val DEFAULT_MODEL = "gemini-flash-lite-latest"
    private const val KEY_PROVIDER = "describe_provider"
    private const val KEY_CLAUDE = "claude_api_key"
    private const val KEY_CLAUDE_MODEL = "claude_model"
    private const val KEY_CLAUDE_PARALLEL = "claude_parallel"

    /** Choices for how many stickers Claude describes at once. */
    val PARALLEL_CHOICES = listOf(4, 8, 16)
    const val DEFAULT_PARALLEL = 8

    enum class Provider(val label: String) { GEMINI("Gemini"), CLAUDE("Claude") }
    private const val KEY_API = "gemini_api_key"
    private const val KEY_MODEL = "gemini_model"
    private const val ENDPOINT = "https://generativelanguage.googleapis.com/v1beta/models/%s:generateContent"

    val PROMPT = """
        This is a WhatsApp sticker. Write one line that helps find it by search, in this exact format:
        Hebrew words, comma separated · English words, comma separated
        On each side: first the caption text exactly as written on the sticker (if any), then its
        meaning or mood, then situations where someone would send it, then a few words on what the
        image shows (person or character, clothing, objects). 8 to 20 words per side. If the caption
        is Hebrew slang or a known Israeli TV or movie quote, keep it as written and add its meaning.
        Reply with the line only.
    """.trimIndent()

    class ApiException(val code: Int, message: String) : IOException(message)

    /** The AI answered but gave no usable description for this one sticker; skip it and go on. */
    class NoDescriptionException(message: String) : IOException(message)

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(StickerKeyboardService.PREFS, Context.MODE_PRIVATE)

    fun apiKey(ctx: Context): String = prefs(ctx).getString(KEY_API, "").orEmpty()
    fun setApiKey(ctx: Context, key: String) = prefs(ctx).edit().putString(KEY_API, key.trim()).apply()
    fun model(ctx: Context): String = prefs(ctx).getString(KEY_MODEL, null)?.ifBlank { null } ?: DEFAULT_MODEL
    fun setModel(ctx: Context, model: String) = prefs(ctx).edit().putString(KEY_MODEL, model.trim()).apply()

    fun provider(ctx: Context): Provider =
        runCatching { Provider.valueOf(prefs(ctx).getString(KEY_PROVIDER, null) ?: "") }.getOrDefault(Provider.GEMINI)
    fun setProvider(ctx: Context, p: Provider) = prefs(ctx).edit().putString(KEY_PROVIDER, p.name).apply()
    fun claudeKey(ctx: Context): String = prefs(ctx).getString(KEY_CLAUDE, "").orEmpty()
    fun setClaudeKey(ctx: Context, key: String) = prefs(ctx).edit().putString(KEY_CLAUDE, key.trim()).apply()
    fun claudeModel(ctx: Context): String = prefs(ctx).getString(KEY_CLAUDE_MODEL, null)?.ifBlank { null } ?: ClaudeDescriber.DEFAULT_MODEL
    fun setClaudeModel(ctx: Context, model: String) = prefs(ctx).edit().putString(KEY_CLAUDE_MODEL, model.trim()).apply()

    /** Whether the chosen provider has a key. */
    fun ready(ctx: Context): Boolean = when (provider(ctx)) {
        Provider.GEMINI -> apiKey(ctx).isNotEmpty()
        Provider.CLAUDE -> claudeKey(ctx).isNotEmpty()
    }

    /**
     * How many stickers to describe at once. Claude's limits are per account and generous, and
     * most of the time is spent waiting for each answer; Gemini's free tier allows 15 a minute.
     */
    fun parallel(ctx: Context, provider: Provider): Int = if (provider == Provider.CLAUDE) claudeParallel(ctx) else 1

    fun claudeParallel(ctx: Context): Int =
        prefs(ctx).getInt(KEY_CLAUDE_PARALLEL, DEFAULT_PARALLEL).takeIf { it in PARALLEL_CHOICES } ?: DEFAULT_PARALLEL
    fun setClaudeParallel(ctx: Context, n: Int) = prefs(ctx).edit().putInt(KEY_CLAUDE_PARALLEL, n).apply()

    /** How long to wait between stickers so the free or account rate limit isn't hit. */
    fun pauseMs(provider: Provider, geminiModel: String): Long = when {
        provider == Provider.CLAUDE -> 600L
        "lite" in geminiModel -> 4_500L   // 15 a minute
        else -> 12_500L                     // Flash: 5 a minute
    }

    /** The JSON body for one image. */
    fun requestBody(png: ByteArray): JSONObject = JSONObject().put(
        "contents", JSONArray().put(
            JSONObject().put(
                "parts", JSONArray()
                    .put(JSONObject().put("text", PROMPT))
                    .put(JSONObject().put("inline_data", JSONObject().put("mime_type", "image/png").put("data", Base64.encodeToString(png, Base64.NO_WRAP))))
            )
        )
    ).put("generationConfig", JSONObject().put("temperature", 0.2))

    /** The description from Gemini's reply, or null if it has none. */
    fun parseReply(body: String): String? {
        val parts = JSONObject(body).optJSONArray("candidates")?.optJSONObject(0)
            ?.optJSONObject("content")?.optJSONArray("parts") ?: return null
        val text = (0 until parts.length()).joinToString("") { parts.optJSONObject(it)?.optString("text").orEmpty() }
        return clean(text)
    }

    /** One line, no quotes or markdown around it; null when nothing usable is left. */
    fun clean(text: String): String? {
        val line = text.lines().map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: return null
        val t = line.trim('`', '"', '\'', '*', ' ').replace(Regex("\\s+"), " ")
        return t.ifBlank { null }
    }

    /** The error message in a Gemini error reply, for showing to the user. */
    fun parseError(body: String?): String =
        runCatching { JSONObject(body ?: "").getJSONObject("error").getString("message") }.getOrNull() ?: "No details"

    fun validModel(m: String) = Regex("^[A-Za-z0-9.-]{1,64}$").matches(m)

    private fun readCapped(input: java.io.InputStream): String? =
        input.use { Backup.readLimited(it, 1024L * 1024)?.toString(Charsets.UTF_8) }

    /** Describes one sticker image with the chosen provider. Blocking; call off the main thread. */
    fun describe(ctx: Context, image: Bitmap): String {
        val png = ByteArrayOutputStream().also { image.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        if (provider(ctx) == Provider.CLAUDE) {
            val key = claudeKey(ctx)
            require(key.isNotEmpty()) { "No Claude API key in Settings" }
            val model = claudeModel(ctx)
            require(validModel(model)) { "Model name can only have letters, digits, dots and dashes" }
            return ClaudeDescriber.describe(key, model, png)
        }
        return describeGemini(ctx, png)
    }

    private fun describeGemini(ctx: Context, png: ByteArray): String {
        val key = apiKey(ctx)
        require(key.isNotEmpty()) { "No Gemini API key in Settings" }
        val model = model(ctx)
        require(validModel(model)) { "Model name can only have letters, digits, dots and dashes" }
        val conn = URL(ENDPOINT.format(model)).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.instanceFollowRedirects = false // the key header must never follow a redirect elsewhere
            conn.connectTimeout = 15_000
            conn.readTimeout = 60_000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("x-goog-api-key", key) // a header, so the key never appears in a URL
            conn.outputStream.use { it.write(requestBody(png).toString().toByteArray()) }
            val code = conn.responseCode
            if (code !in 200..299) {
                throw ApiException(code, parseError(conn.errorStream?.let { readCapped(it) }))
            }
            val body = readCapped(conn.inputStream) ?: throw IOException("Reply too big")
            return parseReply(body) ?: throw NoDescriptionException("Gemini sent no description")
        } finally {
            conn.disconnect()
        }
    }
}
