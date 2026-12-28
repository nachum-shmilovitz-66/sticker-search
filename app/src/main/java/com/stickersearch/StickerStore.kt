package com.stickersearch

import android.content.Context
import android.graphics.ImageDecoder
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.UUID

data class Sticker(
    val id: String,
    val file: String,
    var description: String,
    val animated: Boolean,
    val added: Long,
    var uses: Int,
    var lastUsed: Long,
    val hash: String,
    /** Document URI of a sticker linked in place in WhatsApp's folder; empty for copied files. */
    val source: String = "",
    /** WhatsApp's file name (STK-….webp) of a sticker copied from WhatsApp; empty otherwise. */
    val name: String = "",
    /** Gemini's description, written on the phone. Kept beside [description], never replacing it. */
    var aiDescription: String = "",
    /** Claude's description, written on the phone. Kept beside the others, never replacing them. */
    var claudeDescription: String = "",
    /** OpenAI's description, written on the phone. Kept beside the others, never replacing them. */
    var openaiDescription: String = "",
    /** Names the person gave this sticker, such as a character or a series. No description ever replaces them. */
    var labels: List<String> = emptyList(),
) {
    /** What [p] wrote for this sticker, or "". */
    fun textBy(p: Describer.Provider) = when (p) {
        Describer.Provider.GEMINI -> aiDescription
        Describer.Provider.CLAUDE -> claudeDescription
        Describer.Provider.OPENAI -> openaiDescription
    }

    val linked get() = source.isNotEmpty()
    val isWebp get() = linked || file.endsWith(".webp")
}

/**
 * The sticker library: image files in filesDir/stickers plus one JSON index (stickers.json)
 * holding each sticker's description. The keyboard and the manager screen run in the same
 * process, so they share this in-memory copy.
 *
 * The index format is deliberately plain so the same library can later be synced to the
 * iOS and desktop versions.
 */
object StickerStore {
    const val AUTHORITY = "com.stickersearch.stickers"

    private var cache: MutableList<Sticker>? = null

    /** Tests: forget the in-memory copy so the next call reads stickers.json again. */
    @Synchronized
    internal fun resetForTests() { cache = null }

    fun dir(ctx: Context): File = File(ctx.filesDir, "stickers").apply { mkdirs() }

    private fun indexFile(ctx: Context) = File(ctx.filesDir, "stickers.json")

    fun uri(s: Sticker): Uri =
        if (s.linked) Uri.parse("content://$AUTHORITY/w/${s.id}.webp")
        else Uri.parse("content://$AUTHORITY/s/${s.file}")

    /** Where to decode the sticker image from: our own file, or the linked WhatsApp file. */
    fun imageSource(ctx: Context, s: Sticker): ImageDecoder.Source =
        if (s.linked) ImageDecoder.createSource(ctx.contentResolver, Uri.parse(s.source))
        else ImageDecoder.createSource(File(dir(ctx), s.file))

    @Synchronized
    fun linkedSources(ctx: Context): Set<String> = load(ctx).mapNotNullTo(HashSet()) { it.source.ifEmpty { null } }

    /** WhatsApp file names of stickers already copied into the app. */
    @Synchronized
    fun copiedNames(ctx: Context): Set<String> = load(ctx).mapNotNullTo(HashSet()) { it.name.ifEmpty { null } }

    /** Keys of the WhatsApp folder entries already in the library, linked or copied. */
    fun haveKeys(ctx: Context, entries: List<WhatsAppFolder.Entry>): Set<String> {
        val linked = linkedSources(ctx)
        val copied = copiedNames(ctx)
        return entries.filter { it.key in linked || it.name in copied }.mapTo(HashSet(linked)) { it.key }
    }

    enum class CopyResult { COPIED, MERGED, GONE }

