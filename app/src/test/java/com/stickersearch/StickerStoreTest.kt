package com.stickersearch

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class StickerStoreTest {
    private lateinit var ctx: Context

    @Before fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        ctx.filesDir.deleteRecursively(); ctx.filesDir.mkdirs()
        StickerStore.resetForTests()
    }

    @After fun tearDown() = StickerStore.resetForTests()

    private fun bytes(tag: String) = "RIFF0000WEBPVP8 $tag".toByteArray()
    private fun src(name: String) =
        "content://com.android.externalstorage.documents/tree/primary%3AWA/document/primary%3AWA%2F$name"

    @Test fun addCopiesFileAndRejectsDuplicates() {
        val s = StickerStore.add(ctx, bytes("a"), false, "webp", "hello")
        assertNotNull(s)
        assertTrue(File(StickerStore.dir(ctx), s!!.file).isFile)
        assertNull("same image twice", StickerStore.add(ctx, bytes("a"), false, "webp"))
        assertEquals(1, StickerStore.all(ctx).size)
    }

    @Test fun indexSurvivesReload() {
        val s = StickerStore.add(ctx, bytes("a"), true, "webp", "שלום")!!
        StickerStore.markUsed(ctx, s.id)
        StickerStore.resetForTests()
        val back = StickerStore.get(ctx, s.id)!!
        assertEquals("שלום", back.description)
        assertTrue(back.animated)
        assertEquals(1, back.uses)
        assertTrue(back.lastUsed > 0)
    }

    @Test fun setDescriptionTrims() {
        val s = StickerStore.add(ctx, bytes("a"), false, "webp")!!
        StickerStore.setDescription(ctx, s.id, "  hi there \n")
        assertEquals("hi there", StickerStore.get(ctx, s.id)!!.description)
    }

    @Test fun deleteRemovesOwnFileButNeverWhatsAppsFile() {
        val copied = StickerStore.add(ctx, bytes("a"), false, "webp")!!
        StickerStore.addLinked(ctx, listOf(src("STK-20250101-WA0001.webp")))
        val linked = StickerStore.all(ctx).first { it.linked }
        StickerStore.delete(ctx, copied.id)
        StickerStore.delete(ctx, linked.id)
        assertFalse(File(StickerStore.dir(ctx), copied.file).exists())
        assertTrue(StickerStore.all(ctx).isEmpty())
    }

    @Test fun searchOrdersByUseThenNewest() {
        val a = StickerStore.add(ctx, bytes("a"), false, "webp", "cat one")!!
        Thread.sleep(2)
        val b = StickerStore.add(ctx, bytes("b"), false, "webp", "cat two")!!
        StickerStore.add(ctx, bytes("c"), false, "webp", "dog")
        assertEquals(listOf(b.id, a.id), StickerStore.search(ctx, "cat").map { it.id })
        StickerStore.markUsed(ctx, a.id)
        assertEquals(listOf(a.id, b.id), StickerStore.search(ctx, "cat").map { it.id })
    }

    @Test fun wholeWordComesBeforeAMoreUsedPartialMatch() {
        val whole = StickerStore.add(ctx, bytes("a"), false, "webp", "אמן ואמן, ברכה")!!
        val part = StickerStore.add(ctx, bytes("b"), false, "webp", "אוהד נאמן")!!
        val named = StickerStore.add(ctx, bytes("c"), false, "webp", "לב")!!
        StickerStore.addLabels(ctx, setOf(named.id), listOf("אמן"))
        repeat(3) { StickerStore.markUsed(ctx, part.id) }
        StickerStore.markUsed(ctx, named.id)
        assertEquals(listOf(named.id, whole.id, part.id), StickerStore.search(ctx, "אמן").map { it.id })
    }

    /** The keyboard searches on every letter, so odd text must neither fail nor take long. */
    @Test(timeout = 5000) fun hostileSearchTextIsHandled() {
        StickerStore.add(ctx, bytes("a"), false, "webp", "a".repeat(20_000))
        listOf("a".repeat(5_000) + "b", ".*(a+)+$", "\u0000", "😀", "[", "%s").forEach { StickerStore.search(ctx, it) }
        assertEquals(1, StickerStore.search(ctx, "a".repeat(100)).size)
    }

    @Test fun emptySearchListsRecentlyUsedFirst() {
        val a = StickerStore.add(ctx, bytes("a"), false, "webp", "x")!!
        StickerStore.add(ctx, bytes("b"), false, "webp", "y")
        StickerStore.markUsed(ctx, a.id)
        assertEquals(a.id, StickerStore.search(ctx, "").first().id)
        assertEquals(2, StickerStore.search(ctx, "  ").size)
    }

    @Test fun addLinkedDedupesAndUsesReadyDescriptions() {
        File(ctx.filesDir, "descriptions.json").writeText(JSONObject().put("STK-20250101-WA0001.webp", "ready made").toString())
        val n = StickerStore.addLinked(ctx, listOf(src("STK-20250101-WA0001.webp"), src("STK-20250101-WA0002.webp"), src("STK-20250101-WA0001.webp")))
        assertEquals(2, n)
        assertEquals(0, StickerStore.addLinked(ctx, listOf(src("STK-20250101-WA0002.webp"))))
        val one = StickerStore.all(ctx).first { StickerStore.sourceName(it.source) == "STK-20250101-WA0001.webp" }
        assertEquals("ready made", one.description)
        assertTrue(one.linked && one.isWebp)
    }

    @Test fun applyReadyDescriptionsNeverOverwrites() {
        StickerStore.addLinked(ctx, listOf(src("STK-20250101-WA0001.webp"), src("STK-20250101-WA0002.webp")))
        val first = StickerStore.all(ctx).first()
        StickerStore.setDescription(ctx, first.id, "mine")
        File(ctx.filesDir, "descriptions.json").writeText(
            JSONObject().put("STK-20250101-WA0001.webp", "file").put("STK-20250101-WA0002.webp", "file").toString()
        )
        assertEquals(1, StickerStore.applyReadyDescriptions(ctx))
        assertEquals("mine", StickerStore.get(ctx, first.id)!!.description)
    }

    @Test fun applyDescriptionsFillOrReplace() {
        StickerStore.addLinked(ctx, listOf(src("STK-20250101-WA0001.webp"), src("STK-20250101-WA0002.webp")))
        val copied = StickerStore.add(ctx, bytes("a"), false, "webp", "old")!!
        val ids = StickerStore.all(ctx).associateBy { StickerStore.descriptionKey(it) }
        StickerStore.setDescription(ctx, ids["STK-20250101-WA0001.webp"]!!.id, "kept")
        val map = mapOf("STK-20250101-WA0001.webp" to "new1", "STK-20250101-WA0002.webp" to "new2", copied.file to "new3", "nope.webp" to "x")

        assertEquals(1, StickerStore.applyDescriptions(ctx, map, replace = false))
        assertEquals("kept", StickerStore.get(ctx, ids["STK-20250101-WA0001.webp"]!!.id)!!.description)
        assertEquals("new2", StickerStore.get(ctx, ids["STK-20250101-WA0002.webp"]!!.id)!!.description)

        assertEquals(2, StickerStore.applyDescriptions(ctx, map, replace = true))
        assertEquals("new1", StickerStore.get(ctx, ids["STK-20250101-WA0001.webp"]!!.id)!!.description)
        assertEquals("new3", StickerStore.get(ctx, copied.id)!!.description)
    }

    @Test fun descriptionKeyAndSourceName() {
        assertEquals("STK-20250511-WA0040.webp", StickerStore.sourceName(src("STK-20250511-WA0040.webp")))
        val copied = StickerStore.add(ctx, bytes("a"), false, "png")!!
        assertEquals(copied.file, StickerStore.descriptionKey(copied))
        assertFalse(copied.isWebp)
    }

    @Test fun uriShapes() {
        val copied = StickerStore.add(ctx, bytes("a"), false, "webp")!!
        assertEquals("content://com.stickersearch.stickers/s/${copied.file}", StickerStore.uri(copied).toString())
        StickerStore.addLinked(ctx, listOf(src("STK-20250101-WA0001.webp")))
        val linked = StickerStore.all(ctx).first { it.linked }
        assertEquals("content://com.stickersearch.stickers/w/${linked.id}.webp", StickerStore.uri(linked).toString())
    }

    // ---- copying linked stickers into the app (0.3.0) ----

    @Test fun copyLinkedKeepsDescriptionNameAndUses() {
        StickerStore.addLinked(ctx, listOf(src("STK-1.webp")))
        val l = StickerStore.all(ctx).single()
        StickerStore.setDescription(ctx, l.id, "שלום · hello")
        StickerStore.setAiDescription(ctx, l.id, "gemini text")
        StickerStore.markUsed(ctx, l.id)
        assertEquals(StickerStore.CopyResult.COPIED, StickerStore.copyLinked(ctx, l.id, bytes("x"), false, "webp"))
        val c = StickerStore.all(ctx).single()
        assertFalse(c.linked)
        assertEquals("STK-1.webp", c.name)
        assertEquals("STK-1.webp", StickerStore.descriptionKey(c))
        assertEquals("שלום · hello", c.description)
        assertEquals("gemini text", c.aiDescription)
        assertEquals(1, c.uses)
        assertTrue(File(StickerStore.dir(ctx), c.file).readBytes().contentEquals(bytes("x")))
        assertEquals("content://${StickerStore.AUTHORITY}/s/${c.file}", StickerStore.uri(c).toString())
        // survives a reload
        StickerStore.resetForTests()
        assertEquals("STK-1.webp", StickerStore.all(ctx).single().name)
    }

    @Test fun copyLinkedMergesSameImageAndIgnoresUnknown() {
        val own = StickerStore.add(ctx, bytes("same"), false, "webp")!!
        StickerStore.addLinked(ctx, listOf(src("STK-2.webp")))
        val l = StickerStore.all(ctx).first { it.linked }
        StickerStore.setDescription(ctx, l.id, "from link")
        assertEquals(StickerStore.CopyResult.MERGED, StickerStore.copyLinked(ctx, l.id, bytes("same"), false, "webp"))
        assertEquals(listOf(own.id), StickerStore.all(ctx).map { it.id })
        assertEquals("from link", StickerStore.all(ctx).single().description)
        assertEquals(StickerStore.CopyResult.GONE, StickerStore.copyLinked(ctx, "nope", bytes("y"), false, "webp"))
        assertEquals(StickerStore.CopyResult.GONE, StickerStore.copyLinked(ctx, own.id, bytes("y"), false, "webp"))
    }

    @Test fun copiedStickersAreNotAddedAgainFromWhatsApp() {
        StickerStore.addLinked(ctx, listOf(src("STK-3.webp")))
        StickerStore.copyLinked(ctx, StickerStore.all(ctx).single().id, bytes("x"), false, "webp")
        assertEquals(0, StickerStore.addLinked(ctx, listOf(src("STK-3.webp"))))
        val e = WhatsAppFolder.Entry(android.net.Uri.parse(src("STK-3.webp")), "STK-3.webp", Long.MAX_VALUE, false)
        val other = WhatsAppFolder.Entry(android.net.Uri.parse(src("STK-4.webp")), "STK-4.webp", Long.MAX_VALUE, false)
        assertEquals(setOf(e.key), StickerStore.haveKeys(ctx, listOf(e, other)))
        assertEquals(listOf(other.key), WhatsAppFolder.newSince(ctx, listOf(e, other)).map { it.key })
    }

    @Test fun descriptionFilesMatchCopiedStickersByWhatsAppName() {
        StickerStore.addLinked(ctx, listOf(src("STK-5.webp")))
        StickerStore.copyLinked(ctx, StickerStore.all(ctx).single().id, bytes("x"), false, "webp")
        assertEquals(1, StickerStore.applyDescriptions(ctx, mapOf("STK-5.webp" to "חתול · cat"), replace = false))
        assertEquals("חתול · cat", StickerStore.all(ctx).single().description)
    }

    // ---- Gemini's text beside the description ----

    @Test fun geminiTextNeverReplacesADescription() {
        val s = StickerStore.add(ctx, bytes("a"), false, "webp", "mine")!!
        StickerStore.setAiDescription(ctx, s.id, " gemini ")
        val r = StickerStore.get(ctx, s.id)!!
        assertEquals("mine", r.description)
        assertEquals("gemini", r.aiDescription)
    }

    @Test fun geminiTextFillsAnEmptyDescriptionUnlessAskedNotTo() {
        val a = StickerStore.add(ctx, bytes("a"), false, "webp")!!
        val b = StickerStore.add(ctx, bytes("b"), false, "webp")!!
        StickerStore.setAiDescription(ctx, a.id, "dog")
        StickerStore.setAiDescription(ctx, b.id, "cat", fillEmpty = false)
        assertEquals("dog", StickerStore.get(ctx, a.id)!!.description)
        assertEquals("", StickerStore.get(ctx, b.id)!!.description)
    }

    @Test fun claudeTextHasItsOwnField() {
        val s = StickerStore.add(ctx, bytes("a"), false, "webp", "mine")!!
        StickerStore.setAiDescription(ctx, s.id, "gemini says")
        StickerStore.setAiDescription(ctx, s.id, "claude says", provider = Describer.Provider.CLAUDE)
        StickerStore.resetForTests()
        val r = StickerStore.get(ctx, s.id)!!
        assertEquals("mine", r.description)
        assertEquals("gemini says", r.textBy(Describer.Provider.GEMINI))
        assertEquals("claude says", r.textBy(Describer.Provider.CLAUDE))
        assertEquals(1, StickerStore.search(ctx, "claude").size)
        val e = StickerStore.add(ctx, bytes("b"), false, "webp")!!
        StickerStore.setAiDescription(ctx, e.id, "from claude", provider = Describer.Provider.CLAUDE)
        assertEquals("fills an empty description", "from claude", StickerStore.get(ctx, e.id)!!.description)
    }

    @Test fun openAiTextHasItsOwnField() {
        val s = StickerStore.add(ctx, bytes("a"), false, "webp", "mine")!!
        StickerStore.setAiDescription(ctx, s.id, "from openai", provider = Describer.Provider.OPENAI)
        StickerStore.resetForTests()
        val r = StickerStore.get(ctx, s.id)!!
        assertEquals("mine", r.description)
        assertEquals("from openai", r.textBy(Describer.Provider.OPENAI))
        assertEquals("", r.textBy(Describer.Provider.CLAUDE))
        assertEquals(1, StickerStore.search(ctx, "openai").size)
    }

        @Test fun searchFindsGeminiWordsToo() {
        val s = StickerStore.add(ctx, bytes("a"), false, "webp", "שלום")!!
        StickerStore.setAiDescription(ctx, s.id, "waving hello")
        assertEquals(1, StickerStore.search(ctx, "waving").size)
        assertEquals(1, StickerStore.search(ctx, "שלום").size)
        assertEquals(0, StickerStore.search(ctx, "goodbye").size)
    }

    @Test fun clearEmptiesLibraryButNeverTouchesWhatsApp() {
        StickerStore.add(ctx, bytes("a"), false, "webp", "mine")
        val wa = File(ctx.filesDir, "wa.webp").apply { writeBytes(bytes("wa")) } // stands in for WhatsApp's file
        StickerStore.addLinked(ctx, listOf(src("STK-9.webp")))
        File(ctx.filesDir, "descriptions.json").writeText("""{"STK-9.webp":"ready"}""")
        File(ctx.filesDir, "favourites.txt").writeText("STK-9.webp")
        assertEquals(2, StickerStore.clear(ctx, forgetReady = false))
        assertTrue(StickerStore.all(ctx).isEmpty())
        assertTrue(StickerStore.dir(ctx).listFiles().orEmpty().isEmpty())
        assertTrue(wa.isFile)
        assertTrue(StickerStore.hasReadyDescriptions(ctx))
        StickerStore.resetForTests()
        assertTrue("stays empty after reload", StickerStore.all(ctx).isEmpty())
        // Added again: the ready description comes back unless it was forgotten.
        StickerStore.addLinked(ctx, listOf(src("STK-9.webp")))
        assertEquals("ready", StickerStore.all(ctx).single().description)
        StickerStore.clear(ctx, forgetReady = true)
        assertFalse(StickerStore.hasReadyDescriptions(ctx))
        assertTrue("favourites list kept", File(ctx.filesDir, "favourites.txt").isFile)
        StickerStore.addLinked(ctx, listOf(src("STK-9.webp")))
        assertEquals("", StickerStore.all(ctx).single().description)
    }

        @Test fun unreadableIndexIsKeptAside() {
        File(ctx.filesDir, "stickers.json").writeText("{ not json")
        assertTrue(StickerStore.all(ctx).isEmpty())
        assertTrue(ctx.filesDir.listFiles()!!.any { it.name.startsWith("stickers.broken-") })
    }

    @Test fun restoreMergesAndRelinks() {
        val existing = StickerStore.add(ctx, bytes("a"), false, "webp", "")!!
        val items = listOf(
            // Same image as the existing one: merged, its empty description filled.
            StickerStore.Restored(existing.copy(id = "x1", description = "from backup", uses = 5), bytes("a"), ""),
            // New copied sticker.
            StickerStore.Restored(Sticker("x2", "x2.webp", "copied", false, 1, 0, 0, ""), bytes("b"), ""),
            // Linked, found in WhatsApp's folder.
            StickerStore.Restored(Sticker("x3", "", "linked", false, 1, 0, 0, "", "old-uri"), null, "STK-1.webp"),
            // Linked, no longer in WhatsApp's folder.
            StickerStore.Restored(Sticker("x4", "", "gone", false, 1, 0, 0, "", "old-uri-2"), null, "STK-2.webp"),
        )
        val r = StickerStore.restore(ctx, items) { name -> if (name == "STK-1.webp") src("STK-1.webp") else null }
        assertEquals(2, r.added); assertEquals(1, r.merged); assertEquals(1, r.missing)
        val e = StickerStore.get(ctx, existing.id)!!
        assertEquals("from backup", e.description); assertEquals(5, e.uses)
        val linked = StickerStore.all(ctx).first { it.linked }
        assertEquals(src("STK-1.webp"), linked.source); assertEquals("linked", linked.description)
        val copied = StickerStore.all(ctx).first { it.description == "copied" }
        assertTrue(File(StickerStore.dir(ctx), copied.file).isFile)
        assertTrue("new id, not the backup's", copied.id != "x2")
    }

    @Test fun restoreNeverWritesOutsideTheStickerFolder() {
        val evil = Sticker("x", "../../evil.sh", "", false, 1, 0, 0, "")
        StickerStore.restore(ctx, listOf(StickerStore.Restored(evil, bytes("z"), ""))) { null }
        val s = StickerStore.all(ctx).single()
        assertTrue(s.file.matches(Regex("^[A-Za-z0-9-]+\\.(webp|png)$")))
        assertFalse(File(ctx.filesDir.parentFile, "evil.sh").exists())
    }

    // ---- names given to several stickers (0.7.0) ----

    @Test fun namesAreAddedToSeveralAndFoundBySearch() {
        val a = StickerStore.add(ctx, bytes("a"), false, "webp", "first")!!
        val b = StickerStore.add(ctx, bytes("b"), false, "webp", "")!!
        val c = StickerStore.add(ctx, bytes("c"), false, "webp", "third")!!
        assertEquals(2, StickerStore.addLabels(ctx, setOf(a.id, b.id, "gone"), listOf("Captain Flint", "סדרה")))
        assertEquals("nothing new", 0, StickerStore.addLabels(ctx, setOf(a.id), listOf("captain flint")))
        StickerStore.resetForTests()
        assertEquals(setOf(a.id, b.id), StickerStore.search(ctx, "flint סדרה").map { it.id }.toSet())
        assertEquals("with a word of the description", listOf(a.id), StickerStore.search(ctx, "first flint").map { it.id })
        assertEquals("first", StickerStore.get(ctx, a.id)!!.description)
        assertEquals("a name is not a description", "", StickerStore.get(ctx, b.id)!!.description)
        assertTrue(StickerStore.get(ctx, c.id)!!.labels.isEmpty())
    }

    @Test fun descriptionsNeverRemoveNames() {
        val s = StickerStore.add(ctx, bytes("a"), false, "webp", "old")!!
        StickerStore.addLabels(ctx, setOf(s.id), listOf("Flint"))
        StickerStore.setAiDescription(ctx, s.id, "from the AI")
        StickerStore.setDescription(ctx, s.id, "typed")
        StickerStore.applyDescriptions(ctx, mapOf(s.file to "from a file"), replace = true)
        assertEquals(listOf("Flint"), StickerStore.get(ctx, s.id)!!.labels)
    }

    @Test fun namesCanBeTakenOffAndEdited() {
        val a = StickerStore.add(ctx, bytes("a"), false, "webp")!!
        val b = StickerStore.add(ctx, bytes("b"), false, "webp")!!
        StickerStore.addLabels(ctx, setOf(a.id, b.id), listOf("Flint", "Silver"))
        assertEquals(1, StickerStore.removeLabel(ctx, setOf(a.id), "flint"))
        assertEquals(listOf("Silver"), StickerStore.get(ctx, a.id)!!.labels)
        assertEquals("not picked, not changed", listOf("Flint", "Silver"), StickerStore.get(ctx, b.id)!!.labels)
        StickerStore.setLabels(ctx, b.id, "Gunn, Silver")
        assertEquals(listOf("Gunn", "Silver"), StickerStore.get(ctx, b.id)!!.labels)
        StickerStore.setLabels(ctx, b.id, "")
        assertTrue(StickerStore.get(ctx, b.id)!!.labels.isEmpty())
    }

    @Test fun copyingAndMergingKeepNames() {
        StickerStore.addLinked(ctx, listOf(src("STK-1.webp"), src("STK-2.webp")))
        val (one, two) = StickerStore.all(ctx)
        StickerStore.addLabels(ctx, setOf(one.id), listOf("Flint"))
        StickerStore.addLabels(ctx, setOf(two.id), listOf("Silver"))
        StickerStore.copyLinked(ctx, one.id, bytes("same"), false, "webp")
        assertEquals(listOf("Flint"), StickerStore.get(ctx, one.id)!!.labels)
        assertEquals(StickerStore.CopyResult.MERGED, StickerStore.copyLinked(ctx, two.id, bytes("same"), false, "webp"))
        assertEquals(listOf("Flint", "Silver"), StickerStore.all(ctx).single().labels)
    }

    @Test fun restoreJoinsNames() {
        val mine = StickerStore.add(ctx, bytes("a"), false, "webp")!!
        StickerStore.addLabels(ctx, setOf(mine.id), listOf("Flint"))
        val saved = StickerStore.fromJson(JSONObject("""{"id":"x","file":"x.webp","labels":["flint","Silver","  ","Gunn, Ben"]}"""))
        val new = StickerStore.fromJson(JSONObject("""{"id":"y","file":"y.webp","labels":["Pew"]}"""))
        StickerStore.restore(ctx, listOf(StickerStore.Restored(saved, bytes("a"), ""), StickerStore.Restored(new, bytes("b"), ""))) { null }
        assertEquals(listOf("Flint", "Silver", "Gunn Ben"), StickerStore.get(ctx, mine.id)!!.labels)
        assertEquals(listOf("Pew"), StickerStore.all(ctx).first { it.id != mine.id }.labels)
        assertTrue("an index from before 0.7.0", StickerStore.fromJson(JSONObject("""{"id":"z"}""")).labels.isEmpty())
    }
}
