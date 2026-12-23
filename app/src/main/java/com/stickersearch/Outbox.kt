package com.stickersearch

import android.content.Context
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Feedback reports that couldn't be sent, kept in files/outbox and sent by [OutboxWorker] when the network
 * is back. Spec: Beacon docs/cloud.md, "Sending later, when it couldn't be sent".
 *
 * A report is two files: `<id>.zip` and `<id>.json`. The JSON is written last, so a report exists only once
 * both are whole. The folder is private to the app and left out of Android's backups (data_extraction_rules).
 */
object Outbox {
    const val MAX_REPORTS = 5
    const val MAX_BYTES = 30L * 1024 * 1024
    const val MAX_AGE_MS = 14L * 24 * 3600_000
    /** Tries that got an answer from a server, after which the report waits for the user instead. */
    const val MAX_TRIES = 10
    const val WORK = "feedback-outbox"
    const val SAVED = "Saved. It will be sent when you're online."
    const val SAVED_BUSY = "Saved. The service can't take it right now, so it will be sent by itself later."
    private const val TAG = "StickerSearch"

    /** Tests point this at a local server; the app never changes it. */
    internal var url = Feedback.SERVICE_URL

    enum class State { WAITING, /** [MAX_TRIES] reached. */ STOPPED, /** The service said no for good. */ REFUSED, EXPIRED }

    class Item(val id: String, val firstWords: String, val written: String, val state: State, val reason: String)

    sealed interface Outcome {
        data object Sent : Outcome
        /** Kept, and tried again later. [reached]: a server answered, so the network isn't the problem. */
        data class Kept(val id: String, val reached: Boolean) : Outcome
        /** Not kept: refused for good, or [canRetry] when the outbox is full. */
        data class Failed(val reason: String, val canRetry: Boolean) : Outcome
        /** The kept report isn't there any more (sent or deleted meanwhile). */
        data object Gone : Outcome
    }

    /** Guards the files; held only for quick file work. */
    private val files = Any()
    /** Held during a send of a kept report, so they go out one at a time. */
    private val sending = Any()

    private fun dir(ctx: Context) = File(ctx.filesDir, "outbox").apply { mkdirs() }
    private fun jsonFile(ctx: Context, id: String) = File(dir(ctx), "$id.json")
    private fun zipFile(ctx: Context, id: String) = File(dir(ctx), "$id.zip")

    private fun writeAtomically(to: File, bytes: ByteArray) {
        val tmp = File(to.path + ".tmp")
        try {
            tmp.outputStream().use { it.write(bytes); it.fd.sync() }
            if (!tmp.renameTo(to)) throw IOException("Couldn't save the report")
        } finally { tmp.delete() }
    }

    private class Kept(val id: String, val j: JSONObject) {
        val created get() = j.optLong("created")
        val tries get() = j.optInt("tries")
        fun state(now: Long): State = when {
            j.optString("state") == State.REFUSED.name -> State.REFUSED
            now - created > MAX_AGE_MS -> State.EXPIRED
            j.optString("state") == State.STOPPED.name -> State.STOPPED
            else -> State.WAITING
        }
    }

    /** Every kept report, oldest first. Also clears leftovers of a write that was cut short. */
    private fun load(ctx: Context): List<Kept> = synchronized(files) {
        val all = dir(ctx).listFiles().orEmpty()
        val kept = all.filter { it.name.endsWith(".json") }.mapNotNull { f ->
            val id = f.name.removeSuffix(".json")
            val j = runCatching { JSONObject(f.readText()) }.getOrNull()
            if (j == null || !Feedback.ID.matches(id) || !zipFile(ctx, id).exists()) null else Kept(id, j)
        }.sortedBy { it.created }
        val names = kept.flatMap { listOf("${it.id}.json", "${it.id}.zip") }.toSet()
        all.filter { it.name !in names }.forEach { it.delete() }
        kept
    }

