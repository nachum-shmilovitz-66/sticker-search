package com.stickersearch

import android.content.Context
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DescriberTest {
    private fun reply(vararg texts: String) = JSONObject().put(
        "candidates", JSONArray().put(
            JSONObject().put("content", JSONObject().put("parts", JSONArray().apply { texts.forEach { put(JSONObject().put("text", it)) } }))
        )
    ).toString()

    @Test fun parsesReply() =
        assertEquals("בוקר טוב · good morning", Describer.parseReply(reply("בוקר טוב · good morning")))

    @Test fun joinsParts() =
        assertEquals("שלום · hello", Describer.parseReply(reply("שלום · ", "hello")))

    @Test fun noCandidatesIsNull() {
        assertNull(Describer.parseReply("{}"))
        assertNull(Describer.parseReply("""{"candidates":[]}"""))
        assertNull(Describer.parseReply(reply("   ")))
    }

    @Test fun cleanKeepsFirstLineAndStripsWrapping() {
        assertEquals("a · b", Describer.clean("\n  \"a · b\"  \nsecond line"))
        assertEquals("a · b", Describer.clean("```a · b```"))
        assertEquals("a · b", Describer.clean("**a   ·   b**"))
        assertEquals("x y", Describer.clean("x\t y"))
        assertNull(Describer.clean("\"\""))
    }

    @Test fun parsesErrorMessage() {
        assertEquals("API key not valid", Describer.parseError("""{"error":{"code":400,"message":"API key not valid"}}"""))
        assertEquals("No details", Describer.parseError("<html>"))
        assertEquals("No details", Describer.parseError(null))
    }

    @Test fun requestCarriesPromptAndImage() {
        val png = byteArrayOf(1, 2, 3, 4)
        val body = Describer.requestBody(png)
        val parts = body.getJSONArray("contents").getJSONObject(0).getJSONArray("parts")
        assertTrue(parts.getJSONObject(0).getString("text").contains("Hebrew"))
        val inline = parts.getJSONObject(1).getJSONObject("inline_data")
        assertEquals("image/png", inline.getString("mime_type"))
        assertEquals(png.toList(), Base64.decode(inline.getString("data"), Base64.DEFAULT).toList())
        assertTrue("the key never goes in the body", !body.toString().contains("key"))
    }

    @Test fun settingsKeyAndModel() {
        val ctx: Context = ApplicationProvider.getApplicationContext()
        assertEquals(Describer.DEFAULT_MODEL, Describer.model(ctx))
        Describer.setApiKey(ctx, "  abc  ")
        assertEquals("abc", Describer.apiKey(ctx))
        Describer.setModel(ctx, "gemini-x ")
        assertEquals("gemini-x", Describer.model(ctx))
        Describer.setModel(ctx, " ")
        assertEquals(Describer.DEFAULT_MODEL, Describer.model(ctx))
    }

    @Test fun geminiDefaultsToFlashLite() = assertEquals("gemini-flash-lite-latest", Describer.DEFAULT_MODEL)

    @Test fun providerChoiceAndClaudeSettings() {
        val ctx: Context = ApplicationProvider.getApplicationContext()
        assertEquals(Describer.Provider.GEMINI, Describer.provider(ctx))
        Describer.setApiKey(ctx, "g")
        assertTrue(Describer.ready(ctx))
        Describer.setProvider(ctx, Describer.Provider.CLAUDE)
        assertEquals(Describer.Provider.CLAUDE, Describer.provider(ctx))
        assertTrue("no Claude key yet", !Describer.ready(ctx))
        Describer.setClaudeKey(ctx, " sk-test ")
        assertEquals("sk-test", Describer.claudeKey(ctx))
        assertTrue(Describer.ready(ctx))
        assertEquals("claude-opus-5-5", Describer.claudeModel(ctx))
        Describer.setClaudeModel(ctx, "claude-haiku-5-5")
        assertEquals("claude-haiku-5-5", Describer.claudeModel(ctx))
        assertEquals("gemini key kept", "g", Describer.apiKey(ctx))
    }

    @Test fun claudeModelsAreListedWithPrices() {
        assertTrue(ClaudeDescriber.model(ClaudeDescriber.DEFAULT_MODEL) != null)
        val haiku = ClaudeDescriber.model("claude-haiku-5-5")!!
        assertEquals("about \$0.16", ClaudeDescriber.money(haiku.cost(1000)))
        assertEquals("about \$6.40", ClaudeDescriber.money(ClaudeDescriber.model("claude-opus-5-5")!!.cost(1000)))
        assertEquals("about \$21.28", ClaudeDescriber.money(ClaudeDescriber.model("claude-opus-5-5")!!.cost(3325)))
        assertEquals("\$0.10", ClaudeDescriber.price(0.1))
        assertEquals("\$1,234", ClaudeDescriber.price(1234.4))
        assertEquals("under \$0.01", ClaudeDescriber.money(haiku.cost(1)))
        val prices = ClaudeDescriber.MODELS.map { it.cost(1) }
        assertEquals("cheapest first", prices.sorted(), prices)
    }

    @Test fun claudeRunsSeveralAtOnceGeminiOne() {
        val ctx: Context = ApplicationProvider.getApplicationContext()
        assertEquals(8, Describer.parallel(ctx, Describer.Provider.CLAUDE))
        assertEquals(1, Describer.parallel(ctx, Describer.Provider.GEMINI))
        Describer.setClaudeParallel(ctx, 16)
        assertEquals(16, Describer.parallel(ctx, Describer.Provider.CLAUDE))
        assertEquals("Gemini stays one at a time", 1, Describer.parallel(ctx, Describer.Provider.GEMINI))
    }

    @Test fun pacingFollowsTheModel() {
        assertEquals(4_500L, Describer.pauseMs(Describer.Provider.GEMINI, "gemini-flash-lite-latest"))
        assertTrue(Describer.pauseMs(Describer.Provider.GEMINI, "gemini-flash-latest") >= 12_000L)
        assertTrue(Describer.pauseMs(Describer.Provider.CLAUDE, "gemini-flash-latest") < 2_000L)
    }

    @Test(expected = IllegalArgumentException::class)
    fun claudeWithoutKeyFails() {
        val ctx: Context = ApplicationProvider.getApplicationContext()
        Describer.setProvider(ctx, Describer.Provider.CLAUDE)
        Describer.setClaudeKey(ctx, "")
        Describer.describe(ctx, android.graphics.Bitmap.createBitmap(4, 4, android.graphics.Bitmap.Config.ARGB_8888))
    }

    @Test(expected = IllegalArgumentException::class)
    fun describeWithoutKeyFails() {
        val ctx: Context = ApplicationProvider.getApplicationContext()
        Describer.setApiKey(ctx, "")
        Describer.describe(ctx, android.graphics.Bitmap.createBitmap(4, 4, android.graphics.Bitmap.Config.ARGB_8888))
    }
}
