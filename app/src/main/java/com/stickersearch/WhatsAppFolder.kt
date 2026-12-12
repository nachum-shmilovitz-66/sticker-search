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
        prefs(ctx).edit().putString(KEY_TREE, tree.toString()).apply()
    }

    /** Every sticker file in the folder, most recently used first. Blocking. */
    fun list(ctx: Context, tree: Uri): List<Entry> {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val out = ArrayList<Entry>()
        val day = 24L * 60 * 60 * 1000
        val fmt = SimpleDateFormat("yyyyMMdd", Locale.ROOT)
        val stk = Regex("^STK-(\\d{8})-")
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
                val arrived = stk.find(name)?.groupValues?.get(1)?.let { runCatching { fmt.parse(it)?.time }.getOrNull() }
                val reused = arrived != null && modified - arrived >= 2 * day
                out.add(Entry(DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0)), name, modified, reused))
            }
        }
        out.sortByDescending { it.modified }
        return out
    }

    /** When the last sync happened; before the first one, when the library was last added to. */
    fun lastSync(ctx: Context): Long {
        val t = prefs(ctx).getLong(KEY_LAST_SYNC, -1)
        if (t >= 0) return t
        return StickerStore.all(ctx).filter { it.linked }.maxOfOrNull { it.added } ?: 0L
    }

    fun markSynced(ctx: Context) = prefs(ctx).edit().putLong(KEY_LAST_SYNC, System.currentTimeMillis()).apply()

    /** Stickers changed in WhatsApp since the last sync that aren't in the library yet. */
    fun newSince(ctx: Context, entries: List<Entry>, linked: Set<String> = StickerStore.linkedSources(ctx)): List<Entry> {
        val since = lastSync(ctx)
        return entries.filter { it.modified > since && it.key !in linked }
    }
}
