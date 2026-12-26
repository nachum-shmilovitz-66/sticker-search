package com.stickersearch

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.FileNotFoundException
import java.text.SimpleDateFormat
import java.util.Locale

/** WhatsApp folder rules, keyboard settings, WebP detection and the sticker provider. */
@RunWith(RobolectricTestRunner::class)
class MiscTest {
    private lateinit var ctx: Context
    private val day = 24L * 60 * 60 * 1000

    @Before fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        ctx.filesDir.deleteRecursively(); ctx.filesDir.mkdirs()
        ctx.getSharedPreferences(StickerKeyboardService.PREFS, Context.MODE_PRIVATE).edit().clear().commit()
        StickerStore.resetForTests()
    }

    @After fun tearDown() = StickerStore.resetForTests()

    private fun date(s: String) = SimpleDateFormat("yyyyMMdd", Locale.ROOT).parse(s)!!.time

    // ---- WhatsApp folder ----

    @Test fun arrivalDateFromName() {
        assertEquals(date("20250511"), WhatsAppFolder.arrivedAt("STK-20250511-WA0040.webp"))
        assertNull(WhatsAppFolder.arrivedAt("photo.webp"))
        assertNull(WhatsAppFolder.arrivedAt("STK-20251399-WA0001.webp")) // month 13
    }

    @Test fun usedAgainNeedsTwoDays() {
        val name = "STK-20250511-WA0040.webp"
        assertFalse(WhatsAppFolder.isReused(name, date("20250511") + day))
        assertTrue(WhatsAppFolder.isReused(name, date("20250511") + 2 * day))
        assertFalse(WhatsAppFolder.isReused("other.webp", System.currentTimeMillis()))
    }

    @Test fun newSinceSkipsOldAndLinked() {
        val u = { n: String -> Uri.parse("content://x/document/$n") }
        val old = WhatsAppFolder.Entry(u("a"), "a.webp", 1_000, false)
        val fresh = WhatsAppFolder.Entry(u("b"), "b.webp", System.currentTimeMillis() + 10_000, false)
        val linkedFresh = WhatsAppFolder.Entry(u("c"), "c.webp", System.currentTimeMillis() + 10_000, false)
        WhatsAppFolder.markSynced(ctx)
        val n = WhatsAppFolder.newSince(ctx, listOf(old, fresh, linkedFresh), setOf(linkedFresh.key))
        assertEquals(listOf(fresh), n)
    }

    @Test fun lastSyncFallsBackToNewestLinkedSticker() {
        assertEquals(0L, WhatsAppFolder.lastSync(ctx))
        StickerStore.addLinked(ctx, listOf("content://x/document/STK-20250101-WA0001.webp"))
        assertEquals(StickerStore.all(ctx).single().added, WhatsAppFolder.lastSync(ctx))
        WhatsAppFolder.markSynced(ctx)
        assertTrue(WhatsAppFolder.lastSync(ctx) >= StickerStore.all(ctx).single().added)
    }

    @Test fun noFolderPermissionMeansNoTree() = assertNull(WhatsAppFolder.tree(ctx))

    // ---- keyboard settings ----

    @Test fun keyboardDefaults() {
        val p = KeyboardPrefs(ctx)
        assertTrue(p.hebrew); assertTrue(p.numberRow); assertTrue(p.vibrate); assertFalse(p.sound)
        assertEquals(KeyboardPrefs.Size.MEDIUM, p.keyHeight)
        assertEquals(KeyboardPrefs.Size.MEDIUM, p.stickerSize)
        assertNull(p.lastTarget)
    }

    @Test fun settingsChangesBumpVersionLanguageDoesNot() {
        val p = KeyboardPrefs(ctx)
        val v0 = p.version
        p.keyHeight = KeyboardPrefs.Size.LARGE
        p.numberRow = false
        assertEquals(v0 + 2, p.version)
        p.hebrew = false
        assertEquals(v0 + 2, p.version)
        val again = KeyboardPrefs(ctx)
        assertEquals(KeyboardPrefs.Size.LARGE, again.keyHeight); assertFalse(again.numberRow); assertFalse(again.hebrew)
    }

    @Test fun badStoredSizeFallsBackToMedium() {
        ctx.getSharedPreferences(StickerKeyboardService.PREFS, Context.MODE_PRIVATE).edit().putString("key_height", "HUGE").commit()
        assertEquals(KeyboardPrefs.Size.MEDIUM, KeyboardPrefs(ctx).keyHeight)
    }

    @Test fun whatsappPackages() =
        assertEquals(setOf("com.whatsapp", "com.whatsapp.w4b"), StickerKeyboardService.WHATSAPP_APPS)

    // ---- WebP detection ----

    private fun webpHeader(flags: Int): ByteArray {
        val b = ByteArray(30)
        "RIFF".toByteArray().copyInto(b, 0); "WEBP".toByteArray().copyInto(b, 8); "VP8X".toByteArray().copyInto(b, 12)
        b[20] = flags.toByte()
        return b
    }

    @Test fun detectsAnimatedWebp() {
        assertTrue(Images.isAnimatedWebp(webpHeader(0x02)))
        assertFalse(Images.isAnimatedWebp(webpHeader(0x00)))
        assertFalse(Images.isAnimatedWebp("GIF89a".toByteArray()))
        assertFalse(Images.isAnimatedWebp(ByteArray(5)))
    }

    @Test fun animatedStickerMustBeStickerSized() {
        val ok = webpHeader(0x02).also { for (i in listOf(24, 27)) { it[i] = 0xFF.toByte(); it[i + 1] = 0x01 } }
        assertNotNull(Images.toSticker(ok))
        assertTrue(Images.toSticker(ok)!!.animated)
        val huge = webpHeader(0x02).also { it[25] = 0x10 } // 4097 px wide
        assertNull(Images.toSticker(huge))
        assertNull(Images.toSticker(ok + ByteArray(1024 * 1024)))
    }

    @Test fun geminiModelNameIsValidated() {
        assertTrue(Describer.validModel("gemini-flash-latest"))
        assertTrue(Describer.validModel("gemini-2.5-flash"))
        assertFalse(Describer.validModel("../../v1/evil"))
        assertFalse(Describer.validModel("a?key=x"))
        assertFalse(Describer.validModel(""))
    }

    // ---- provider ----

    private fun provider() = Robolectric.buildContentProvider(StickerProvider::class.java).create().get()

    @Test fun providerServesOwnFile() {
        val s = StickerStore.add(ctx, "RIFF0000WEBPVP8 a".toByteArray(), false, "webp")!!
        val p = provider()
        val c = p.query(StickerStore.uri(s), null, null, null, null)
        assertTrue(c.moveToFirst())
        assertEquals(s.file, c.getString(0))
        assertEquals(File(StickerStore.dir(ctx), s.file).length(), c.getLong(1))
        assertEquals("image/webp", p.getType(StickerStore.uri(s)))
        assertNotNull(p.openFile(StickerStore.uri(s), "r"))
    }

    @Test(expected = FileNotFoundException::class)
    fun providerRejectsPathTricks() {
        provider().openFile(Uri.parse("content://${StickerStore.AUTHORITY}/s/..%2Fstickers.json"), "r")
    }

    @Test(expected = FileNotFoundException::class)
    fun providerRejectsUnknownLinkedId() {
        provider().openFile(Uri.parse("content://${StickerStore.AUTHORITY}/w/not-a-sticker.webp"), "r")
    }

    @Test(expected = SecurityException::class)
    fun providerIsReadOnly() {
        val s = StickerStore.add(ctx, "RIFF0000WEBPVP8 a".toByteArray(), false, "webp")!!
        provider().openFile(StickerStore.uri(s), "w")
    }

    @Test(expected = UnsupportedOperationException::class)
    fun providerRefusesInsert() {
        provider().insert(Uri.parse("content://${StickerStore.AUTHORITY}/s/x.webp"), null)
    }

    @Test fun filePickerOpensInDownload() {
        val i = OpenFromDownload().createIntent(ApplicationProvider.getApplicationContext(), arrayOf("application/zip"))
        assertEquals(android.content.Intent.ACTION_OPEN_DOCUMENT, i.action)
        assertEquals("content://com.android.externalstorage.documents/document/primary%3ADownload",
            i.getParcelableExtra<Uri>(android.provider.DocumentsContract.EXTRA_INITIAL_URI).toString())
    }
}