    /**
     * Turns a linked sticker into the app's own copy of [bytes] (already checked by
     * Images.toSticker), so it stays even if WhatsApp deletes its file. Keeps the description,
     * Gemini's text, use counts and WhatsApp's file name. If the same image is already copied,
     * the two are merged.
     */
    @Synchronized
    fun copyLinked(ctx: Context, id: String, bytes: ByteArray, animated: Boolean, ext: String): CopyResult {
        val list = load(ctx)
        val i = list.indexOfFirst { it.id == id }
        if (i < 0 || !list[i].linked) return CopyResult.GONE
        val s = list[i]
        val hash = sha1(bytes)
        val twin = list.firstOrNull { !it.linked && it.hash == hash }
        if (twin != null) {
            if (twin.description.isBlank()) twin.description = s.description
            if (twin.aiDescription.isBlank()) twin.aiDescription = s.aiDescription
            if (twin.claudeDescription.isBlank()) twin.claudeDescription = s.claudeDescription
            if (twin.openaiDescription.isBlank()) twin.openaiDescription = s.openaiDescription
            twin.labels = Labels.merge(twin.labels, s.labels)
            twin.uses = maxOf(twin.uses, s.uses); twin.lastUsed = maxOf(twin.lastUsed, s.lastUsed)
            list.removeAt(i)
            save(ctx)
            return CopyResult.MERGED
        }
        val safeExt = if (ext == "png") "png" else "webp"
        val file = "${s.id}.$safeExt"
        File(dir(ctx), file).writeBytes(bytes)
        list[i] = s.copy(file = file, animated = animated, hash = hash, source = "", name = sourceName(s.source))
        save(ctx)
        return CopyResult.COPIED
    }

    /**
     * Stores Gemini's text for a sticker. With [fillEmpty], a sticker that has no description yet
     * gets it as its description too, so it can be found; an existing description is never touched.
     */
    @Synchronized
    fun setAiDescription(
        ctx: Context, id: String, text: String, fillEmpty: Boolean = true,
        provider: Describer.Provider = Describer.Provider.GEMINI,
    ) {
        val s = load(ctx).firstOrNull { it.id == id } ?: return
        val t = text.trim()
        when (provider) {
            Describer.Provider.GEMINI -> s.aiDescription = t
            Describer.Provider.CLAUDE -> s.claudeDescription = t
            Describer.Provider.OPENAI -> s.openaiDescription = t
        }
        if (fillEmpty && s.description.isBlank()) s.description = t
        save(ctx)
    }

    /** Links stickers in WhatsApp's folder without copying them. Returns how many were new. */
    @Synchronized
    fun addLinked(ctx: Context, sources: List<String>): Int {
        val list = load(ctx)
        val have = list.mapNotNullTo(HashSet()) { it.source.ifEmpty { null } }
        val copied = list.mapNotNullTo(HashSet()) { it.name.ifEmpty { null } }
        val known = readyDescriptions(ctx)
        var added = 0
        val now = System.currentTimeMillis()
        for (src in sources) {
            if (sourceName(src) in copied || !have.add(src)) continue
            val desc = known[sourceName(src)].orEmpty()
            list.add(Sticker(UUID.randomUUID().toString(), "", desc, false, now + added, 0, 0L, "", src))
            added++
        }
        if (added > 0) save(ctx)
        return added
    }

    /** WhatsApp file name of a linked sticker, e.g. STK-20250511-WA0040.webp. */
    fun sourceName(source: String): String =
        (Uri.parse(source).lastPathSegment ?: source).substringAfterLast('/')

    /**
     * files/descriptions.json: {"STK-….webp": "Hebrew words · English words"}, written on a
     * computer. Fills in linked stickers that still have no description; never overwrites one.
     */
    @Synchronized
    fun applyReadyDescriptions(ctx: Context): Int {
        val known = readyDescriptions(ctx)
        if (known.isEmpty()) return 0
        var n = 0
        for (s in load(ctx)) {
            if (s.linked && s.description.isBlank()) {
                known[sourceName(s.source)]?.let { s.description = it; n++ }
            }
        }
        if (n > 0) save(ctx)
        return n
    }

