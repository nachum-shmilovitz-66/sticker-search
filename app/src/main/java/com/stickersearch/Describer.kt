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
 * aistudio.google.com), Claude ([ClaudeDescriber]) or OpenAI ([OpenAiDescriber]), each with the
 * user's own API key. Only the sticker image and the prompt are sent, and only when the user asks.
 */
typealias AiModel = ClaudeDescriber.Model

object Describer {
    /** Flash-Lite: the free tier allows about 500 a day and 15 a minute (Flash: about 20 a day). */
    const val DEFAULT_MODEL = "gemini-flash-lite-latest"
    private const val KEY_PROVIDER = "describe_provider"
    private const val KEY_CLAUDE = "claude_api_key"
    private const val KEY_CLAUDE_MODEL = "claude_model"
    private const val KEY_CLAUDE_PARALLEL = "claude_parallel"
    private const val KEY_OPENAI = "openai_api_key"
    private const val KEY_OPENAI_MODEL = "openai_model"

    /** Choices for how many stickers Claude describes at once. */
    val PARALLEL_CHOICES = listOf(4, 8, 16)
    const val DEFAULT_PARALLEL = 8

    enum class Provider(val label: String) { GEMINI("Gemini"), CLAUDE("Claude"), OPENAI("OpenAI") }

    /**
     * Gemini models with an image input, cheapest first, from Google's price list (December 2026).
     * Free keys can use the ones that say so; Flash-Lite allows the most a day.
     */
    val GEMINI_MODELS = listOf(
        AiModel("gemini-3.1-flash-lite", "Gemini 3.1 Flash-Lite", 0.25, 1.50, "Free key OK"),
        AiModel("gemini-flash-lite-latest", "Flash-Lite, newest", 0.30, 2.50, "Default · free key: about 500 a day"),
        AiModel("gemini-3.5-flash-lite", "Gemini 3.5 Flash-Lite", 0.30, 2.50, "Free key OK"),
        AiModel("gemini-3.8-flash", "Gemini 3.8 Flash", 1.50, 7.50, "Better · free key: few a day · half price until Dec 31"),
        AiModel("gemini-4-hydrogen", "Gemini 4 Hydrogen", 1.50, 7.50, "Free key OK"),
        AiModel("gemini-4-neon", "Gemini 4 Neon", 3.0, 15.0, "Paid key only"),
        AiModel("gemini-4-carbon", "Gemini 4 Carbon", 4.0, 20.0, "Paid key only · most capable"),
    )

    /** The price list for [p]. */
    fun models(p: Provider): List<AiModel> = when (p) {
        Provider.GEMINI -> GEMINI_MODELS
        Provider.CLAUDE -> ClaudeDescriber.MODELS
        Provider.OPENAI -> OpenAiDescriber.MODELS
    }

    /** The chosen model for [p], with its price if it's on the list. */
    fun chosenModel(ctx: Context, p: Provider): String = when (p) {
        Provider.GEMINI -> model(ctx)
        Provider.CLAUDE -> claudeModel(ctx)
        Provider.OPENAI -> openAiModel(ctx)
    }
    fun setChosenModel(ctx: Context, p: Provider, m: String) = when (p) {
        Provider.GEMINI -> setModel(ctx, m)
        Provider.CLAUDE -> setClaudeModel(ctx, m)
        Provider.OPENAI -> setOpenAiModel(ctx, m)
    }
    fun priceOf(p: Provider, id: String): AiModel? = models(p).firstOrNull { it.id == id }

    fun key(ctx: Context, p: Provider): String = when (p) {
        Provider.GEMINI -> apiKey(ctx)
        Provider.CLAUDE -> claudeKey(ctx)
        Provider.OPENAI -> openAiKey(ctx)
    }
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

    /**
     * The stickers to describe with [p]: those without a description or, with [all], every one [p] hasn't
     * written a text for, those without a description first.
     */
    fun todo(stickers: List<Sticker>, p: Provider, all: Boolean): List<Sticker> =
        if (all) stickers.filter { it.textBy(p).isBlank() }.sortedBy { it.description.isNotBlank() }
        else stickers.filter { it.description.isBlank() }

    fun provider(ctx: Context): Provider =
        runCatching { Provider.valueOf(prefs(ctx).getString(KEY_PROVIDER, null) ?: "") }.getOrDefault(Provider.GEMINI)
    fun setProvider(ctx: Context, p: Provider) = prefs(ctx).edit().putString(KEY_PROVIDER, p.name).apply()
    fun claudeKey(ctx: Context): String = prefs(ctx).getString(KEY_CLAUDE, "").orEmpty()
    fun setClaudeKey(ctx: Context, key: String) = prefs(ctx).edit().putString(KEY_CLAUDE, key.trim()).apply()
    fun claudeModel(ctx: Context): String = prefs(ctx).getString(KEY_CLAUDE_MODEL, null)?.ifBlank { null } ?: ClaudeDescriber.DEFAULT_MODEL
    fun setClaudeModel(ctx: Context, model: String) = prefs(ctx).edit().putString(KEY_CLAUDE_MODEL, model.trim()).apply()
    fun openAiKey(ctx: Context): String = prefs(ctx).getString(KEY_OPENAI, "").orEmpty()
    fun setOpenAiKey(ctx: Context, key: String) = prefs(ctx).edit().putString(KEY_OPENAI, key.trim()).apply()
    fun openAiModel(ctx: Context): String = prefs(ctx).getString(KEY_OPENAI_MODEL, null)?.ifBlank { null } ?: OpenAiDescriber.DEFAULT_MODEL
    fun setOpenAiModel(ctx: Context, model: String) = prefs(ctx).edit().putString(KEY_OPENAI_MODEL, model.trim()).apply()

