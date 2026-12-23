package com.stickersearch

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * Downloads an update into the app's private cache, checks it ([ApkCheck]) and hands it to Android's installer,
 * which asks the user. Lives outside the activity, so turning the phone doesn't stop a download.
 */
object UpdateDownload {
    sealed interface State {
        data object Idle : State
        data class Downloading(val done: Long, val total: Long) : State
        /** Checked and waiting for Android's install question. */
        data class Ready(val file: File, val release: Updates.Release) : State
        data class Failed(val reason: String) : State
    }

    /** Compose reads this; written from the download thread too. */
    var state by mutableStateOf<State>(State.Idle)
        private set

    private const val TIMEOUT_MS = 30_000
    private const val MAX_TOTAL_MS = 10L * 60_000
    const val MAX_APK = 100L * 1024 * 1024

    /** The current download's stop flag. A stopped download never changes [state] again. */
    private var stop = AtomicBoolean(true)

    // Tests replace these to use a server on this machine; the app never changes them.
    internal var source: (Updates.Release) -> String = { Updates.apkUrl(it.version) }
    internal var allowed: (URL) -> Boolean = ::isGitHub
    internal var check: (Context, File, Updates.Release) -> ApkCheck.Problem? = ApkCheck::problem

    private val HOSTS = setOf("github.com", "release-assets.githubusercontent.com", "objects.githubusercontent.com")
    fun isGitHub(u: URL): Boolean =
        u.protocol == "https" && u.host.lowercase() in HOSTS && (u.port == -1 || u.port == 443) && u.userInfo == null

    private fun dir(ctx: Context) = File(ctx.cacheDir, "updates")

    /** Removes downloads of an earlier run. */
    @Synchronized fun cleanup(ctx: Context) {
        if (state == State.Idle || state is State.Failed) dir(ctx).listFiles()?.forEach { it.delete() }
    }

    @Synchronized fun start(ctx: Context, release: Updates.Release): Thread? {
        if (state is State.Downloading) return null
        val mine = AtomicBoolean(false)
        stop = mine
        state = State.Downloading(0, release.size)
        val app = ctx.applicationContext
        return thread(name = "update-download") {
            val result = try {
                State.Ready(fetch(app, release, mine), release)
            } catch (e: Refused) { State.Failed(e.message!!)
            } catch (_: Exception) { State.Failed("The download stopped. Check your connection.") }
            finish(mine, result)
        }
    }

    @Synchronized private fun finish(mine: AtomicBoolean, result: State) {
        if (!mine.get()) { state = result; return }
        // Cancelled at the last moment. A newer download may own the folder already, so only this file goes.
        (result as? State.Ready)?.file?.delete()
    }

    @Synchronized private fun progress(mine: AtomicBoolean, done: Long, total: Long) {
        if (!mine.get()) state = State.Downloading(done, total)
    }

    @Synchronized fun cancel() { stop.set(true); state = State.Idle }

    private class Refused(message: String) : IOException(message)

    /** The checked file. Follows at most three redirects, only between GitHub's own hosts. */
    private fun fetch(ctx: Context, r: Updates.Release, stop: AtomicBoolean): File {
        if (r.sha256 == null) throw Refused(ApkCheck.Problem.NO_DIGEST.text)
        if (r.size !in 1..MAX_APK) throw Refused("The update has an unexpected size.")
        val folder = dir(ctx).apply { mkdirs() }
        if (folder.usableSpace < r.size * 2) throw Refused("There isn't enough free space on the phone.")
        // A name of its own, so a cancelled download that is still winding down can't touch this one.
        val file = File(folder, "sticker-search-${r.version}-${System.nanoTime()}.apk")
        val end = System.nanoTime() + MAX_TOTAL_MS * 1_000_000
        try {
            var url = URL(source(r))
            for (hop in 0..3) {
                if (!allowed(url)) throw Refused("The download was sent to an unexpected address.")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false; useCaches = false
                    connectTimeout = TIMEOUT_MS; readTimeout = TIMEOUT_MS
                    setRequestProperty("Accept", "application/octet-stream")
                    setRequestProperty("User-Agent", "Sticker-Search")
                }
                try {
                    val code = conn.responseCode
                    if (code in 300..399) { url = URL(url, conn.getHeaderField("Location") ?: throw IOException("no address")); continue }
                    if (code != 200) throw Refused("GitHub answered $code.")
                    conn.inputStream.use { input -> file.outputStream().use { out ->
                        val buffer = ByteArray(64 * 1024)
                        var done = 0L; var shown = -1L
                        while (true) {
                            val n = input.read(buffer)
                            if (stop.get()) throw IOException("cancelled")
                            if (n < 0) break
                            if (System.nanoTime() > end) throw Refused("The download took too long.")
                            done += n
                            if (done > r.size) throw Refused(ApkCheck.Problem.WRONG_SIZE.text)
                            out.write(buffer, 0, n)
                            val percent = done * 100 / r.size
                            if (percent != shown) { shown = percent; progress(stop, done, r.size) }
                        }
                    } }
                    check(ctx, file, r)?.let { throw Refused(it.text) }
                    return file
                } finally { conn.disconnect() }
            }
            throw Refused("The download was redirected too often.")
        } catch (e: Exception) { file.delete(); throw e }
    }

    fun canInstall(ctx: Context): Boolean = ctx.packageManager.canRequestPackageInstalls()

    /** Android's "Install unknown apps" page for this app. */
    fun openInstallPermission(ctx: Context): Boolean =
        open(ctx, Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}")))

    fun installIntent(ctx: Context, file: File): Intent = Intent(Intent.ACTION_VIEW)
        .setDataAndType(FileProvider.getUriForFile(ctx, "${ctx.packageName}.feedback", file), "application/vnd.android.package-archive")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

    /** Opens Android's install question. Nothing is installed without the user's yes. */
    fun install(ctx: Context, ready: State.Ready) {
        if (!ready.file.exists()) { state = State.Failed("The downloaded file is gone."); return }
        if (!open(ctx, installIntent(ctx, ready.file))) state = State.Failed("Android's installer couldn't be opened.")
    }

    private fun open(ctx: Context, intent: Intent): Boolean = try { ctx.startActivity(intent); true }
        catch (_: ActivityNotFoundException) { false } catch (_: SecurityException) { false }
}
