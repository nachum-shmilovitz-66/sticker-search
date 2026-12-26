package com.stickersearch

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/** A long job (describing or copying) with its progress, shown as a card and a notification. */
class Work(val title: String, val done: Int, val total: Int)

/**
 * Asks the chosen AI to describe stickers ([start]) or to find their characters and series ([find]). Runs in
 * its own threads, kept alive by [DescribeService] (a foreground service with a progress
 * notification) and a partial wake lock, so it carries on when the user leaves the app or the
 * screen turns off. Stopping and starting again carries on from where it stopped.
 */
object DescribeJob {
    val stop = AtomicBoolean(false)

    /** The running job, or null. */
    @Volatile var work: Work? = null
        private set

    /** Called on the main thread with the progress, and with the result message when the job ends. */
    var listener: ((Work?, String?) -> Unit)? = null

    /** The result of a job that ended while no screen was listening; shown next time. */
    var unseenMessage: String? = null

    private val main = Handler(Looper.getMainLooper())

    fun start(ctx: Context, p: Describer.Provider, todo: List<Sticker>) {
        val app = ctx.applicationContext
        launch(app, p, "Describing with ${p.label}", todo.map { listOf(it) }, { "${p.label} described $it stickers" }) { (s) ->
            val bmp = Images.decode(StickerStore.imageSource(app, s), 512) ?: return@launch 0
            StickerStore.setAiDescription(app, s.id, Describer.describe(app, bmp), provider = p)
            1
        }
    }

    /** Finds the characters and series of [todo], several stickers at a time; the names wait in [Suggestions]. */
    fun find(ctx: Context, p: Describer.Provider, todo: List<Sticker>) {
        val app = ctx.applicationContext
        val all = StickerStore.all(app)
        val prompt = Recognizer.prompt(Recognizer.known(all))
        val used = Labels.count(all).map { it.first }
        launch(app, p, "Finding characters with ${p.label}", todo.chunked(Recognizer.PER_SHEET), { "${p.label} looked at $it stickers" }) { part ->
            look(app, part, used) { Describer.ask(app, it, prompt, long = true) }
        }
    }

    /**
     * One picture with the stickers of [part]: [ask] gets it and answers, and the names go to [Suggestions].
     * Returns how many stickers were on it; those whose file can't be read aren't.
     */
    internal fun look(
        app: Context, part: List<Sticker>, used: List<String>,
        decode: (Sticker) -> Bitmap? = { Images.decode(StickerStore.imageSource(app, it), 512) }, ask: (ByteArray) -> String,
    ): Int {
        val seen = part.mapNotNull { s -> decode(s)?.let { s to it } }
        if (seen.isEmpty()) return 0
        val found = Recognizer.parse(ask(Recognizer.sheet(seen.map { it.second })), seen.size, used)
            ?: throw Describer.NoDescriptionException("The AI sent no list")
        Suggestions.put(app, seen.map { it.first.id }, found.map { Suggestions.Item(seen[it.index].first.id, it.names, it.sure, it.why) })
        return seen.size
    }

    /**
     * Runs [one] for each part of [parts] in the background. [one] returns how many of the part's stickers it did;
     * the others count as skipped. [did] says it in words.
     */
    private fun launch(
        app: Context, p: Describer.Provider, name: String, parts: List<List<Sticker>>, did: (Int) -> String, one: (List<Sticker>) -> Int,
    ) {
        if (work != null || parts.isEmpty()) return
        val n = Describer.parallel(app, p)
        val title = if (n > 1) "$name · $n at a time" else name
        val total = parts.sumOf { it.size }
        val pause = Describer.pauseMs(p, Describer.model(app))
        stop.set(false)
        publish(app, Work(title, 0, total), null)
        app.startForegroundService(Intent(app, DescribeService::class.java))
        Thread({
            val lock = (app.getSystemService(Context.POWER_SERVICE) as PowerManager)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "StickerSearch:describe")
            lock.acquire(TimeUnit.HOURS.toMillis(6))
            val msg = try {
                run(app, p, parts, n, pause, title, total, did, one)
            } finally {
                if (lock.isHeld) lock.release()
            }
            publish(app, null, msg)
        }, "ai-job").start()
    }

    private fun run(
        app: Context, p: Describer.Provider, parts: List<List<Sticker>>, n: Int, pause: Long, title: String, total: Int,
        did: (Int) -> String, one: (List<Sticker>) -> Int,
    ): String {
        val next = AtomicInteger(0)
        val done = AtomicInteger(0)
        val skipped = AtomicInteger(0)
        val error = AtomicReference<String?>(null)
        fun halted() = stop.get() || error.get() != null
        fun nap(ms: Long) {
            val end = System.currentTimeMillis() + ms
            while (!halted() && System.currentTimeMillis() < end) Thread.sleep(250)
        }
        val pool = Executors.newFixedThreadPool(n)
        repeat(n) {
            pool.execute {
                while (!halted()) {
                    val i = next.getAndIncrement()
                    if (i >= parts.size) break
                    val part = parts[i]
                    var attempt = 0
                    while (!halted()) {
                        try {
                            val ok = one(part)
                            skipped.addAndGet(part.size - ok)
                            if (ok == 0) break
                            val c = done.addAndGet(ok)
                            publish(app, Work(title, maxOf(c, work?.done ?: 0), total), null)
                            break
                        } catch (e: Describer.NoDescriptionException) {
                            skipped.addAndGet(part.size); break // these only: go on with the next
                        } catch (e: Describer.ApiException) {
                            // 429: rate limit. Wait and try again a few times.
                            if (e.code == 429 && attempt++ < 3) { nap(30_000L * attempt); continue }
                            error.compareAndSet(null, when {
                                e.code == 429 && p == Describer.Provider.GEMINI -> "Gemini's free limit reached after ${done.get()}. Start it again later: it carries on from there."
                                e.code == 429 -> "${p.label}'s rate limit reached after ${done.get()}. Start it again in a minute: it carries on from there."
                                e.code == 401 || e.code == 403 -> "${p.label} rejected the API key. Check it in Settings."
                                else -> "${p.label}: ${e.message} (${e.code})"
                            })
                            break
                        } catch (e: Exception) {
                            error.compareAndSet(null, "Couldn't reach ${p.label}: ${e.message ?: e.javaClass.simpleName}"); break
                        }
                    }
                    if (pause > 0) nap(pause) // stay under the provider's requests per minute
                }
            }
        }
        pool.shutdown()
        pool.awaitTermination(1, TimeUnit.DAYS)
        val skip = if (skipped.get() > 0) " · ${skipped.get()} skipped" else ""
        return error.get()
            ?: if (stop.get()) "Stopped: ${did(done.get())}$skip. Starting it again carries on from there."
            else did(done.get()) + skip
    }

    private fun publish(app: Context, w: Work?, msg: String?) {
        work = w
        main.post {
            DescribeService.show(app, w, msg)
            val l = listener
            if (l != null) l(w, msg) else if (msg != null) unseenMessage = msg
        }
    }
}
