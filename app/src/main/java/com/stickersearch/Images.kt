package com.stickersearch

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Converting imported images to WhatsApp's sticker format, and loading thumbnails. */
object Images {
    private const val SIZE = 512
    private const val MAX_STATIC_BYTES = 100_000
    private const val MAX_ANIMATED_BYTES = 1024 * 1024

    class Converted(val bytes: ByteArray, val animated: Boolean, val ext: String)

    /** Animated WebP: RIFF....WEBPVP8X with the animation flag set. */
    fun isAnimatedWebp(b: ByteArray): Boolean =
        b.size >= 30 &&
            String(b, 0, 4, Charsets.US_ASCII) == "RIFF" &&
            String(b, 8, 4, Charsets.US_ASCII) == "WEBP" &&
            String(b, 12, 4, Charsets.US_ASCII) == "VP8X" &&
            (b[20].toInt() and 0x02) != 0

    private fun isWebp(b: ByteArray) =
        b.size > 12 && String(b, 0, 4, Charsets.US_ASCII) == "RIFF" && String(b, 8, 4, Charsets.US_ASCII) == "WEBP"

    /**
     * Makes a WhatsApp-style sticker: 512x512 WebP, transparent padding, under 100 KB.
     * Animated WebP is kept as-is (re-encoding would drop the animation). A static WebP that
     * already fits is kept byte-for-byte. Anything else is decoded, fitted and re-encoded.
     */
    fun toSticker(src: ByteArray): Converted? {
        if (isAnimatedWebp(src)) {
            // Kept byte for byte, so check it is a sticker-sized animation (WhatsApp: 512x512, ≤ 500 KB).
            val w = 1 + ((src[24].toInt() and 0xFF) or ((src[25].toInt() and 0xFF) shl 8) or ((src[26].toInt() and 0xFF) shl 16))
            val h = 1 + ((src[27].toInt() and 0xFF) or ((src[28].toInt() and 0xFF) shl 8) or ((src[29].toInt() and 0xFF) shl 16))
            return if (w <= SIZE && h <= SIZE && src.size <= MAX_ANIMATED_BYTES) Converted(src, true, "webp") else null
        }
        if (isWebp(src) && src.size <= MAX_STATIC_BYTES) {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(src, 0, src.size, o)
            if (o.outWidth == SIZE && o.outHeight == SIZE) return Converted(src, false, "webp")
        }
        val bmp = try {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(src))) { d, info, _ ->
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val s = info.size
                val scale = min(SIZE.toFloat() / s.width, SIZE.toFloat() / s.height)
                d.setTargetSize(max(1, (s.width * scale).roundToInt()), max(1, (s.height * scale).roundToInt()))
            }
        } catch (e: Exception) {
            return null
        }
        val out = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(bmp, (SIZE - bmp.width) / 2f, (SIZE - bmp.height) / 2f, null)
        bmp.recycle()
        var quality = 90
        var data: ByteArray
        do {
            data = encodeWebp(out, quality)
            quality -= 10
        } while (data.size > MAX_STATIC_BYTES && quality >= 20)
        out.recycle()
        return Converted(data, false, "webp")
    }

    @Suppress("DEPRECATION")
    private fun encodeWebp(b: Bitmap, quality: Int): ByteArray {
        val fmt = if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP
        val os = java.io.ByteArrayOutputStream()
        b.compress(fmt, quality, os)
        return os.toByteArray()
    }

    // ---- thumbnails ----

    private val cache = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }
    private val exec = Executors.newFixedThreadPool(2)
    private val main = Handler(Looper.getMainLooper())

    fun loadThumb(ctx: Context, s: Sticker, px: Int, iv: ImageView) {
        val app = ctx.applicationContext
        loadThumb(s.source.ifEmpty { s.file }, px, iv) { StickerStore.imageSource(app, s) }
    }

    fun loadThumb(ctx: Context, uri: Uri, px: Int, iv: ImageView) {
        val cr = ctx.applicationContext.contentResolver
        loadThumb(uri.toString(), px, iv) { ImageDecoder.createSource(cr, uri) }
    }

    /** Shows the image's first frame in [iv], decoded off the main thread and cached by [id]. */
    private fun loadThumb(id: String, px: Int, iv: ImageView, source: () -> ImageDecoder.Source) {
        val key = "$id@$px"
        iv.tag = id
        cache.get(key)?.let { iv.setImageBitmap(it); return }
        iv.setImageDrawable(null)
        exec.execute {
            if (iv.tag != id) return@execute // scrolled past before its turn came
            val b = decode(source(), px)
            if (b != null) cache.put(key, b)
            main.post { if (iv.tag == id) iv.setImageBitmap(b) }
        }
    }

    fun cached(id: String, px: Int): Bitmap? = cache.get("$id@$px")

    /** Blocking: decode (or reuse) a thumbnail. Call off the main thread. */
    fun thumb(id: String, px: Int, source: () -> ImageDecoder.Source): Bitmap? {
        val key = "$id@$px"
        cache.get(key)?.let { return it }
        return decode(source(), px)?.also { cache.put(key, it) }
    }

    fun decode(src: ImageDecoder.Source, px: Int): Bitmap? = try {
        ImageDecoder.decodeBitmap(src) { d, info, _ ->
            val s = info.size
            val scale = min(px.toFloat() / s.width, px.toFloat() / s.height).coerceAtMost(1f)
            d.setTargetSize(max(1, (s.width * scale).toInt()), max(1, (s.height * scale).toInt()))
        }
    } catch (e: Exception) {
        null
    }

    fun evictAll() = cache.evictAll()

    fun evict(file: String) {
        cache.snapshot().keys.filter { it.startsWith("$file@") }.forEach { cache.remove(it) }
    }
}
