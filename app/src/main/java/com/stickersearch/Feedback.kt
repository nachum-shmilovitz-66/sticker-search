package com.stickersearch

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.util.Base64
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Send Feedback: packs the message (and an optional screenshot) into a zip and posts it to the shared
 * feedback service (a Google Apps Script web app that emails it to the feedback inbox). If that fails,
 * the zip goes out through the user's mail app instead. Spec: RDPilot docs/handover/feedback-and-logs.md.
 */
object Feedback {
    const val APP = "Sticker Search"
    const val TO = "shmilovitz.feedback@gmail.com"
    /** Empty turns direct sending off; then every report goes through the mail app. */
    const val SERVICE_URL = "https://script.google.com/macros/s/AKfycbzwa921ah2KDFvdBzhQYT87iOHxBTOag78MmsEsSZISlR6ZHw11bbXC8QJNmLArL_TegQ/exec"
    /** Not a secret: it ships in every app and only turns away random posts to the public URL. */
    private const val SERVICE_KEY = "shmilovitz-feedback-v1"
    private const val TIMEOUT_MS = 60_000
    private const val MESSAGE_IN_BODY = 1500
    /** The service refuses zips over 20 MB. */
    const val MAX_ZIP = 20L * 1024 * 1024
    /** Google answers the POST with a redirect to this host, where the reply is read. */
    private val redirectHosts = setOf("script.googleusercontent.com", "script.google.com")

    val CATEGORIES = listOf("Problem", "Idea", "Question")

    /** [contact] is the optional "Your name or email", already cleaned with [oneLine]; empty when not given. */
    class Report(val zipName: String, val zip: File, val subject: String, val body: String, val contact: String = "")

    /** One line (control characters become spaces), trimmed, at most [max] characters. */
    fun oneLine(s: String?, max: Int = 100): String =
        (s ?: "").map { if (it.isISOControl()) ' ' else it }.joinToString("").trim().take(max).trim()

    /** The phone's name as Android shows it, else its maker and model. */
    fun machineName(ctx: Context): String {
        val named = runCatching { android.provider.Settings.Global.getString(ctx.contentResolver, android.provider.Settings.Global.DEVICE_NAME) }.getOrNull()
        return oneLine(named?.takeIf { it.isNotBlank() } ?: "${Build.MANUFACTURER} ${Build.MODEL}")
    }

    // The sender's optional name or email: kept with the other settings (SharedPreferences, which
    // upgrades keep), saved when feedback is sent, filled in next time; an empty field forgets it.
    private const val CONTACT_KEY = "feedback_contact"
    private fun prefs(ctx: Context) = ctx.getSharedPreferences(StickerKeyboardService.PREFS, Context.MODE_PRIVATE)
    fun savedContact(ctx: Context): String = prefs(ctx).getString(CONTACT_KEY, "").orEmpty()
    fun saveContact(ctx: Context, contact: String) {
        val c = oneLine(contact)
        prefs(ctx).edit().apply { if (c.isEmpty()) remove(CONTACT_KEY) else putString(CONTACT_KEY, c) }.apply()
    }

    class SendException(message: String) : IOException(message)

    // ---- text shown while sending ----

