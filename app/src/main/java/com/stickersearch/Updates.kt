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
import java.util.concurrent.TimeUnit

/**
 * Tells the user when GitHub has a newer release: a card in the app and one notification per version.
 * It only opens the release page; it never downloads or installs anything. Off in Settings means no
 * request and no scheduled job.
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

    /** Built from the checked number, so an answer can never choose which page opens. */
    fun pageUrl(version: String): String =
        "${MainActivity.REPO_URL}/releases" + (parse(version)?.let { "/tag/v" + it.joinToString(".") } ?: "")

    fun pageIntent(version: String) = Intent(Intent.ACTION_VIEW, Uri.parse(pageUrl(version)))

    fun enabled(ctx: Context) = prefs(ctx).getBoolean("enabled", true)
    fun setEnabled(ctx: Context, on: Boolean) { prefs(ctx).edit { putBoolean("enabled", on) }; schedule(ctx) }

    /** The newer version found by the last check, or null. */
    fun available(ctx: Context): String? =
        prefs(ctx).getString("latest", null)?.takeIf { enabled(ctx) && isNewer(it, installed(ctx)) }

    /** What the card shows: [available], unless the user tapped Later for that version. */
    fun forCard(ctx: Context): String? = available(ctx)?.takeIf { it != prefs(ctx).getString("later", null) }
    fun later(ctx: Context, version: String) = prefs(ctx).edit { putString("later", version) }

    /** The user saw this version in the app or in a notification: don't notify about it (again). */
    fun markSeen(ctx: Context, version: String) = prefs(ctx).edit { putString("seen", version) }

    /** Once a day after an answer, once an hour after a failure. A clock set back doesn't block it. */
    fun due(ctx: Context, now: Long = System.currentTimeMillis()): Boolean {
        if (!enabled(ctx)) return false
        fun passed(key: String, wait: Long) = (now - prefs(ctx).getLong(key, 0)).let { it < 0 || it >= wait }
        return passed("answered", DAY_MS) && passed("tried", HOUR_MS)
    }

    /** Asks GitHub for the latest release, if [due]. Blocking; never throws. */
    fun check(ctx: Context) {
        if (!due(ctx)) return
        prefs(ctx).edit { putLong("tried", System.currentTimeMillis()) }
        val latest = try { fetch() } catch (_: Exception) { return }
        prefs(ctx).edit { putLong("answered", System.currentTimeMillis()); putString("latest", latest) }
    }

    private fun fetch(): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = false
            connectTimeout = TIMEOUT_MS; readTimeout = TIMEOUT_MS
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "Sticker-Search")
        }
        try {
            if (conn.responseCode != 200) throw IOException("GitHub answered ${conn.responseCode}")
            val body = Describer.readCapped(conn.inputStream) ?: throw IOException("Reply too big")
            val v = parse(JSONObject(body).optString("tag_name")) ?: throw IOException("No version in the answer")
            return v.joinToString(".")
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

    /** One notification per version; tapping it opens the release on GitHub. */
    fun notifyIfNew(ctx: Context) {
        val v = available(ctx) ?: return
        if (v == prefs(ctx).getString("seen", null) || !mayNotify(ctx)) return
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "New versions", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(ctx, 2, pageIntent(v), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        nm.notify(NOTIFICATION, Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_search)
            .setContentTitle("Sticker Search $v is available")
            .setContentText("Tap to open it on GitHub")
            .setAutoCancel(true)
            .setContentIntent(open)
            .build())
        markSeen(ctx, v)
    }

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
