package com.stickersearch

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.content.edit
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Knows whether GitHub has a newer release and tells the user: a green dot on the way to Settings, a card in the
 * app and one notification per version. [UpdateDownload] downloads it when the user asks. Off in Settings means
 * no request by itself, no scheduled job and no notification; Check now still works.
 */
object Updates {
    const val WORK = "update-check"
    private const val DAY_MS = 24L * 3600_000
    private const val HOUR_MS = 3600_000L
    private const val TIMEOUT_MS = 15_000
    private const val CHANNEL = "updates"
    private const val NOTIFICATION = 3   // 1 and 2 are DescribeService's

    /** Tests point this at a local server; the app never changes it. */
    internal var url = "https://api.github.com/repos/nachum-shmilovitz-66/sticker-search/releases/latest"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("updates", Context.MODE_PRIVATE)

    fun installed(ctx: Context): String =
        runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull().orEmpty()

    private val VERSION = Regex("v?(\\d{1,4})\\.(\\d{1,4})\\.(\\d{1,4})")

    /** "v0.6.0" or "0.6.0" as numbers; null for anything else. */
    fun parse(tag: String?): List<Int>? = VERSION.matchEntire(tag.orEmpty())?.groupValues?.drop(1)?.map { it.toInt() }

    fun isNewer(candidate: String?, than: String?): Boolean {
        val a = parse(candidate) ?: return false
        val b = parse(than) ?: return false
        return a.zip(b).firstOrNull { (x, y) -> x != y }?.let { (x, y) -> x > y } ?: false
    }

    /** A published version. [sha256] is GitHub's digest of the APK, null when it gave none. */
    class Release(val version: String, val size: Long, val sha256: String?, val notes: String)

    fun apkName(version: String) = "sticker-search-$version.apk"
    /** Built from the checked number, like [pageUrl]: an answer can never choose what is downloaded. */
    fun apkUrl(version: String) = "${MainActivity.REPO_URL}/releases/download/v$version/${apkName(version)}"

    /** GitHub's answer as a [Release]; throws when it has no usable version or no APK. */
    fun release(json: String): Release {
        val j = JSONObject(json)
        val v = parse(j.optString("tag_name"))?.joinToString(".") ?: throw IOException("No version in the answer")
        val assets = j.optJSONArray("assets")
        val apk = (0 until (assets?.length() ?: 0)).map { assets!!.getJSONObject(it) }.firstOrNull { it.optString("name") == apkName(v) }
            ?: throw IOException("The release has no APK")
        val sha = Regex("sha256:([0-9a-f]{64})").matchEntire(apk.optString("digest"))?.groupValues?.get(1)
        return Release(v, apk.optLong("size"), sha, shortNotes(j.optString("body")))
    }

    private val LINK = Regex("\\[([^\\]]*)]\\([^)]*\\)")

    /** The release text's list items as plain lines, at most five, without links. */
    fun shortNotes(body: String): String = body.lines().map { it.trim() }.filter { it.startsWith("- ") }
        .map { it.drop(2).replace(LINK, "$1").replace("**", "").replace("`", "") }.filter { "://" !in it && it.isNotBlank() }.take(5)
        .joinToString("\n") { "• " + Feedback.oneLine(it, 300) }

    /** Built from the checked number, so an answer can never choose which page opens. */
    fun pageUrl(version: String): String =
        "${MainActivity.REPO_URL}/releases" + (parse(version)?.let { "/tag/v" + it.joinToString(".") } ?: "")

    fun pageIntent(version: String) = Intent(Intent.ACTION_VIEW, Uri.parse(pageUrl(version)))

    fun enabled(ctx: Context) = prefs(ctx).getBoolean("enabled", true)
    fun setEnabled(ctx: Context, on: Boolean) { prefs(ctx).edit { putBoolean("enabled", on) }; schedule(ctx) }

    /** The newer release found by the last answer, or null. A failed check or a restart doesn't change it. */
    fun newer(ctx: Context): Release? {
        val p = prefs(ctx)
        val v = p.getString("version", null)?.takeIf { isNewer(it, installed(ctx)) } ?: return null
        return Release(v, p.getLong("size", 0), p.getString("sha256", null), p.getString("notes", "").orEmpty())
    }

    /** What the dot, the card and the notification tell about. Only installing it takes the dot away. */
    fun available(ctx: Context): String? = newer(ctx)?.version

    /** When GitHub last answered, or null. */
    fun lastAnswer(ctx: Context): Long? = prefs(ctx).getLong("answered", 0).takeIf { it > 0 }

    /** What the card shows: [available], unless the user tapped Later for that version. */
    fun forCard(ctx: Context): String? = available(ctx)?.takeIf { it != prefs(ctx).getString("later", null) }
    fun later(ctx: Context, version: String) = prefs(ctx).edit { putString("later", version) }

    /** The user saw this version in the app or in a notification: don't notify about it (again). */
    fun markSeen(ctx: Context, version: String) = prefs(ctx).edit { putString("seen", version) }

