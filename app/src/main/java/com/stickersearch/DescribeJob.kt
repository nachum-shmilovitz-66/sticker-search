package com.stickersearch

import android.content.Context
import android.content.Intent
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
 * Describe all: asks the chosen AI to describe each sticker it hasn't described yet. Runs in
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
        if (work != null || todo.isEmpty()) return
        val app = ctx.applicationContext
        val n = Describer.parallel(app, p)
        val title = if (n > 1) "Describing with ${p.label} · $n at a time" else "Describing with ${p.label}"
        val pause = Describer.pauseMs(p, Describer.model(app))
        stop.set(false)
        publish(app, Work(title, 0, todo.size), null)
        app.startForegroundService(Intent(app, DescribeService::class.java))
        Thread({
            val lock = (app.getSystemService(Context.POWER_SERVICE) as PowerManager)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "StickerSearch:describe")
            lock.acquire(TimeUnit.HOURS.toMillis(6))
            val msg = try {
                run(app, p, todo, n, pause, title)
            } finally {
                if (lock.isHeld) lock.release()
            }
            publish(app, null, msg)
        }, "describe-all").start()
    }

    private fun run(app: Context, p: Describer.Provider, todo: List<Sticker>, n: Int, pause: Long, title: String): String {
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
                    if (i >= todo.size) break
                    val s = todo[i]
                    val bmp = Images.decode(StickerStore.imageSource(app, s), 512)
                    if (bmp == null) { skipped.incrementAndGet(); continue }
                    var attempt = 0
                    while (!halted()) {
                        try {
                            val d = Describer.describe(app, bmp)
                            StickerStore.setAiDescription(app, s.id, d, provider = p)
                            val c = done.incrementAndGet()
                            publish(app, Work(title, maxOf(c, work?.done ?: 0), todo.size), null)
                            break
                        } catch (e: Describer.NoDescriptionException) {
                            skipped.incrementAndGet(); break // this sticker only: go on with the next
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
            ?: if (stop.get()) "Stopped: ${p.label} described ${done.get()} stickers$skip. Starting it again carries on from there."
            else "${p.label} described ${done.get()} stickers$skip"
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