    private fun readyDescriptions(ctx: Context): Map<String, String> {
        val f = File(ctx.filesDir, "descriptions.json")
        if (!f.isFile) return emptyMap()
        return try {
            val o = JSONObject(f.readText())
            o.keys().asSequence().associateWith { o.getString(it) }
        } catch (e: Exception) {
            emptyMap()
        }
    }

    /** A WhatsApp file name from a backup, kept only if it is a plain sticker file name. */
    private fun safeBackupName(n: String) = n.takeIf { Backup.safeName.matches(it) }.orEmpty()

    /** The name a sticker goes by in description files: WhatsApp's file name, or our own file name. */
    fun descriptionKey(s: Sticker): String = if (s.linked) sourceName(s.source) else s.name.ifEmpty { s.file }

    /**
     * Applies {name: description} from a file (see [descriptionKey]). With [replace], existing
     * descriptions are overwritten too; otherwise only empty ones are filled. Returns how many changed.
     */
    @Synchronized
    fun applyDescriptions(ctx: Context, known: Map<String, String>, replace: Boolean): Int {
        var n = 0
        for (s in load(ctx)) {
            val d = known[descriptionKey(s)]?.trim() ?: continue
            if (d.isEmpty() || d == s.description) continue
            if (replace || s.description.isBlank()) { s.description = d; n++ }
        }
        if (n > 0) save(ctx)
        return n
    }

    /** A sticker read from a backup: its saved fields, plus the image bytes for a copied one. */
    class Restored(val sticker: Sticker, val bytes: ByteArray?, val sourceName: String)

    class RestoreResult(val added: Int, val merged: Int, val missing: Int)

    /**
     * Merges a backup into the library. Copied stickers are written back (same image twice is
     * merged by hash). Linked stickers re-link by WhatsApp file name through [findSource]; those
     * no longer in WhatsApp's folder are counted as missing. Existing descriptions are kept;
     * empty ones are filled from the backup.
     */
    @Synchronized
    fun restore(ctx: Context, items: List<Restored>, findSource: (String) -> String?): RestoreResult {
        val list = load(ctx)
        var added = 0; var merged = 0; var missing = 0
        for (r in items) {
            val b = r.sticker
            val existing = if (r.bytes != null) {
                val h = sha1(r.bytes)
                list.firstOrNull { it.hash == h }
            } else {
                list.firstOrNull { (it.linked && sourceName(it.source) == r.sourceName) || (it.name.isNotEmpty() && it.name == r.sourceName) }
            }
            if (existing != null) {
                if (existing.description.isBlank() && b.description.isNotBlank()) existing.description = b.description
                if (existing.aiDescription.isBlank() && b.aiDescription.isNotBlank()) existing.aiDescription = b.aiDescription
                if (existing.claudeDescription.isBlank() && b.claudeDescription.isNotBlank()) existing.claudeDescription = b.claudeDescription
                if (existing.openaiDescription.isBlank() && b.openaiDescription.isNotBlank()) existing.openaiDescription = b.openaiDescription
                existing.labels = Labels.merge(existing.labels, b.labels)
                existing.uses = maxOf(existing.uses, b.uses)
                existing.lastUsed = maxOf(existing.lastUsed, b.lastUsed)
                merged++
                continue
            }
            if (r.bytes != null) {
                val id = UUID.randomUUID().toString()
                val ext = b.file.substringAfterLast('.', "webp").takeIf { it == "webp" || it == "png" } ?: "webp"
                val file = "$id.$ext"
                File(dir(ctx), file).writeBytes(r.bytes)
                list.add(b.copy(id = id, file = file, hash = sha1(r.bytes), source = "", name = safeBackupName(b.name)))
                added++
            } else {
                val src = findSource(r.sourceName)
                if (src == null) { missing++; continue }
                list.add(b.copy(id = UUID.randomUUID().toString(), file = "", source = src, name = safeBackupName(b.name)))
                added++
            }
        }
        if (added + merged > 0) save(ctx)
        return RestoreResult(added, merged, missing)
    }