    /** Whether the chosen provider has a key. */
    fun ready(ctx: Context): Boolean = key(ctx, provider(ctx)).isNotEmpty()

    /**
     * How many stickers to describe at once. Claude's and OpenAI's limits are per paid account and
     * generous, and most of the time is spent waiting for each answer; Gemini's free tier allows 15
     * a minute. One setting covers both paid providers.
     */
    fun parallel(ctx: Context, provider: Provider): Int = if (provider == Provider.GEMINI) 1 else claudeParallel(ctx)

    fun claudeParallel(ctx: Context): Int =
        prefs(ctx).getInt(KEY_CLAUDE_PARALLEL, DEFAULT_PARALLEL).takeIf { it in PARALLEL_CHOICES } ?: DEFAULT_PARALLEL
    fun setClaudeParallel(ctx: Context, n: Int) = prefs(ctx).edit().putInt(KEY_CLAUDE_PARALLEL, n).apply()

    /** How long to wait between stickers so the free or account rate limit isn't hit. */
    fun pauseMs(provider: Provider, geminiModel: String): Long = when {
        provider != Provider.GEMINI -> 600L
        "lite" in geminiModel -> 4_500L   // 15 a minute
        else -> 12_500L                     // Flash: 5 a minute
    }

    /** The image type: stickers go as PNG, a picture of several ([Recognizer]) as JPEG. */
    fun mime(image: ByteArray): String = if (image.size > 1 && image[0] == 0xFF.toByte() && image[1] == 0xD8.toByte()) "image/jpeg" else "image/png"

    /** The JSON body for one image. */
    fun requestBody(png: ByteArray, prompt: String = PROMPT): JSONObject = JSONObject().put(
        "contents", JSONArray().put(
            JSONObject().put(
                "parts", JSONArray()
                    .put(JSONObject().put("text", prompt))
                    .put(JSONObject().put("inline_data", JSONObject().put("mime_type", mime(png)).put("data", Base64.encodeToString(png, Base64.NO_WRAP))))
            )
        )
    ).put("generationConfig", JSONObject().put("temperature", 0.2))

    /** The description from Gemini's reply, or null if it has none. */
    fun parseReply(body: String): String? = parseText(body)?.let { clean(it) }

    /** All the text in Gemini's reply, or null if it has none. */
    fun parseText(body: String): String? {
        val parts = JSONObject(body).optJSONArray("candidates")?.optJSONObject(0)
            ?.optJSONObject("content")?.optJSONArray("parts") ?: return null
        return (0 until parts.length()).joinToString("") { parts.optJSONObject(it)?.optString("text").orEmpty() }.ifBlank { null }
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

    internal fun readCapped(input: java.io.InputStream): String? =
        input.use { Backup.readLimited(it, 1024L * 1024)?.toString(Charsets.UTF_8) }

    /** Describes one sticker image with the chosen provider. Blocking; call off the main thread. */
    fun describe(ctx: Context, image: Bitmap): String {
        val png = ByteArrayOutputStream().also { image.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        return clean(ask(ctx, png, PROMPT)) ?: throw NoDescriptionException("${provider(ctx).label} sent no description")
    }

    /** What the chosen provider answers to [prompt] about [image]. [long]: about several stickers, so it needs more room. Blocking. */
    fun ask(ctx: Context, image: ByteArray, prompt: String, long: Boolean = false): String {
        val p = provider(ctx)
        if (p == Provider.GEMINI) return askGemini(ctx, image, prompt)
        val key = key(ctx, p)
        require(key.isNotEmpty()) { "No ${p.label} API key in Settings" }
        val model = chosenModel(ctx, p)
        require(validModel(model)) { "Model name can only have letters, digits, dots and dashes" }
        return if (p == Provider.CLAUDE) ClaudeDescriber.ask(key, model, image, prompt, long) else OpenAiDescriber.ask(key, model, image, prompt, long)
    }

    private fun askGemini(ctx: Context, image: ByteArray, prompt: String): String {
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
            conn.outputStream.use { it.write(requestBody(image, prompt).toString().toByteArray()) }
            val code = conn.responseCode
            if (code !in 200..299) {
                throw ApiException(code, parseError(conn.errorStream?.let { readCapped(it) }))
            }
            val body = readCapped(conn.inputStream) ?: throw IOException("Reply too big")
            return parseText(body) ?: throw NoDescriptionException("Gemini sent no description")
        } finally {
            conn.disconnect()
        }
    }
}
