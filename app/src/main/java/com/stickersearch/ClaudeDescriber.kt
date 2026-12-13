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

    /** One description line for [png], or an exception. Blocking; call off the main thread. */
    fun describe(key: String, model: String, png: ByteArray): String {
        val image = BetaImageBlockParam.builder()
            .source(
                BetaBase64ImageSource.builder()
                    .mediaType(BetaBase64ImageSource.MediaType.IMAGE_PNG)
                    .data(android.util.Base64.encodeToString(png, android.util.Base64.NO_WRAP))
                    .build()
            )
            .build()
        val params = MessageCreateParams.builder()
            .model(model)
            .maxTokens(4000L)
            // A short, simple job: low effort keeps it quick and cheap.
            .outputConfig(BetaOutputConfig.builder().effort(BetaOutputConfig.Effort.LOW).build())
            .addUserMessageOfContentBlockParams(
                listOf(
                    BetaContentBlockParam.ofImage(image),
                    BetaContentBlockParam.ofText(BetaTextBlockParam.builder().text(Describer.PROMPT).build()),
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
        if (reply.stopReason().orElse(null) == BetaStopReason.REFUSAL) throw IOException("Claude declined this sticker")
        val text = reply.content().mapNotNull { b -> b.text().orElse(null)?.text() }.joinToString("")
        return Describer.clean(text) ?: throw IOException("Claude sent no description")
    }
}
