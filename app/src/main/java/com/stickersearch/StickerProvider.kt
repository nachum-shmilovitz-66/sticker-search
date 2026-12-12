package com.stickersearch

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException

/**
 * Read-only provider for sticker files: content://com.stickersearch.stickers/s/<file>.
 * Not exported; the keyboard grants the chat app read access to one URI per sticker sent.
 */
class StickerProvider : ContentProvider() {
    private val safeName = Regex("^[A-Za-z0-9_-]+\\.(webp|png)$")

    override fun onCreate() = true

    private fun file(uri: Uri): File {
        val name = uri.lastPathSegment ?: throw FileNotFoundException(uri.toString())
        if (!safeName.matches(name)) throw FileNotFoundException(uri.toString())
        val f = File(StickerStore.dir(context!!), name)
        if (!f.isFile) throw FileNotFoundException(uri.toString())
        return f
    }

    /** content://…/w/<sticker id>.webp: a sticker linked in WhatsApp's folder. */
    private fun linked(uri: Uri): Sticker? {
        if (uri.pathSegments.firstOrNull() != "w") return null
        val name = uri.lastPathSegment ?: return null
        if (!safeName.matches(name)) throw FileNotFoundException(uri.toString())
        return StickerStore.get(context!!, name.substringBeforeLast('.'))?.takeIf { it.linked }
            ?: throw FileNotFoundException(uri.toString())
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw SecurityException("Read-only")
        linked(uri)?.let { s ->
            return context!!.contentResolver.openFileDescriptor(Uri.parse(s.source), "r")
                ?: throw FileNotFoundException(uri.toString())
        }
        return ParcelFileDescriptor.open(file(uri), ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun getType(uri: Uri): String =
        if (uri.lastPathSegment?.endsWith(".png") == true) "image/png" else "image/webp"

    override fun query(uri: Uri, projection: Array<String>?, selection: String?, selectionArgs: Array<String>?, sortOrder: String?): Cursor {
        val s = linked(uri)
        val f = if (s == null) file(uri) else null
        val cols = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val row = cols.map {
            when (it) {
                OpenableColumns.DISPLAY_NAME -> f?.name ?: uri.lastPathSegment
                OpenableColumns.SIZE -> f?.length() ?: s?.let { sourceSize(it) }
                else -> null
            }
        }
        return MatrixCursor(cols, 1).apply { addRow(row) }
    }

    private fun sourceSize(s: Sticker): Long? = try {
        context!!.contentResolver.query(Uri.parse(s.source), arrayOf(OpenableColumns.SIZE), null, null, null)
            ?.use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null }
    } catch (e: Exception) {
        null
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException()
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<String>?) = 0
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?) = 0
}
