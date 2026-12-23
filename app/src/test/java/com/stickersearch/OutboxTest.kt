package com.stickersearch

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.TestWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.time.ZoneId
import java.util.concurrent.Executors

/** Feedback kept while it can't be sent. Only ever talks to a server on this machine. */
@RunWith(RobolectricTestRunner::class)
class OutboxTest {
    private lateinit var ctx: Context
    private lateinit var server: FakeServer
    private val ok = """{"ok":true,"message":"sent"}"""
    private val offline = "http://127.0.0.1:1/x"

    @Before fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        File(ctx.filesDir, "outbox").deleteRecursively()
        File(ctx.cacheDir, "feedback").deleteRecursively()
        WorkManagerTestInitHelper.initializeTestWorkManager(ctx)
        server = FakeServer(reply = ok)
        Outbox.url = offline
    }

    @After fun tearDown() { server.close(); Outbox.url = offline }

    private fun pack(text: String = "It broke") = Feedback.pack(ctx, "0.6.0", "Problem", text, null, "dana", "annoying")
    private fun keepOne(text: String = "It broke") = (Outbox.sendOrKeep(ctx, pack(text)) as Outbox.Outcome.Kept).id
    private fun jobs() = WorkManager.getInstance(ctx).getWorkInfosForUniqueWork(Outbox.WORK).get().filter { !it.state.isFinished }
    private fun edit(id: String, change: JSONObject.() -> Unit) =
        File(ctx.filesDir, "outbox/$id.json").let { f -> f.writeText(JSONObject(f.readText()).apply(change).toString()) }
    private fun sentIds() = server.bodies.map { JSONObject(it).getString("id") }

    @Test fun sentAtOnceKeepsAndSchedulesNothing() {
        Outbox.url = server.url
        val r = pack()
        assertEquals(Outbox.Outcome.Sent, Outbox.sendOrKeep(ctx, r))
        assertFalse(r.zip.exists())
        assertTrue(Outbox.items(ctx).isEmpty())
        assertTrue(jobs().isEmpty())
        assertFalse(JSONObject(server.bodies.single()).getString("body").contains("Written:"))
    }

    @Test fun offlineThenOnlineSendsOnce() {
        val r = pack("First line\nsecond")
        assertEquals(Outbox.Outcome.Kept(r.id, reached = false), Outbox.sendOrKeep(ctx, r))
        assertEquals("First line second", Outbox.items(ctx).single().firstWords)
        assertFalse("the cache copy is gone", r.zip.exists())
        Outbox.url = server.url
        assertFalse(Outbox.flush(ctx))
        assertFalse(Outbox.flush(ctx))
        val j = JSONObject(server.bodies.single())
        assertEquals(r.id, j.getString("id"))
        assertEquals("dana", j.getString("contact"))
        assertEquals("annoying", j.getString("impact"))
        assertTrue(j.getString("zipBase64").isNotEmpty())
        assertTrue(j.getString("body").endsWith("\nWritten: " + Outbox.writtenText(r.created)))
        assertEquals(0, File(ctx.filesDir, "outbox").listFiles()!!.size)
    }

    @Test fun writtenHasDateTimeAndOffset() {
        assertEquals("2026-12-23 14:05 +02:00", Outbox.writtenText(1798027500000, ZoneId.of("Asia/Jerusalem")))
        assertEquals("2026-12-23 12:05 +00:00", Outbox.writtenText(1798027500000, ZoneId.of("UTC")))
    }

    @Test fun sameIdOnEveryTry() {
        Outbox.url = server.url
        server.reply = """{"ok":false,"message":"busy","retry":true}"""
        val r = pack()
        assertEquals(Outbox.Outcome.Kept(r.id, reached = true), Outbox.sendOrKeep(ctx, r))
        Outbox.flush(ctx); Outbox.flush(ctx)
        server.code = 500; Outbox.flush(ctx)
        server.code = 200; server.reply = "<html>Sign in to Wi-Fi</html>"; Outbox.flush(ctx)
        server.reply = ok; Outbox.flush(ctx)
        assertEquals(List(6) { r.id }, sentIds())
        assertTrue(Outbox.items(ctx).isEmpty())
    }

    @Test fun aFinalRefusalInTheFormIsNotKept() {
        Outbox.url = server.url
        server.reply = """{"ok":false,"message":"unknown app"}"""
        val o = Outbox.sendOrKeep(ctx, pack()) as Outbox.Outcome.Failed
        assertTrue(o.reason.contains("unknown app"))
        assertFalse(o.canRetry)
        assertTrue(Outbox.items(ctx).isEmpty())
        assertTrue(jobs().isEmpty())
    }

    @Test fun aKeptReportRefusedLaterStaysWithItsReason() {
        keepOne()
        Outbox.url = server.url
        server.reply = """{"ok":false,"message":"too large"}"""
        assertFalse("nothing waits any more", Outbox.flush(ctx))
        val item = Outbox.items(ctx).single()
        assertEquals(Outbox.State.REFUSED, item.state)
        assertTrue(item.reason.contains("too large"))
        Outbox.flush(ctx)
        assertEquals("not tried again", 1, server.bodies.size)
    }

    @Test fun stopsAfterTenAnswersButNotForBeingOffline() {
        val id = keepOne()
        repeat(15) { assertTrue(Outbox.flush(ctx)) }
        assertEquals(Outbox.State.WAITING, Outbox.items(ctx).single().state)
        Outbox.url = server.url; server.code = 503
        repeat(Outbox.MAX_TRIES + 3) { Outbox.flush(ctx) }
        assertEquals(Outbox.MAX_TRIES, server.bodies.size)
        assertEquals(Outbox.State.STOPPED, Outbox.items(ctx).single().state)
        server.code = 200
        assertEquals("Send now still works", Outbox.Outcome.Sent, Outbox.sendNow(ctx, id))
        assertTrue(Outbox.items(ctx).isEmpty())
    }

    @Test fun atMostFiveReportsAndNoneIsDropped() {
        val ids = (1..Outbox.MAX_REPORTS).map { keepOne("report $it") }
        val sixth = pack("one more")
        val o = Outbox.sendOrKeep(ctx, sixth) as Outbox.Outcome.Failed
        assertTrue(o.reason, o.reason.contains("5 reports"))
        assertTrue(o.canRetry)
        assertTrue("the mail app can still send it", sixth.zip.exists())
        assertEquals(ids.toSet(), Outbox.items(ctx).map { it.id }.toSet())
    }

    @Test fun atMostThirtyMegabytes() {
        val id = keepOne()
        java.io.RandomAccessFile(File(ctx.filesDir, "outbox/$id.zip"), "rw").use { it.setLength(Outbox.MAX_BYTES) }
        assertTrue((Outbox.sendOrKeep(ctx, pack()) as Outbox.Outcome.Failed).reason.contains("30 MB"))
        assertEquals(1, Outbox.items(ctx).size)
    }

    @Test fun afterFourteenDaysItIsOnlyShown() {
        val id = keepOne()
        edit(id) { put("created", System.currentTimeMillis() - Outbox.MAX_AGE_MS - 1000) }
        Outbox.url = server.url
        assertFalse(Outbox.flush(ctx))
        assertEquals(Outbox.Outcome.Gone, Outbox.sendNow(ctx, id))
        assertTrue(server.bodies.isEmpty())
        assertEquals(Outbox.State.EXPIRED, Outbox.items(ctx).single().state)
        Outbox.removeExpired(ctx, emptyList())
        assertEquals("not shown yet, so kept", 1, Outbox.items(ctx).size)
        Outbox.removeExpired(ctx, listOf(id))
        assertTrue(Outbox.items(ctx).isEmpty())
    }

    /** All state is on disk; a write cut short by a killed app leaves no half report. */
    @Test fun survivesARestartAndIgnoresHalfWrittenFiles() {
        val id = keepOne()
        val dir = File(ctx.filesDir, "outbox")
        File(dir, "${"a".repeat(32)}.zip").writeText("no json came")
        File(dir, "${"b".repeat(32)}.json.tmp").writeText("{")
        File(dir, "${"c".repeat(32)}.json").writeText("{\"created\":1}")
        assertEquals(listOf(id), Outbox.items(ctx).map { it.id })
        assertEquals(setOf("$id.json", "$id.zip"), dir.list()!!.toSet())
    }

    @Test fun oneJobThatNeedsANetworkOnlyWhileSomethingWaits() {
        Outbox.settle(ctx)
        assertTrue(jobs().isEmpty())
        val a = keepOne("a"); val b = keepOne("b")
        assertEquals(NetworkType.CONNECTED, jobs().single().constraints.requiredNetworkType)
        assertEquals(WorkInfo.State.ENQUEUED, jobs().single().state)
        Outbox.settle(ctx)
        assertEquals(1, jobs().size)
        Outbox.remove(ctx, a)
        assertEquals(1, jobs().size)
        Outbox.remove(ctx, b)
        assertTrue(jobs().isEmpty())
    }

    @Test fun theWorkerRetriesUntilNothingWaits() {
        fun run() = TestWorkerBuilder<OutboxWorker>(ctx, Executors.newSingleThreadExecutor()).build().doWork()
        keepOne()
        assertEquals(ListenableWorker.Result.retry(), run())
        Outbox.url = server.url
        assertEquals(ListenableWorker.Result.success(), run())
        assertEquals(1, server.bodies.size)
    }

    @Test fun mailingIsACopyAndTheKeptReportStays() {
        val id = keepOne()
        val r = Outbox.forMail(ctx, id)!!
        // cache/feedback is the one folder the FileProvider may hand out (feedback_paths.xml).
        assertEquals(File(ctx.cacheDir, "feedback"), r.zip.parentFile)
        assertTrue(r.zip.length() > 0)
        assertEquals(1, Outbox.items(ctx).size)
        assertNull(Outbox.forMail(ctx, "0".repeat(32)))
    }
}
