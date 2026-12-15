package com.stickersearch

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * WhatsApp's "WhatsApp Stickers" folder, read through a folder permission the user grants once.
 *
 * WhatsApp's own favourites list is private to WhatsApp, so two file signals stand in for it:
 * WhatsApp updates a sticker file's date when the sticker is used, and the arrival date is in
 * the file name (STK-yyyyMMdd-…). "New" means changed since the last sync and not yet linked.
 */
object WhatsAppFolder {
    const val INITIAL =
        "content://com.android.externalstorage.documents/document/" +
            "primary%3AAndroid%2Fmedia%2Fcom.whatsapp%2FWhatsApp%2FMedia%2FWhatsApp%20Stickers"
    private const val KEY_TREE = "wa_sticker_tree"
    private const val KEY_LAST_SYNC = "wa_last_sync"

    class Entry(val uri: Uri, val name: String, val modified: Long, val reused: Boolean) {
        val key: String get() = uri.toString()
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(StickerKeyboardService.PREFS, Context.MODE_PRIVATE)

    /** The granted folder, or null if none was chosen or the permission is gone. */
    fun tree(ctx: Context): Uri? {
        val t = prefs(ctx).getString(KEY_TREE, null)?.let { Uri.parse(it) } ?: return null
        return t.takeIf { ctx.contentResolver.persistedUriPermissions.any { p -> p.uri == t && p.isReadPermission } }
    }

    fun saveTree(ctx: Context, tree: Uri) {
        ctx.contentResolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        // Keep only this folder's access: release folders picked before.
        for (p in ctx.contentResolver.persistedUriPermissions) {
            if (p.uri != tree) runCatching { ctx.contentResolver.releasePersistableUriPermission(p.uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        }
        prefs(ctx).edit().putString(KEY_TREE, tree.toString()).apply()
    }

    /** Every sticker file in the folder, most recently used first. Blocking. */
    fun list(ctx: Context, tree: Uri): List<Entry> {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val out = ArrayList<Entry>()
        ctx.contentResolver.query(
            children,
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            ),
            null, null, null,
        )?.use { c ->
            while (c.moveToNext()) {
                val name = c.getString(1) ?: continue
                val mime = c.getString(2) ?: ""
                if (mime == DocumentsContract.Document.MIME_TYPE_DIR) continue
                if (!name.endsWith(".webp", true) && !mime.startsWith("image/")) continue
                val modified = c.getLong(3)
                out.add(Entry(DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0)), name, modified, isReused(name, modified)))
            }
        }
        out.sortByDescending { it.modified }
        return out
    }

    private val stk = Regex("^STK-(\\d{8})-")
    private const val DAY = 24L * 60 * 60 * 1000

    /** The day WhatsApp received the sticker, from its file name (STK-yyyyMMdd-…), or null. */
    fun arrivedAt(name: String): Long? {
        val d = stk.find(name)?.groupValues?.get(1) ?: return null
        return runCatching {
            SimpleDateFormat("yyyyMMdd", Locale.ROOT).apply { isLenient = false }.parse(d)?.time
        }.getOrNull()
    }

    /** Used again: WhatsApp touched the file at least 2 days after it arrived. */
    fun isReused(name: String, modified: Long): Boolean {
        val arrived = arrivedAt(name) ?: return false
        return modified - arrived >= 2 * DAY
    }

    /** When the last sync happened; before the first one, when the library was last added to. */
    fun lastSync(ctx: Context): Long {
        val t = prefs(ctx).getLong(KEY_LAST_SYNC, -1)
        if (t >= 0) return t
        return StickerStore.all(ctx).filter { it.linked }.maxOfOrNull { it.added } ?: 0L
    }

    fun markSynced(ctx: Context) = prefs(ctx).edit().putLong(KEY_LAST_SYNC, System.currentTimeMillis()).apply()

    /** Stickers changed in WhatsApp since the last sync that aren't in the library yet. */
    fun newSince(ctx: Context, entries: List<Entry>, linked: Set<String> = StickerStore.haveKeys(ctx, entries)): List<Entry> {
        val since = lastSync(ctx)
        return entries.filter { it.modified > since && it.key !in linked }
    }
}
