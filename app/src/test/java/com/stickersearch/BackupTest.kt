package com.stickersearch

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
class BackupTest {
    private lateinit var ctx: Context

    @Before fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        ctx.filesDir.deleteRecursively(); ctx.filesDir.mkdirs()
        StickerStore.resetForTests()
    }

    @After fun tearDown() = StickerStore.resetForTests()

    /** A minimal animated-WebP header (512x512 canvas): passes the sticker check without decoding. */
    private fun bytes(tag: String): ByteArray {
        val b = ByteArray(30) + tag.toByteArray()
        "RIFF".toByteArray().copyInto(b, 0); "WEBP".toByteArray().copyInto(b, 8); "VP8X".toByteArray().copyInto(b, 12)
        b[20] = 0x02
        for (i in listOf(24, 27)) { b[i] = 0xFF.toByte(); b[i + 1] = 0x01 } // 511 + 1 = 512
        return b
    }

    private fun zipNames(b: ByteArray): Map<String, ByteArray> {
        val out = LinkedHashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(b)).use { z ->
            while (true) { val e = z.nextEntry ?: break; out[e.name] = z.readBytes() }
        }
        return out
    }

    @Test fun backupRoundTripIntoEmptyLibrary() {
        StickerStore.add(ctx, bytes("a"), false, "webp", "first")
        StickerStore.add(ctx, bytes("b"), true, "webp", "second")
        val out = ByteArrayOutputStream()
        assertEquals(2, Backup.write(ctx, out))
        val entries = zipNames(out.toByteArray())
        assertTrue("stickers.json" in entries)
        assertEquals(2, entries.keys.count { it.startsWith("stickers/") })

        // A new phone: empty library.
        ctx.filesDir.deleteRecursively(); ctx.filesDir.mkdirs(); StickerStore.resetForTests()
        val r = Backup.restore(ctx, ByteArrayInputStream(out.toByteArray()))
        assertEquals(2, r.added)
        assertEquals(setOf("first", "second"), StickerStore.all(ctx).map { it.description }.toSet())
        assertTrue(StickerStore.all(ctx).first { it.description == "second" }.animated)

        // Restoring the same backup again changes nothing.
        val again = Backup.restore(ctx, ByteArrayInputStream(out.toByteArray()))
        assertEquals(0, again.added); assertEquals(2, again.merged)
        assertEquals(2, StickerStore.all(ctx).size)
    }

    @Test fun linkedStickersWithoutFolderAreCountedMissing() {
        StickerStore.addLinked(ctx, listOf("content://x/tree/a/document/a%2FSTK-20250101-WA0001.webp"))
        val out = ByteArrayOutputStream(); Backup.write(ctx, out)
        val index = JSONObject(String(zipNames(out.toByteArray())["stickers.json"]!!))
        assertEquals("STK-20250101-WA0001.webp", index.getJSONArray("stickers").getJSONObject(0).getString("sourceName"))

        ctx.filesDir.deleteRecursively(); ctx.filesDir.mkdirs(); StickerStore.resetForTests()
        val r = Backup.restore(ctx, ByteArrayInputStream(out.toByteArray()))
        assertEquals(1, r.missing); assertEquals(0, r.added)
    }

    @Test(expected = IllegalArgumentException::class)
    fun zipWithoutIndexIsRejected() {
        val b = ByteArrayOutputStream()
        ZipOutputStream(b).use { it.putNextEntry(ZipEntry("hello.txt")); it.write("hi".toByteArray()); it.closeEntry() }
        Backup.restore(ctx, ByteArrayInputStream(b.toByteArray()))
    }

    @Test fun zipSlipNamesAreHarmless() {
        val index = JSONObject().put("version", 1).put("stickers", org.json.JSONArray().put(
            JSONObject().put("id", "x").put("file", "../../escape.webp").put("description", "d")
        ))
        val b = ByteArrayOutputStream()
        ZipOutputStream(b).use { z ->
            z.putNextEntry(ZipEntry("stickers.json")); z.write(index.toString().toByteArray()); z.closeEntry()
            z.putNextEntry(ZipEntry("stickers/../../escape.webp")); z.write(bytes("e")); z.closeEntry()
        }
        Backup.restore(ctx, ByteArrayInputStream(b.toByteArray()))
        val files = StickerStore.dir(ctx).listFiles()!!.map { it.name }
        assertTrue(files.all { it.matches(Regex("^[A-Za-z0-9-]+\\.webp$")) })
        assertTrue(!java.io.File(ctx.filesDir.parentFile, "escape.webp").exists())
    }

    @Test(timeout = 20_000) fun hostileNamesInABackupAreCutAndCantBreakTheLibrary() {
        fun entry(id: String, labels: Any) = JSONObject().put("id", id).put("file", "$id.webp").put("description", id).put("labels", labels)
        val hostile = org.json.JSONArray().put("x".repeat(1_000_000)).put("a,b\",\"file\":\"../../evil").put("../../evil.sh").put("\u0000\n\u202e").put(JSONObject().put("k", 1)).put(JSONObject.NULL).put(7)
        repeat(200_000) { hostile.put("n$it") }
        val index = JSONObject().put("version", 1).put("stickers", org.json.JSONArray().put(entry("a", hostile)).put(entry("b", "not a list")).put(entry("c", JSONObject())))
        val b = ByteArrayOutputStream()
        ZipOutputStream(b).use { z ->
            z.putNextEntry(ZipEntry("stickers.json")); z.write(index.toString().toByteArray()); z.closeEntry()
            for (n in listOf("a", "b", "c")) { z.putNextEntry(ZipEntry("stickers/$n.webp")); z.write(bytes(n)); z.closeEntry() }
        }
        assertEquals(3, Backup.restore(ctx, ByteArrayInputStream(b.toByteArray())).added)
        StickerStore.resetForTests()   // read back from the saved index
        val all = StickerStore.all(ctx).associateBy { it.description }
        assertEquals(setOf("a", "b", "c"), all.keys)
        assertEquals(30, all["a"]!!.labels.size)
        assertTrue(all["a"]!!.labels.all { it.length <= 60 && ',' !in it && '\n' !in it })
        assertTrue(all["b"]!!.labels.isEmpty() && all["c"]!!.labels.isEmpty())
        assertTrue(all.values.all { it.file.matches(Regex("^[A-Za-z0-9-]+\\.webp$")) })
        assertTrue(java.io.File(ctx.filesDir, "stickers.json").length() < 20_000)
        assertEquals(1, StickerStore.search(ctx, "evil sh").size)
    }

    @Test fun skipsUnknownEntriesAndRejectsTooMany() {
        val b = ByteArrayOutputStream()
        ZipOutputStream(b).use { z ->
            z.putNextEntry(ZipEntry("stickers.json")); z.write("""{"version":1,"stickers":[]}""".toByteArray()); z.closeEntry()
            z.putNextEntry(ZipEntry("other/thing.bin")); z.write(ByteArray(100)); z.closeEntry()
        }
        assertEquals(0, Backup.restore(ctx, ByteArrayInputStream(b.toByteArray())).added)

        val many = ByteArrayOutputStream()
        ZipOutputStream(many).use { z -> repeat(5_001) { z.putNextEntry(ZipEntry("x$it")); z.closeEntry() } }
        try {
            Backup.restore(ctx, ByteArrayInputStream(many.toByteArray()))
            org.junit.Assert.fail("expected too many entries")
        } catch (e: IllegalArgumentException) { }
    }

    @Test fun nonStickerFilesInBackupAreDropped() {
        val index = JSONObject().put("version", 1).put("stickers", org.json.JSONArray().put(
            JSONObject().put("id", "x").put("file", "junk.webp").put("description", "d")
        ))
        val b = ByteArrayOutputStream()
        ZipOutputStream(b).use { z ->
            z.putNextEntry(ZipEntry("stickers.json")); z.write(index.toString().toByteArray()); z.closeEntry()
            z.putNextEntry(ZipEntry("stickers/junk.webp")); z.write("#!/bin/sh echo not an image".toByteArray()); z.closeEntry()
        }
        Backup.restore(ctx, ByteArrayInputStream(b.toByteArray()))
        // On a phone the decoder rejects this outright. Robolectric's stand-in decoder accepts
        // anything, so check the part that holds everywhere: the original bytes are never stored.
        val junk = "#!/bin/sh echo not an image".toByteArray()
        for (f in StickerStore.dir(ctx).listFiles().orEmpty()) assertTrue(!f.readBytes().contentEquals(junk))
    }

    @Test fun readLimitedStopsAtMax() {
        assertEquals(10, Backup.readLimited(ByteArrayInputStream(ByteArray(10)), 10)!!.size)
        assertEquals(null, Backup.readLimited(ByteArrayInputStream(ByteArray(11)), 10))
    }

    @Test fun geminiDescriptionsExportSeparately() {
        val s = StickerStore.add(ctx, bytes("a"), false, "webp", "mine")!!
        StickerStore.setAiDescription(ctx, s.id, "gemini")
        val mine = ByteArrayOutputStream().also { Backup.writeDescriptions(ctx, it) }
        val gem = ByteArrayOutputStream().also { Backup.writeDescriptions(ctx, it, Describer.Provider.GEMINI) }
        assertEquals("mine", JSONObject(mine.toString()).getString(s.file))
        assertEquals("gemini", JSONObject(gem.toString()).getString(s.file))
        StickerStore.setAiDescription(ctx, s.id, "claude", provider = Describer.Provider.CLAUDE)
        val cl = ByteArrayOutputStream().also { Backup.writeDescriptions(ctx, it, Describer.Provider.CLAUDE) }
        assertEquals("claude", JSONObject(cl.toString()).getString(s.file))
    }

    @Test fun backupKeepsNameAndGeminiText() {
        val s = StickerStore.add(ctx, bytes("a"), false, "webp", "mine")!!
        StickerStore.setAiDescription(ctx, s.id, "gemini")
        val out = ByteArrayOutputStream().also { Backup.write(ctx, it) }
        ctx.filesDir.deleteRecursively(); ctx.filesDir.mkdirs(); StickerStore.resetForTests()
        Backup.restore(ctx, ByteArrayInputStream(out.toByteArray()))
        val r = StickerStore.all(ctx).single()
        assertEquals("mine", r.description)
        assertEquals("gemini", r.aiDescription)
    }

    @Test fun descriptionsRoundTrip() {
        StickerStore.add(ctx, bytes("a"), false, "webp", "one")
        StickerStore.add(ctx, bytes("b"), false, "webp", "")
        val out = ByteArrayOutputStream()
        assertEquals(1, Backup.writeDescriptions(ctx, out))
        val map = Backup.readDescriptions(ByteArrayInputStream(out.toByteArray()))
        assertEquals(listOf("one"), map.values.toList())
    }

    @Test fun readDescriptionsSkipsBlanks() {
        val map = Backup.readDescriptions(ByteArrayInputStream("""{"a.webp":"x","b.webp":"  ","c.webp":""}""".toByteArray()))
        assertEquals(mapOf("a.webp" to "x"), map)
    }

    @Test(expected = org.json.JSONException::class)
    fun readDescriptionsRejectsNonJson() {
        Backup.readDescriptions(ByteArrayInputStream("hello".toByteArray()))
    }

    @Test fun backupNamesThatArePathsAreDropped() {
        val index = JSONObject().put("version", 1).put("stickers", org.json.JSONArray()
            .put(JSONObject().put("id", "x").put("file", "a.webp").put("name", "../../.bashrc"))
            .put(JSONObject().put("id", "y").put("file", "b.webp").put("name", "STK-1.webp"))
        )
        val b = ByteArrayOutputStream()
        ZipOutputStream(b).use { z ->
            z.putNextEntry(ZipEntry("stickers.json")); z.write(index.toString().toByteArray()); z.closeEntry()
            z.putNextEntry(ZipEntry("stickers/a.webp")); z.write(bytes("a")); z.closeEntry()
            z.putNextEntry(ZipEntry("stickers/b.webp")); z.write(bytes("b")); z.closeEntry()
        }
        assertEquals(2, Backup.restore(ctx, ByteArrayInputStream(b.toByteArray())).added)
        assertEquals(setOf("", "STK-1.webp"), StickerStore.all(ctx).map { it.name }.toSet())
        val entries = zipNames(ByteArrayOutputStream().also { Backup.writeUndescribed(ctx, it) }.toByteArray())
        assertTrue(entries.keys.none { "/" in it || ".." in it })
        assertEquals(3, entries.size)
    }

    @Test(expected = IllegalArgumentException::class)
    fun zipBombInSkippedEntryIsStopped() {
        val b = ByteArrayOutputStream()
        ZipOutputStream(b).use { z ->
            z.putNextEntry(ZipEntry("junk.bin"))
            val zeros = ByteArray(1024 * 1024)
            repeat(600) { z.write(zeros) } // 600 MB of zeros: compresses to well under 1 MB
            z.closeEntry()
        }
        Backup.restore(ctx, ByteArrayInputStream(b.toByteArray()))
    }

    @Test fun undescribedExportHasImagesAndTemplate() {
        StickerStore.add(ctx, bytes("a"), false, "webp", "described")
        val todo = StickerStore.add(ctx, bytes("b"), false, "webp", "")!!
        val out = ByteArrayOutputStream()
        assertEquals(1, Backup.writeUndescribed(ctx, out))
        val entries = zipNames(out.toByteArray())
        assertEquals(setOf(todo.file, "descriptions.json"), entries.keys)
        assertEquals("", JSONObject(String(entries["descriptions.json"]!!)).getString(todo.file))
    }
}
