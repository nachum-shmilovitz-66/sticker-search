package com.stickersearch

import com.anthropic.client.AnthropicClient
import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.errors.AnthropicServiceException
import com.anthropic.models.beta.AnthropicBeta
import com.anthropic.models.beta.messages.BetaBase64ImageSource
import com.anthropic.models.beta.messages.BetaContentBlockParam
import com.anthropic.models.beta.messages.BetaImageBlockParam
import com.anthropic.models.beta.messages.BetaOutputConfig
import com.anthropic.models.beta.messages.BetaStopReason
import com.anthropic.models.beta.messages.BetaTextBlockParam
import com.anthropic.models.beta.messages.MessageCreateParams
import java.io.IOException
import java.time.Duration

/**
 * Describes a sticker with Claude, using the owner's own API key (platform.claude.com).
 * Only the 512 px sticker image and the prompt are sent, and only when the user asks.
 */
object ClaudeDescriber {
    const val DEFAULT_MODEL = "claude-opus-5-5"

    /** A Claude model the user can pick, with its price in US dollars per million tokens. */
    data class Model(val id: String, val name: String, val inPerM: Double, val outPerM: Double, val note: String) {
        /** Estimated cost of describing [count] stickers. */
        fun cost(count: Int): Double = count * (TOKENS_IN * inPerM + TOKENS_OUT * outPerM) / 1_000_000
    }

    /** Rough tokens per sticker: a 512 px image plus the prompt in, one line plus brief thinking out. */
    const val TOKENS_IN = 600
    const val TOKENS_OUT = 200

    /** Cheapest first. Prices from Anthropic's price list (December 2026). */
    val MODELS = listOf(
        Model("claude-haiku-5-5", "Haiku 5.5", 0.10, 0.50, "Cheapest and fastest"),
        Model("claude-sonnet-5-5", "Sonnet 5.5", 2.0, 10.0, "Balanced"),
        Model("claude-opus-5-5", "Opus 5.5", 4.0, 20.0, "Very capable"),
        Model("claude-fable-5-2", "Fable 5.2", 8.0, 40.0, "Most capable, most expensive"),
    )

    fun model(id: String): Model? = MODELS.firstOrNull { it.id == id }

    /** "about $0.16", "about $12.80", "about $1,234", "under $0.01". */
    fun money(d: Double): String = when {
        d < 0.01 -> "under \$0.01"
        else -> "about " + price(d)
    }

    /** "$0.10", "$12.80", "$1,234". */
    fun price(d: Double): String = when {
        d < 100 -> "\$" + String.format(java.util.Locale.US, "%.2f", d)
        else -> "\$" + String.format(java.util.Locale.US, "%,.0f", d)
    }

    /** Models that take server-side refusal fallbacks (the API reroutes a refused request). */
    private val FALLBACK_MODELS = setOf("claude-opus-5-5", "claude-sonnet-5-5", "claude-fable-5-2", "claude-fable-5-1")

    private var client: AnthropicClient? = null
    private var clientKey: String? = null

    @Synchronized
    private fun client(key: String): AnthropicClient {
        if (clientKey != key) {
            client?.close()
            client = AnthropicOkHttpClient.builder().apiKey(key).timeout(Duration.ofSeconds(90)).build()
            clientKey = key
        }
        return client!!
    }

    /** Claude's answer to [prompt] about [image], or an exception. Blocking; call off the main thread. */
    fun ask(key: String, model: String, image: ByteArray, prompt: String, long: Boolean): String {
        val block = BetaImageBlockParam.builder()
            .source(
                BetaBase64ImageSource.builder()
                    .mediaType(BetaBase64ImageSource.MediaType.of(Describer.mime(image)))
                    .data(android.util.Base64.encodeToString(image, android.util.Base64.NO_WRAP))
                    .build()
            )
            .build()
        val params = MessageCreateParams.builder()
            .model(model)
            .maxTokens(if (long) 12_000L else 4000L)
            // Describing is a short, simple job: low effort keeps it quick and cheap.
            .outputConfig(BetaOutputConfig.builder().effort(if (long) BetaOutputConfig.Effort.MEDIUM else BetaOutputConfig.Effort.LOW).build())
            .addUserMessageOfContentBlockParams(
                listOf(
                    BetaContentBlockParam.ofImage(block),
                    BetaContentBlockParam.ofText(BetaTextBlockParam.builder().text(prompt).build()),
                )
            )
            .apply {
                if (model in FALLBACK_MODELS) {
                    fallbacksDefault()
                    addBeta(AnthropicBeta.SERVER_SIDE_FALLBACK_2026_07_01)
                }
            }
            .build()
        val reply = try {
            client(key).beta().messages().create(params)
        } catch (e: AnthropicServiceException) {
            // The SDK's message is "<code>: <JSON body>"; show only the human part.
            throw Describer.ApiException(e.statusCode(), Describer.parseError(e.message?.substringAfter(": ")))
        }
        if (reply.stopReason().orElse(null) == BetaStopReason.REFUSAL) throw Describer.NoDescriptionException("Claude declined this sticker")
        val text = reply.content().mapNotNull { b -> b.text().orElse(null)?.text() }.joinToString("")
        return text.ifBlank { null } ?: throw Describer.NoDescriptionException("Claude sent no description")
    }
}