    /** The index as JSON, the same format as stickers.json. */
    @Synchronized
    fun indexJson(ctx: Context): JSONObject = toJson(load(ctx))

    fun fromJson(o: JSONObject): Sticker = Sticker(
        id = o.getString("id"),
        file = o.optString("file"),
        description = o.optString("description"),
        animated = o.optBoolean("animated"),
        added = o.optLong("added"),
        uses = o.optInt("uses"),
        lastUsed = o.optLong("lastUsed"),
        hash = o.optString("hash"),
        source = o.optString("source"),
        name = o.optString("name"),
        aiDescription = o.optString("aiDescription"),
        claudeDescription = o.optString("claudeDescription"),
        openaiDescription = o.optString("openaiDescription"),
        labels = o.optJSONArray("labels")?.let { a -> Labels.merge(emptyList(), (0 until a.length()).map { a.optString(it) }) }.orEmpty(),
    )

    @Synchronized
    fun all(ctx: Context): List<Sticker> = load(ctx).toList()

    @Synchronized
    fun get(ctx: Context, id: String): Sticker? = load(ctx).firstOrNull { it.id == id }

    /**
     * Every word of the query must appear somewhere in the descriptions or names (any order,
     * partial words match). Whole words come before parts of words, then most-used, then newest. An empty
     * query lists recently used.
     */
    @Synchronized
    fun search(ctx: Context, query: String): List<Sticker> {
        val words = SearchText.words(query)
        val list = load(ctx)
        if (words.isEmpty()) {
            return list.sortedWith(compareByDescending<Sticker> { it.lastUsed }.thenByDescending { it.added })
        }
        return list
            .mapNotNull { s -> SearchText.score(s.description + " " + s.aiDescription + " " + s.claudeDescription + " " + s.openaiDescription + " " + s.labels.joinToString(" "), words)?.let { s to it } }
            .sortedWith(compareByDescending<Pair<Sticker, Int>> { it.second }.thenByDescending { it.first.uses }.thenByDescending { it.first.added })
            .map { it.first }
    }

    fun normalize(s: String): String = SearchText.normalize(s)

    /** Adds an already-converted sticker. Returns null if the same image is in the library. */
    @Synchronized
    fun add(ctx: Context, bytes: ByteArray, animated: Boolean, ext: String, description: String = ""): Sticker? {
        val hash = sha1(bytes)
        val list = load(ctx)
        if (list.any { it.hash == hash }) return null
        val id = UUID.randomUUID().toString()
        val file = "$id.$ext"
        File(dir(ctx), file).writeBytes(bytes)
        val s = Sticker(id, file, description, animated, System.currentTimeMillis(), 0, 0L, hash)
        list.add(s)
        save(ctx)
        return s
    }

    @Synchronized
    fun setDescription(ctx: Context, id: String, description: String) {
        load(ctx).firstOrNull { it.id == id }?.let { it.description = description.trim(); save(ctx) }
    }

    /** Replaces one sticker's names with the ones in [text], separated by commas. */
    @Synchronized
    fun setLabels(ctx: Context, id: String, text: String) {
        val s = load(ctx).firstOrNull { it.id == id } ?: return
        val new = Labels.parse(text)
        if (new != s.labels) { s.labels = new; save(ctx) }
    }

    /** Adds [names] to every sticker in [ids], keeping the names they have. Returns how many stickers changed. */
    fun addLabels(ctx: Context, ids: Set<String>, names: List<String>): Int = changeLabels(ctx, ids) { Labels.merge(it, names) }