    private fun report(ctx: Context, k: Kept) = Feedback.Report(
        k.j.getString("zipName"), zipFile(ctx, k.id), k.j.getString("subject"), k.j.getString("body"),
        k.j.optString("contact"), k.j.optString("impact"), k.id, k.created, k.j.optString("firstWords"),
    )

    fun writtenText(ms: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm xxx", Locale.US).format(Instant.ofEpochMilli(ms).atZone(zone))

    fun items(ctx: Context, now: Long = System.currentTimeMillis()): List<Item> = load(ctx).map {
        val state = it.state(now)
        Item(it.id, it.j.optString("firstWords"), writtenText(it.created).substringBeforeLast(' '), state, when (state) {
            State.WAITING -> "Waiting to be sent"
            State.STOPPED -> "Not sent after $MAX_TRIES tries. ${it.j.optString("reason")}"
            State.REFUSED -> it.j.optString("reason")
            State.EXPIRED -> "Over 14 days old, so it won't be sent by itself. It's deleted when you close this window."
        })
    }

    /** Saves [r]. Returns null when kept, else why it can't be. Never drops an older report to make room. */
    private fun keep(ctx: Context, r: Feedback.Report, tries: Int): String? = synchronized(files) {
        val now = load(ctx)
        if (now.size >= MAX_REPORTS) return "$MAX_REPORTS reports are already waiting, so this one can't be saved."
        if (now.sumOf { zipFile(ctx, it.id).length() } + r.zip.length() > MAX_BYTES)
            return "The waiting reports already take up 30 MB, so this one can't be saved."
        val j = JSONObject()
            .put("created", r.created).put("tries", tries).put("state", State.WAITING.name)
            .put("firstWords", r.firstWords).put("zipName", r.zipName).put("subject", r.subject)
            .put("body", r.body + "\nWritten: " + writtenText(r.created))
            .put("contact", r.contact).put("impact", r.impact)
        try {
            writeAtomically(zipFile(ctx, r.id), r.zip.readBytes())
            writeAtomically(jsonFile(ctx, r.id), j.toString().toByteArray())
        } catch (e: IOException) {
            delete(ctx, r.id)
            return "It couldn't be saved on the phone either."
        }
        Log.i(TAG, "feedback: kept, ${now.size + 1} in the outbox")
        null
    }

    private fun delete(ctx: Context, id: String) = synchronized(files) {
        jsonFile(ctx, id).delete(); zipFile(ctx, id).delete()
    }

    private fun update(ctx: Context, k: Kept, change: JSONObject.() -> Unit) = synchronized(files) {
        // Deleted by the user while it was being sent: don't bring it back.
        if (jsonFile(ctx, k.id).exists()) {
            k.j.change()
            runCatching { writeAtomically(jsonFile(ctx, k.id), k.j.toString().toByteArray()) }
        }
        Unit
    }

    /** Send in the form: sends [r] now, or keeps it for later. Blocking; call off the main thread. */
    fun sendOrKeep(ctx: Context, r: Feedback.Report): Outcome {
        val failure = try {
            Feedback.send(r, url)
            r.zip.delete()   // the service has it now; don't keep the message and screenshot around
            return Outcome.Sent
        } catch (e: Exception) { e }
        val reason = failure.message ?: failure.javaClass.simpleName
        val answer = failure as? Feedback.SendException
        if (answer?.final == true) return Outcome.Failed(reason, canRetry = false)
        keep(ctx, r, if (answer != null) 1 else 0)?.let { full -> return Outcome.Failed("$reason. $full", canRetry = true) }
        r.zip.delete()
        // Replace: an older job may be hours into its back-off, and this report is new.
        schedule(ctx, ExistingWorkPolicy.REPLACE)
        return Outcome.Kept(r.id, reached = answer != null)
    }

    /** One try of a kept report. [byUser]: Send now, which also works after [MAX_TRIES]. */
    private fun trySend(ctx: Context, id: String, byUser: Boolean): Pair<Outcome, Boolean> = synchronized(sending) {
        val k = load(ctx).firstOrNull { it.id == id } ?: return Outcome.Gone to true
        val state = k.state(System.currentTimeMillis())
        if (state != State.WAITING && !(byUser && state == State.STOPPED)) return Outcome.Gone to true
        try {
            Feedback.send(report(ctx, k), url)
            delete(ctx, id)
            Log.i(TAG, "feedback: a kept report was sent")
            Outcome.Sent to true
        } catch (e: Exception) {
            val answer = e as? Feedback.SendException
            val reason = e.message ?: e.javaClass.simpleName
            when {
                answer?.final == true -> {
                    update(ctx, k) { put("state", State.REFUSED.name).put("reason", reason) }
                    Log.i(TAG, "feedback: a kept report was refused")
                    Outcome.Failed(reason, canRetry = false) to true
                }
                else -> {
                    val tries = k.tries + if (answer != null) 1 else 0
                    update(ctx, k) {
                        put("tries", tries).put("reason", reason)
                        if (tries >= MAX_TRIES) put("state", State.STOPPED.name)
                    }
                    Log.i(TAG, "feedback: tried a kept report, $tries answers so far")
                    // Without a connection, or when the service asks to wait, the other reports would fail too.
                    Outcome.Kept(id, answer != null) to (answer != null && !answer.busy)
                }
            }
        }
    }

    /** Send now, from the feedback window. Blocking. */
    fun sendNow(ctx: Context, id: String): Outcome = trySend(ctx, id, byUser = true).first.also { settle(ctx) }

    /** Tries every waiting report once, oldest first. Returns true while some still wait. Blocking. */
    fun flush(ctx: Context, stopped: () -> Boolean = { false }): Boolean {
        for (k in load(ctx)) {
            if (stopped()) break
            if (k.state(System.currentTimeMillis()) != State.WAITING) continue
            if (!trySend(ctx, k.id, byUser = false).second) break
        }
        return anyWaiting(ctx)
    }

    fun anyWaiting(ctx: Context): Boolean = System.currentTimeMillis().let { now -> load(ctx).any { it.state(now) == State.WAITING } }

    fun remove(ctx: Context, id: String) { delete(ctx, id); settle(ctx) }

    /** The feedback window showed these expired reports and offered email; they go now. */
    fun removeExpired(ctx: Context, shown: Collection<String>) {
        val gone = items(ctx).filter { it.state == State.EXPIRED && it.id in shown }
        gone.forEach { delete(ctx, it.id) }
        if (gone.isNotEmpty()) Log.i(TAG, "feedback: ${gone.size} expired")
    }

    /** A copy in the cache folder, the only one a mail app may read. The kept report stays. */
    fun forMail(ctx: Context, id: String): Feedback.Report? = synchronized(files) {
        val r = load(ctx).firstOrNull { it.id == id }?.let { report(ctx, it) } ?: return null
        val copy = File(File(ctx.cacheDir, "feedback").apply { mkdirs() }, r.zipName)
        r.zip.copyTo(copy, overwrite = true)
        Feedback.Report(r.zipName, copy, r.subject, r.body, r.contact, r.impact, r.id, r.created, r.firstWords)
    }

    /** At app start and after changes: a job while something waits, none when nothing does. */
    fun settle(ctx: Context) {
        if (anyWaiting(ctx)) schedule(ctx, ExistingWorkPolicy.KEEP)
        else WorkManager.getInstance(ctx).cancelUniqueWork(WORK)
    }

    private fun schedule(ctx: Context, policy: ExistingWorkPolicy) {
        val request = OneTimeWorkRequestBuilder<OutboxWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInitialDelay(1, TimeUnit.MINUTES)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 5, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(ctx).enqueueUniqueWork(WORK, policy, request)
    }
}

/** Sends the kept reports; retried with exponential back-off while some still wait. */
class OutboxWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result = if (Outbox.flush(applicationContext) { isStopped }) Result.retry() else Result.success()
}
