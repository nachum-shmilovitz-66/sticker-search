package com.stickersearch.testharness

import android.app.Activity
import android.content.Context
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import android.view.inputmethod.InputContentInfo
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** A chat box that accepts stickers through the Commit Content API, and shows what arrived. */
class ChatActivity : Activity() {
    private lateinit var log: TextView
    private lateinit var image: ImageView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        log = TextView(this).apply { textSize = 14f; setPadding(24, 120, 24, 24); text = "No sticker yet" }
        log.contentDescription = "received"
        image = ImageView(this)
        val input = StickerBox(this) { info, flags -> received(info, flags) }.apply { hint = "Message" }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(log)
            addView(image, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(input, LinearLayout.LayoutParams(-1, -2))
        })
    }

    private fun received(info: InputContentInfo, flags: Int): Boolean {
        if (flags and InputConnection.INPUT_CONTENT_GRANT_READ_URI_PERMISSION != 0) {
            try { info.requestPermission() } catch (e: Exception) { log.text = "permission failed: $e"; return false }
        }
        val uri = info.contentUri
        val size = contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)
            ?.use { if (it.moveToFirst()) it.getLong(0) else -1 } ?: -1
        val mime = info.description.getMimeType(0)
        log.text = "RECEIVED mime=$mime size=$size label=${info.description.label}\n$uri"
        val d = ImageDecoder.decodeDrawable(ImageDecoder.createSource(contentResolver, uri))
        image.setImageDrawable(d)
        (d as? AnimatedImageDrawable)?.start()
        return true
    }
}

private class StickerBox(ctx: Context, val onContent: (InputContentInfo, Int) -> Boolean) : EditText(ctx) {
    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection {
        val ic = super.onCreateInputConnection(outAttrs)
        // The same types WhatsApp's chat box lists.
        outAttrs.contentMimeTypes = arrayOf("image/webp.wasticker", "image/webp", "image/png", "image/gif", "image/jpeg")
        return object : InputConnectionWrapper(ic, false) {
            override fun commitContent(info: InputContentInfo, flags: Int, opts: Bundle?) = onContent(info, flags)
        }
    }
}
