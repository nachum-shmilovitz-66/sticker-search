package com.stickersearch

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Describes a sticker with OpenAI, using the owner's own API key (platform.openai.com), through
 * the Chat Completions endpoint. Only the 512 px sticker image and the prompt are sent, and only
 * when the user asks.
 */
object OpenAiDescriber {
    const val DEFAULT_MODEL = "gpt-6-luna"
    private const val ENDPOINT = "https://api.openai.com/v1/chat/completions"

    /**
     * Cheapest first. OpenAI's own site couldn't be reached when this list was made (December 2026),
     * so names and prices come from published price lists and may be a little off; any other model
     * name can be typed in Settings.
     */
    val MODELS = listOf(
        AiModel("gpt-6-luna", "GPT-6 Luna", 0.10, 0.50, "Cheapest and fastest"),
        AiModel("gpt-6-sol", "GPT-6 Sol", 2.0, 10.0, "Balanced"),
        AiModel("gpt-6.2-astra", "GPT-6.2 Astra", 8.0, 40.0, "Most capable, most expensive"),
    )

    fun model(id: String) = MODELS.firstOrNull { it.id == id }

    /** The JSON body for one image. No temperature: reasoning models refuse it. */
    fun requestBody(model: String, png: ByteArray, prompt: String = Describer.PROMPT, long: Boolean = false): JSONObject = JSONObject()
        .put("model", model)
        .put("max_completion_tokens", if (long) 12_000 else 2000)
        .put(
            "messages", JSONArray().put(
                JSONObject().put("role", "user").put(
                    "content", JSONArray()
                        .put(JSONObject().put("type", "text").put("text", prompt))
                        .put(
                            JSONObject().put("type", "image_url").put(
                                "image_url", JSONObject()
                                    .put("url", "data:${Describer.mime(png)};base64," + Base64.encodeToString(png, Base64.NO_WRAP))
                                    .put("detail", if (long) "high" else "low") // one 512 px sticker needs no more, and it's cheaper
                            )
                        )
                )
            )
        )

    /** The description from OpenAI's reply; throws [Describer.NoDescriptionException] if it has none. */
    fun parseReply(body: String): String =
        Describer.clean(parseText(body)) ?: throw Describer.NoDescriptionException("OpenAI sent no description")

    /** All the text in OpenAI's reply; throws [Describer.NoDescriptionException] if it has none. */
    fun parseText(body: String): String {
        val msg = JSONObject(body).optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")
            ?: throw Describer.NoDescriptionException("OpenAI sent no description")
        if (!msg.isNull("refusal") && msg.optString("refusal").isNotBlank()) throw Describer.NoDescriptionException("OpenAI declined this sticker")
        val text = if (msg.isNull("content")) "" else msg.optString("content")
        return text.ifBlank { null } ?: throw Describer.NoDescriptionException("OpenAI sent no description")
    }

    /** Blocking; call off the main thread. */
    fun ask(key: String, model: String, image: ByteArray, prompt: String, long: Boolean): String {
        val conn = URL(ENDPOINT).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.instanceFollowRedirects = false // the key header must never follow a redirect elsewhere
            conn.connectTimeout = 15_000
            conn.readTimeout = 90_000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("Authorization", "Bearer $key")
            conn.outputStream.use { it.write(requestBody(model, image, prompt, long).toString().toByteArray()) }
            val code = conn.responseCode
            if (code !in 200..299) {
                throw Describer.ApiException(code, Describer.parseError(conn.errorStream?.let { Describer.readCapped(it) }))
            }
            val body = Describer.readCapped(conn.inputStream) ?: throw IOException("Reply too big")
            return parseText(body)
        } finally {
            conn.disconnect()
        }
    }
}