    /**
     * Whether to ask by itself: at every [start] of the app, otherwise when the last try is an hour old (coming back
     * to the app, the daily job). Never before the time GitHub gave when its limit was used up. A clock set back
     * doesn't block it.
     */
    fun due(ctx: Context, start: Boolean = false, now: Long = System.currentTimeMillis()): Boolean {
        if (!enabled(ctx)) return false
        if (prefs(ctx).getLong("wait", 0) - now in 1..DAY_MS) return false
        return start || (now - prefs(ctx).getLong("tried", 0)).let { it < 0 || it >= HOUR_MS }
    }

    /**
     * Asks GitHub for the latest release, if [due] or when the user tapped Check now ([force]). Returns why it
     * couldn't check, or null. Blocking; never throws.
     */
    @Synchronized fun check(ctx: Context, force: Boolean = false, start: Boolean = false): String? {
        if (!force && !due(ctx, start)) return null
        prefs(ctx).edit { putLong("tried", System.currentTimeMillis()) }
        val r = try { fetch() }
            catch (e: Busy) {
                prefs(ctx).edit { putLong("wait", e.until ?: (System.currentTimeMillis() + HOUR_MS)) }
                return busyText(e.until)
            }
            catch (_: Exception) { return "Check the connection and try again." }
        prefs(ctx).edit {
            remove("latest")   // 0.6.0 kept only the version number
            remove("wait")
            putLong("answered", System.currentTimeMillis())
            putString("version", r.version); putLong("size", r.size); putString("sha256", r.sha256); putString("notes", r.notes)
        }
        return null
    }

    /** GitHub's limit for this network is used up, [until] the time it gave, if any. */
    private class Busy(val until: Long?) : IOException()

    /** When GitHub says to ask again: Retry-After (seconds from now), else the limit's reset (seconds since 1970). */
    fun retryAt(retryAfter: String?, reset: String?, now: Long): Long? {
        val at = retryAfter?.trim()?.toLongOrNull()?.takeIf { it in 0..86_400 }?.let { now + it * 1000 }
            ?: reset?.trim()?.toLongOrNull()?.takeIf { it in 0..(now / 1000 + 86_400) }?.let { it * 1000 }
        return at?.takeIf { it >= now }
    }

    /** The time is rounded up to a whole minute, so trying at the shown time works. */
    fun busyText(at: Long?, zone: ZoneId = ZoneId.systemDefault()): String =
        "This network has used up GitHub's limit for now. Try again " +
            (at?.let { "at " + DateTimeFormatter.ofPattern("HH:mm", Locale.US).format(Instant.ofEpochMilli(it + 59_999).atZone(zone)) } ?: "later") + "."

    private fun fetch(): Release {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = false
            connectTimeout = TIMEOUT_MS; readTimeout = TIMEOUT_MS
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "Sticker-Search")
        }
        try {
            val code = conn.responseCode
            val wait = conn.getHeaderField("Retry-After")
            if (code == 429 || code == 403 && (wait != null || conn.getHeaderField("X-RateLimit-Remaining") == "0"))
                throw Busy(retryAt(wait, conn.getHeaderField("X-RateLimit-Reset"), System.currentTimeMillis()))
            if (code != 200) throw IOException("GitHub answered $code")
            val body = Describer.readCapped(conn.inputStream) ?: throw IOException("Reply too big")
            return release(body)
        } finally { conn.disconnect() }
    }

    fun mayNotify(ctx: Context) = Build.VERSION.SDK_INT < 33 ||
        ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /** True once: the app asks for the notification permission a single time for this. */
    fun shouldAskPermission(ctx: Context): Boolean {
        if (!enabled(ctx) || mayNotify(ctx) || prefs(ctx).getBoolean("asked", false)) return false
        prefs(ctx).edit { putBoolean("asked", true) }
        return true
    }

    /** One notification per version; tapping it opens Settings at Updates. */
    fun notifyIfNew(ctx: Context) {
        val v = available(ctx) ?: return
        if (!enabled(ctx) || v == prefs(ctx).getString("seen", null) || !mayNotify(ctx)) return
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "New versions", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivities(ctx, 2, screens(ctx), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        nm.notify(NOTIFICATION, Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_search)
            .setContentTitle("Sticker Search $v is available")
            .setContentText("Tap to download and install it")
            .setAutoCancel(true)
            .setContentIntent(open)
            .build())
        markSeen(ctx, v)
    }

    /** Settings, where Updates is at the top, with the app's main screen behind it. */
    fun screens(ctx: Context) = arrayOf(
        Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        Intent(ctx, SettingsActivity::class.java),
    )

    /** Removes the notification once its version is installed. */
    fun clearOldNotification(ctx: Context) {
        if (available(ctx) == null) ctx.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION)
    }

    /** The daily job, so a new version is noticed even when only the keyboard is used. */
    fun schedule(ctx: Context) {
        val wm = WorkManager.getInstance(ctx)
        if (!enabled(ctx)) { wm.cancelUniqueWork(WORK); return }
        wm.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<UpdateWorker>(1, TimeUnit.DAYS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build())
    }
}

class UpdateWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result {
        Updates.check(applicationContext)
        Updates.notifyIfNew(applicationContext)
        return Result.success()
    }
}