    /** "820 KB" under 1 MB, "1.2 MB" above it. */
    fun sizeText(bytes: Long): String =
        if (bytes < 1024L * 1024) "${maxOf(1L, (bytes + 512) / 1024)} KB"
        else String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024))

    fun stepText(step: Int, of: Int, text: String) = "Step $step of $of: $text"
    const val PACKING = "Packing your report…"
    fun uploadingText(bytes: Long) = "Uploading ${sizeText(bytes)} to the feedback inbox…"
    fun elapsedText(seconds: Long, uploading: Boolean) =
        if (uploading) "$seconds s so far. On a slow connection this can take up to a minute." else "$seconds s"
    const val SENT = "✓ Sent. Thank you."
    const val SENT_DETAIL = "It's in the feedback inbox. This closes by itself."

    // ---- the report ----

    fun subject(version: String) = "$APP feedback ($version, Android)"

    fun info(ctx: Context, version: String, category: String): String {
        val all = StickerStore.all(ctx)
        return listOf(
            "Application: $APP $version (Android)",
            "Machine: ${machineName(ctx)}",
            "Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}), ${Build.MANUFACTURER} ${Build.MODEL} (${Build.SUPPORTED_ABIS.firstOrNull() ?: "?"})",
            "Stickers: ${all.size} (${all.count { it.description.isNotBlank() }} described), AI: ${Describer.provider(ctx).label}",
            "Category: $category",
        ).joinToString("\n")
    }

    fun body(message: String, zipName: String, info: String): String {
        val m = message.trim()
        val shown = if (m.length > MESSAGE_IN_BODY) m.take(MESSAGE_IN_BODY) + "… (the whole message is in the attached zip)" else m
        return "$shown\n\nAttached: $zipName\n\n—\n$info"
    }

    /** Sticker-Search-feedback-20261215-113433.zip, then -2, -3 when that name is taken. */
    fun zipName(now: Date, taken: (String) -> Boolean): String {
        val base = "Sticker-Search-feedback-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(now)
        if (!taken("$base.zip")) return "$base.zip"
        var n = 2
        while (taken("$base-$n.zip")) n++
        return "$base-$n.zip"
    }

    private fun folder(ctx: Context) = File(ctx.cacheDir, "feedback").apply { mkdirs() }

    /** Builds the zip in the cache folder. Blocking; call off the main thread. */
    fun pack(ctx: Context, version: String, category: String, message: String, screenshot: Bitmap?, contact: String = ""): Report {
        val dir = folder(ctx)
        // Earlier reports were sent or mailed already; keep only the last hour's, for a mail app that reads late.
        cleanup(ctx)
        val name = zipName(Date()) { File(dir, it).exists() }
        val info = info(ctx, version, category)
        val file = File(dir, name)
        ZipOutputStream(file.outputStream().buffered()).use { z ->
            fun put(n: String, bytes: ByteArray) { z.putNextEntry(ZipEntry(n)); z.write(bytes); z.closeEntry() }
            put("message.txt", message.trim().toByteArray())
            put("info.txt", info.toByteArray())
            screenshot?.let { b ->
                put("screenshot.png", ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray())
            }
        }
        if (file.length() > MAX_ZIP) { file.delete(); throw SendException("The report is over 20 MB") }
        return Report(name, file, subject(version), body(message, name, info), oneLine(contact))
    }

    /** The request JSON, written field by field (no reflection, so R8 can't break it). */
    fun payload(r: Report): String = JSONObject()
        .put("key", SERVICE_KEY)
        .put("app", APP)
        .put("subject", r.subject)
        .put("body", r.body)
        .put("zipName", r.zipName)
        .put("zipBase64", Base64.encodeToString(r.zip.readBytes(), Base64.NO_WRAP))
        .apply { oneLine(r.contact).takeIf { it.isNotEmpty() }?.let { put("contact", it) } }
        .toString()

    /**
     * Only Google's script hosts over https may answer the POST's redirect. Returns the URL to open,
     * built from the same parsed URI that passed the check (never the header parsed a second time).
     */
    fun redirectTarget(location: String?): URL? = runCatching {
        val u = URI(location ?: return null)
        if (u.scheme == "https" && u.host in redirectHosts && u.userInfo == null) u.toURL() else null
    }.getOrNull()

    fun allowedRedirect(location: String?): Boolean = redirectTarget(location) != null

    /** Removes report zips older than [maxAgeMs] (sent ones are deleted right away). */
    fun cleanup(ctx: Context, maxAgeMs: Long = 3600_000) {
        File(ctx.cacheDir, "feedback").listFiles()
            ?.filter { System.currentTimeMillis() - it.lastModified() > maxAgeMs }
            ?.forEach { it.delete() }
    }

    /** The service always answers 200 with {"ok": true|false, "message": "..."}; anything else is a failure. */
    fun parseReply(body: String?) {
        val j = runCatching { JSONObject(body ?: "") }.getOrNull() ?: throw SendException("The service gave an unexpected answer")
        if (!j.optBoolean("ok", false)) throw SendException("The service said: ${j.optString("message", "no reason given").take(200)}")
    }

    /** Posts the report to the feedback service. Blocking; call off the main thread. */
    fun send(r: Report, url: String = SERVICE_URL) {
        if (url.isEmpty()) throw SendException("Direct sending is off")
        val body = payload(r).toByteArray()
        val post = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; doOutput = true
            instanceFollowRedirects = false
            connectTimeout = TIMEOUT_MS; readTimeout = TIMEOUT_MS
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setFixedLengthStreamingMode(body.size)
        }
        try {
            post.outputStream.use { it.write(body) }
            when (val code = post.responseCode) {
                200 -> parseReply(post.inputStream.let { Describer.readCapped(it) })
                301, 302, 303, 307, 308 -> {
                    val target = redirectTarget(post.getHeaderField("Location"))
                        ?: throw SendException("The service redirected somewhere unexpected")
                    val get = (target.openConnection() as HttpURLConnection).apply {
                        instanceFollowRedirects = false
                        connectTimeout = TIMEOUT_MS; readTimeout = TIMEOUT_MS
                    }
                    try {
                        if (get.responseCode != 200) throw SendException("The service answered ${get.responseCode}")
                        parseReply(get.inputStream.let { Describer.readCapped(it) })
                    } finally { get.disconnect() }
                }
                else -> throw SendException("The service answered $code")
            }
        } finally { post.disconnect() }
    }

    /** The fallback: the user's mail app, addressed and filled in, with the zip attached. */
    fun mailIntent(ctx: Context, r: Report): Intent {
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.feedback", r.zip)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "application/zip"
            putExtra(Intent.EXTRA_EMAIL, arrayOf(TO))
            putExtra(Intent.EXTRA_SUBJECT, r.subject)
            putExtra(Intent.EXTRA_TEXT, r.body)
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(send, "Send feedback with").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}
