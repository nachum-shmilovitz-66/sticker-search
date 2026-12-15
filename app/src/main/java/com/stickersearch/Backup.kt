package com.stickersearch

import android.content.Context
import android.net.Uri
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Library files the user saves or opens through Android's file picker:
 *
 *  - Backup (.zip): stickers.json (the index) + stickers/<file> for copied stickers. Linked
 *    stickers are stored by WhatsApp file name and re-linked on restore.
 *  - Stickers without a description (.zip): their images, named the way description files
 *    name them, plus descriptions.json with empty values, to describe on a computer.
 *  - Descriptions (.json): {"STK-….webp": "Hebrew words · English words"}.
 */
object Backup {
    private const val INDEX = "stickers.json"
    private const val MAX_ENTRY = 16L * 1024 * 1024
    /** Sticker bytes kept in memory during a restore, after conversion (stickers are 100 KB to 1 MB). */
    private const val MAX_TOTAL = 128L * 1024 * 1024
    /** Everything decompressed during a restore, skipped entries included: stops zip bombs. */
    private const val MAX_INFLATED = 512L * 1024 * 1024
    private const val MAX_ENTRIES = 5_000
    internal val safeName = Regex("^[A-Za-z0-9_-]+\\.(webp|png)$")

    fun write(ctx: Context, out: OutputStream): Int {
        val all = StickerStore.all(ctx)
        ZipOutputStream(out.buffered()).use { zip ->
            zip.putNextEntry(ZipEntry(INDEX))
            zip.write(StickerStore.indexJson(ctx).toString(1).toByteArray())
            zip.closeEntry()
            for (s in all.filter { !it.linked }) {
                val f = File(StickerStore.dir(ctx), s.file)
                if (!f.isFile) continue
                zip.putNextEntry(ZipEntry("stickers/${s.file}"))
                f.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
        return all.size
    }

    fun restore(ctx: Context, input: InputStream): StickerStore.RestoreResult {
        var index: JSONObject? = null
        // Each sticker is checked and converted as soon as it is read, so only small, valid
        // sticker bytes are kept in memory.
        val files = HashMap<String, Images.Converted>()
        var total = 0L; var count = 0
        var inflated = 0L
        ZipInputStream(input.buffered()).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                if (e.isDirectory) continue
                if (++count > MAX_ENTRIES) throw IllegalArgumentException("Too many files in backup")
                // Only the index and stickers/<safe name>; anything else is skipped.
                val name = e.name.removePrefix("stickers/")
                val wanted = e.name == INDEX || (e.name.startsWith("stickers/") && safeName.matches(name))
                val bytes = if (wanted) readLimited(zip, MAX_ENTRY) else null
                if (bytes != null) inflated += bytes.size
                // Count what is left of the entry too (skipped or too big), instead of letting
                // ZipInputStream decompress it unseen.
                inflated += drain(zip, MAX_INFLATED - inflated)
                if (inflated > MAX_INFLATED) throw IllegalArgumentException("Backup too big")
                bytes ?: continue
                if (e.name == INDEX) { index = JSONObject(String(bytes)); continue }
                val c = runCatching { Images.toSticker(bytes) }.getOrNull() ?: continue // includes OutOfMemoryError
                total += c.bytes.size
                if (total > MAX_TOTAL) throw IllegalArgumentException("Backup too big")
                files[name] = c
            }
        }
        val arr = index?.optJSONArray("stickers") ?: throw IllegalArgumentException("Not a Sticker Search backup")
        val items = (0 until arr.length()).mapNotNull { i ->
            val o = arr.getJSONObject(i)
            val s = StickerStore.fromJson(o)
            if (s.linked) {
                StickerStore.Restored(s, null, o.optString("sourceName").ifEmpty { StickerStore.sourceName(s.source) })
            } else {
                // Re-checked like any imported image (above): a backup file can't smuggle in a non-sticker.
                files[s.file]?.let { c ->
                    StickerStore.Restored(s.copy(animated = c.animated, file = "x.${c.ext}"), c.bytes, "")
                }
            }
        }
        // Linked stickers re-link to the file of the same name in WhatsApp's folder, if it is there.
        val byName: Map<String, String> by lazy {
            WhatsAppFolder.tree(ctx)?.let { t ->
                runCatching { WhatsAppFolder.list(ctx, t) }.getOrNull()?.associate { it.name to it.key }
            }.orEmpty()
        }
        return StickerStore.restore(ctx, items) { name -> byName[name] }
    }

    /** Images of stickers that have no description, plus a descriptions.json to fill in. */
    fun writeUndescribed(ctx: Context, out: OutputStream): Int {
        val todo = StickerStore.all(ctx).filter { it.description.isBlank() }
        val names = JSONObject()
        val used = HashSet<String>()
        ZipOutputStream(out.buffered()).use { zip ->
            for (s in todo) {
                // A plain file name only, once each: never a path that could escape when unzipped.
                val key = StickerStore.descriptionKey(s).substringAfterLast('/')
                if (!safeName.matches(key) || !used.add(key)) continue
                val input = try {
                    if (s.linked) ctx.contentResolver.openInputStream(Uri.parse(s.source))
                    else File(StickerStore.dir(ctx), s.file).inputStream()
                } catch (e: Exception) { null } ?: continue
                zip.putNextEntry(ZipEntry(key))
                input.use { it.copyTo(zip) }
                zip.closeEntry()
                names.put(key, "")
            }
            zip.putNextEntry(ZipEntry("descriptions.json"))
            zip.write(names.toString(1).toByteArray())
            zip.closeEntry()
        }
        return names.length()
    }

    /** {name: description} for every described sticker; with [by], that AI's texts instead. */
    fun writeDescriptions(ctx: Context, out: OutputStream, by: Describer.Provider? = null): Int {
        val o = JSONObject()
        for (s in StickerStore.all(ctx)) {
            val d = if (by == null) s.description else s.textBy(by)
            if (d.isNotBlank()) o.put(StickerStore.descriptionKey(s), d)
        }
        out.bufferedWriter().use { it.write(o.toString(1)) }
        return o.length()
    }

    fun readDescriptions(input: InputStream): Map<String, String> {
        val bytes = readLimited(input, MAX_ENTRY) ?: throw IllegalArgumentException("File too big")
        val o = JSONObject(String(bytes))
        return o.keys().asSequence().associateWith { o.optString(it) }.filterValues { it.isNotBlank() }
    }

    /** The whole stream, or null if it is longer than [max] bytes (stops reading there). */
    /** Reads and discards the rest of [input], up to [max] + 1 bytes; returns how many were read. */
    private fun drain(input: InputStream, max: Long): Long {
        val buf = ByteArray(64 * 1024)
        var n = 0L
        while (n <= max) {
            val r = input.read(buf)
            if (r < 0) break
            n += r
        }
        return n
    }

    fun readLimited(input: InputStream, max: Long): ByteArray? {
        val buf = java.io.ByteArrayOutputStream()
        val chunk = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = input.read(chunk)
            if (n < 0) break
            total += n
            if (total > max) return null
            buf.write(chunk, 0, n)
        }
        return buf.toByteArray()
    }
}
