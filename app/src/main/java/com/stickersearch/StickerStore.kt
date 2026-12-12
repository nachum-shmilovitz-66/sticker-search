package com.stickersearch

import android.content.Context
import android.graphics.ImageDecoder
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.Locale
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
) {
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

    /** Links stickers in WhatsApp's folder without copying them. Returns how many were new. */
    @Synchronized
    fun addLinked(ctx: Context, sources: List<String>): Int {
        val list = load(ctx)
        val have = list.mapNotNullTo(HashSet()) { it.source.ifEmpty { null } }
        val known = readyDescriptions(ctx)
        var added = 0
        val now = System.currentTimeMillis()
        for (src in sources) {
            if (!have.add(src)) continue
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

    @Synchronized
    fun all(ctx: Context): List<Sticker> = load(ctx).toList()

    @Synchronized
    fun get(ctx: Context, id: String): Sticker? = load(ctx).firstOrNull { it.id == id }

    /**
     * Every word of the query must appear somewhere in the description (any order, partial
     * words match). Most-used first, then newest. An empty query lists recently used.
     */
    @Synchronized
    fun search(ctx: Context, query: String): List<Sticker> {
        val words = normalize(query).split(' ').filter { it.isNotEmpty() }
        val list = load(ctx)
        if (words.isEmpty()) {
            return list.sortedWith(compareByDescending<Sticker> { it.lastUsed }.thenByDescending { it.added })
        }
        return list
            .filter { s -> val d = normalize(s.description); words.all { d.contains(it) } }
            .sortedWith(compareByDescending<Sticker> { it.uses }.thenByDescending { it.added })
    }

    /** Lower-case, and fold Hebrew final letters so "חתולים" matches a search for "חתולימ". */
    fun normalize(s: String): String {
        val sb = StringBuilder(s.length)
        for (c in s.lowercase(Locale.ROOT)) {
            when (c) {
                // Dropped, so צה"ל matches צהל and don't matches dont (the keyboard has no quotes).
                '"', '\'', '׳', '״', '`', '’' -> {}
                'ך' -> sb.append('כ'); 'ם' -> sb.append('מ'); 'ן' -> sb.append('נ')
                'ף' -> sb.append('פ'); 'ץ' -> sb.append('צ')
                ',', '.', ';', ':', '#', '·', '?', '!', '(', ')', '-', '…', '\n', '\t' -> sb.append(' ')
                else -> sb.append(c)
            }
        }
        return sb.toString()
    }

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
                    val o = arr.getJSONObject(i)
                    list.add(
                        Sticker(
                            id = o.getString("id"),
                            file = o.getString("file"),
                            description = o.optString("description"),
                            animated = o.optBoolean("animated"),
                            added = o.optLong("added"),
                            uses = o.optInt("uses"),
                            lastUsed = o.optLong("lastUsed"),
                            hash = o.optString("hash"),
                            source = o.optString("source"),
                        )
                    )
                }
            } catch (e: Exception) {
                // Keep the unreadable index aside instead of overwriting it on the next save.
                f.renameTo(File(f.parentFile, "stickers.broken-${System.currentTimeMillis()}.json"))
            }
        }
        cache = list
        return list
    }

    private fun save(ctx: Context) {
        val arr = JSONArray()
        for (s in load(ctx)) {
            arr.put(
                JSONObject()
                    .put("id", s.id)
                    .put("file", s.file)
                    .put("description", s.description)
                    .put("animated", s.animated)
                    .put("added", s.added)
                    .put("uses", s.uses)
                    .put("lastUsed", s.lastUsed)
                    .put("hash", s.hash)
                    .put("source", s.source)
            )
        }
        val f = indexFile(ctx)
        val tmp = File(f.parentFile, "stickers.json.tmp")
        tmp.writeText(JSONObject().put("version", 1).put("stickers", arr).toString(1))
        if (!tmp.renameTo(f)) throw IllegalStateException("Could not save sticker index")
    }

    private fun sha1(b: ByteArray): String =
        MessageDigest.getInstance("SHA-1").digest(b).joinToString("") { "%02x".format(it) }
}