    /** Takes [name] off every sticker in [ids]. Returns how many stickers changed. */
    fun removeLabel(ctx: Context, ids: Set<String>, name: String): Int =
        changeLabels(ctx, ids) { old -> old.filterNot { Labels.same(it, name) } }

    @Synchronized
    private fun changeLabels(ctx: Context, ids: Set<String>, change: (List<String>) -> List<String>): Int {
        var n = 0
        for (s in load(ctx)) {
            if (s.id !in ids) continue
            val new = change(s.labels)
            if (new != s.labels) { s.labels = new; n++ }
        }
        if (n > 0) save(ctx)
        return n
    }

    /**
     * Empties the library: deletes the app's own sticker files and forgets every link.
     * WhatsApp's files are never touched. With [forgetReady], also deletes the computer's
     * descriptions file, so stickers added again start without descriptions. Returns how many
     * stickers were removed.
     */
    @Synchronized
    fun clear(ctx: Context, forgetReady: Boolean): Int {
        val list = load(ctx)
        val n = list.size
        dir(ctx).listFiles()?.forEach { it.delete() }
        list.clear()
        save(ctx)
        if (forgetReady) File(ctx.filesDir, "descriptions.json").delete()
        return n
    }

    /** Whether the computer's descriptions file (filled in when stickers are added) is present. */
    fun hasReadyDescriptions(ctx: Context): Boolean = File(ctx.filesDir, "descriptions.json").isFile

    @Synchronized
    fun delete(ctx: Context, id: String) {
        val list = load(ctx)
        val s = list.firstOrNull { it.id == id } ?: return
        list.remove(s)
        // A linked sticker is WhatsApp's file: only forget it, never delete it.
        if (!s.linked) File(dir(ctx), s.file).delete()
        save(ctx)
    }

    @Synchronized
    fun markUsed(ctx: Context, id: String) {
        load(ctx).firstOrNull { it.id == id }?.let {
            it.uses++
            it.lastUsed = System.currentTimeMillis()
            save(ctx)
        }
    }

    private fun load(ctx: Context): MutableList<Sticker> {
        cache?.let { return it }
        val list = mutableListOf<Sticker>()
        val f = indexFile(ctx)
        if (f.exists()) {
            try {
                val arr = JSONObject(f.readText()).getJSONArray("stickers")
                for (i in 0 until arr.length()) {
                    list.add(fromJson(arr.getJSONObject(i)))
                }
            } catch (e: Exception) {
                // Keep the unreadable index aside instead of overwriting it on the next save.
                f.renameTo(File(f.parentFile, "stickers.broken-${System.currentTimeMillis()}.json"))
            }
        }
        cache = list
        return list
    }

    private fun toJson(list: List<Sticker>): JSONObject {
        val arr = JSONArray()
        for (s in list) {
            val o = JSONObject()
                .put("id", s.id)
                .put("file", s.file)
                .put("description", s.description)
                .put("animated", s.animated)
                .put("added", s.added)
                .put("uses", s.uses)
                .put("lastUsed", s.lastUsed)
                .put("hash", s.hash)
                .put("source", s.source)
                .put("name", s.name)
                .put("aiDescription", s.aiDescription)
                .put("claudeDescription", s.claudeDescription)
                .put("openaiDescription", s.openaiDescription)
            if (s.labels.isNotEmpty()) o.put("labels", JSONArray(s.labels))
            if (s.linked) o.put("sourceName", sourceName(s.source))
            arr.put(o)
        }
        return JSONObject().put("version", 1).put("stickers", arr)
    }

    private fun save(ctx: Context) {
        val f = indexFile(ctx)
        val tmp = File(f.parentFile, "stickers.json.tmp")
        tmp.writeText(toJson(load(ctx)).toString(1))
        if (!tmp.renameTo(f)) throw IllegalStateException("Could not save sticker index")
    }

    fun sha1(b: ByteArray): String =
        MessageDigest.getInstance("SHA-1").digest(b).joinToString("") { "%02x".format(it) }
}
