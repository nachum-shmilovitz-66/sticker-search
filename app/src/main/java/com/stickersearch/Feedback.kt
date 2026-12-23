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
import java.net.URL
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Send Feedback: packs the message (and an optional screenshot) into a zip and posts it to the shared
 * feedback service (on Cloudflare: it keeps reports in the developer's private store and deletes them
 * after 12 months). A report that can't be sent is kept and sent later by [Outbox]; the user's mail app is
 * the other way. Spec: RDPilot docs/handover/feedback-and-logs.md.
 */
object Feedback {
    const val APP = "Sticker Search"
    const val TO = "shmilovitz.feedback@gmail.com"
    /** Empty turns direct sending off; then every report goes through the mail app. */
    const val SERVICE_URL = "https://app-feedback.yuval-portfolio.workers.dev/feedback"
    /** Not a secret: it ships in every app and only turns away random posts to the public URL. */
    private const val SERVICE_KEY = "shmilovitz-feedback-v1"
    private const val TIMEOUT_MS = 60_000
    private const val MESSAGE_IN_BODY = 1500
    /** The service refuses zips over 12 MB; a bigger report takes the mail fallback. */
    const val MAX_ZIP = 12L * 1024 * 1024

    val CATEGORIES = listOf("Problem", "Idea", "Question")
    /** "How bad is it?": the button's label and the `impact` value sent. Optional and never remembered. */
    val IMPACTS = listOf("Can't work" to "blocked", "Annoying" to "annoying", "Just an idea" to "idea")
    private fun impactOrEmpty(v: String?) = v?.takeIf { x -> IMPACTS.any { it.second == x } }.orEmpty()

    /** [contact] is the optional "Your name or email", already cleaned with [oneLine]; empty when not given. */
    /** [impact] is "blocked", "annoying", "idea" or empty when nothing was chosen. */
    /** [id] stays the same on every try, so the service stores a report once; never log it. */
    class Report(
        val zipName: String, val zip: File, val subject: String, val body: String, val contact: String = "", val impact: String = "",
        val id: String = newId(), val created: Long = System.currentTimeMillis(), val firstWords: String = "",
    )

    val ID = Regex("[0-9a-f]{32}")
    fun newId(): String = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(Locale.US, it.toInt() and 0xff) }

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

    /**
     * A server answered, but not with "sent". [final]: our service refused the report for good. Anything else can
     * be tried again; [busy] when the service itself asked for that. No answer at all is a plain IOException.
     */
    class SendException(message: String, val final: Boolean = false, val busy: Boolean = false) : IOException(message)

    // ---- text shown while sending ----

    /** "820 KB" under 1 MB, "1.2 MB" above it. */
    fun sizeText(bytes: Long): String =
        if (bytes < 1024L * 1024) "${maxOf(1L, (bytes + 512) / 1024)} KB"
        else String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024))

    fun stepText(step: Int, of: Int, text: String) = "Step $step of $of: $text"
    const val PACKING = "Packing your report…"
    fun uploadingText(bytes: Long) = "Uploading ${sizeText(bytes)} to the developer…"
    fun elapsedText(seconds: Long, uploading: Boolean) =
        if (uploading) "$seconds s so far. On a slow connection this can take up to a minute." else "$seconds s"
    const val SENT = "✓ Sent. Thank you."
    const val SENT_DETAIL = "The developer has it. This closes by itself."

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
    fun pack(ctx: Context, version: String, category: String, message: String, screenshot: Bitmap?, contact: String = "", impact: String = ""): Report {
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
        if (file.length() > MAX_ZIP) { file.delete(); throw SendException("The report is over 12 MB") }
        return Report(name, file, subject(version), body(message, name, info), oneLine(contact), impactOrEmpty(impact),
            firstWords = oneLine(message, 60))
    }

    /** The request JSON, written field by field (no reflection, so R8 can't break it). */
    fun payload(r: Report): String = JSONObject()
        .put("key", SERVICE_KEY)
        .put("id", r.id)
        .put("app", APP)
        .put("subject", r.subject)
        .put("body", r.body)
        .put("zipName", r.zipName)
        .put("zipBase64", Base64.encodeToString(r.zip.readBytes(), Base64.NO_WRAP))
        .apply { oneLine(r.contact).takeIf { it.isNotEmpty() }?.let { put("contact", it) } }
        .apply { impactOrEmpty(r.impact).takeIf { it.isNotEmpty() }?.let { put("impact", it) } }
        .toString()

    /** Removes report zips older than [maxAgeMs] (sent ones are deleted right away). */
    fun cleanup(ctx: Context, maxAgeMs: Long = 3600_000) {
        File(ctx.cacheDir, "feedback").listFiles()
            ?.filter { System.currentTimeMillis() - it.lastModified() > maxAgeMs }
            ?.forEach { it.delete() }
    }

    /** The service always answers 200 with {"ok": true|false, "message": "..."}; anything else is a failure. */
    fun parseReply(body: String?) {
        val j = runCatching { JSONObject(body ?: "") }.getOrNull() ?: throw SendException("The service gave an unexpected answer")
        val ok = j.opt("ok") as? Boolean ?: throw SendException("The service gave an unexpected answer")
        if (ok) return
        val retry = j.optBoolean("retry", false)
        throw SendException("The service said: ${oneLine(j.optString("message", "no reason given"), 200)}", final = !retry, busy = retry)
    }

    /** Posts the report to the feedback service. Blocking; call off the main thread. The service answers
     *  directly, so a redirect is never followed: it counts as a failure. */
    fun send(r: Report, url: String = SERVICE_URL) {
        if (url.isEmpty()) throw SendException("Direct sending is off", final = true)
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
