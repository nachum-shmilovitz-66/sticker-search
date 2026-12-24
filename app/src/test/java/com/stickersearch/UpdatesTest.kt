package com.stickersearch

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** The new-version check, against a server on this machine. */
@RunWith(RobolectricTestRunner::class)
class UpdatesTest {
    private lateinit var ctx: Context
    private lateinit var server: FakeServer
    private val prefs get() = ctx.getSharedPreferences("updates", Context.MODE_PRIVATE)
    private val nm get() = ctx.getSystemService(NotificationManager::class.java)

    private val sha = "ab".repeat(32)
    private fun answer(v: String, asset: String = "sticker-search-$v.apk", digest: String = "sha256:$sha") =
        """{"tag_name":"v$v","html_url":"https://evil.example/","body":"**Title**\n\n- First **thing**\n- Second\n\nEnd",
           "assets":[{"name":"other.zip","size":1},{"name":"$asset","size":123,"digest":"$digest","browser_download_url":"https://evil.example/x.apk"}]}"""

    @Before fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        prefs.edit().clear().commit()
        WorkManagerTestInitHelper.initializeTestWorkManager(ctx)
        server = FakeServer(reply = answer("99.1.0"))
        Updates.url = server.url
        shadowOf(ctx as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    @After fun tearDown() { server.close() }

    @Test fun versionsCompareAsNumbers() {
        assertTrue(Updates.isNewer("v0.10.0", "0.9.9"))
        assertTrue(Updates.isNewer("0.6.0", "0.5.1"))
        assertTrue(Updates.isNewer("1.0.0", "0.99.99"))
        for ((a, b) in listOf("0.5.1" to "0.5.1", "0.5.0" to "0.5.1", "0.4.9" to "0.5.0", "" to "0.5.1", "1.0" to "0.5.1", "1.0.0/../x" to "0.5.1", "99.0.0" to ""))
            assertFalse("$a > $b", Updates.isNewer(a, b))
    }

    @Test fun theLinkIsOursWhateverTheAnswerSays() {
        Updates.check(ctx)
        val v = Updates.available(ctx)!!
        assertEquals("99.1.0", v)
        assertEquals("https://github.com/nachum-shmilovitz-66/sticker-search/releases/tag/v99.1.0", Updates.pageUrl(v))
        assertEquals("https://github.com/nachum-shmilovitz-66/sticker-search/releases/download/v99.1.0/sticker-search-99.1.0.apk", Updates.apkUrl(v))
        assertEquals("https://github.com/nachum-shmilovitz-66/sticker-search/releases", Updates.pageUrl("../../evil"))
    }

    @Test fun asksAtEveryStartAndOtherwiseOnceAnHour() {
        Updates.check(ctx, start = true); Updates.check(ctx)
        assertEquals("coming back right away doesn't ask again", 1, server.bodies.size)
        server.reply = answer("99.2.0")
        Updates.check(ctx, start = true)
        assertEquals(2, server.bodies.size)
        assertEquals("99.2.0", Updates.available(ctx))
        for (code in listOf(200, 500)) {   // the same after an answer and after a failure
            server.code = code
            Updates.check(ctx, start = true)
            val now = System.currentTimeMillis()
            assertFalse(Updates.due(ctx, now = now + 30 * 60_000L))
            assertTrue(Updates.due(ctx, now = now + 61 * 60_000L))
            assertTrue("a clock set back", Updates.due(ctx, now = now - 3600_000L))
        }
    }

    /** Through the activity itself: opening asks, turning the phone or coming back doesn't. */
    @Test fun openingTheAppAsksAndTurningItDoesNot() {
        fun asked(n: Int) {
            val end = System.currentTimeMillis() + 5_000
            while (server.bodies.size < n && System.currentTimeMillis() < end) Thread.sleep(20)
            Thread.sleep(200)
            assertEquals(n, server.bodies.size)
        }
        val first = Robolectric.buildActivity(MainActivity::class.java).setup(); asked(1)
        first.pause().resume(); asked(1)
        first.recreate(); asked(1)
        first.pause().stop().destroy()
        Robolectric.buildActivity(MainActivity::class.java).setup(); asked(2)
    }

    @Test fun aStartWaitsUntilTheTimeGitHubGave() {
        val reset = System.currentTimeMillis() / 1000 + 600
        server.code = 403; server.headers = "X-RateLimit-Remaining: 0\r\nX-RateLimit-Reset: $reset\r\n"
        Updates.check(ctx, start = true); Updates.check(ctx, start = true)
        assertEquals(1, server.bodies.size)
        assertFalse(Updates.due(ctx, start = true, now = reset * 1000 - 1))
        assertTrue(Updates.due(ctx, start = true, now = reset * 1000))
        assertTrue("a clock set far back", Updates.due(ctx, start = true, now = reset * 1000 - 3 * 24 * 3600_000L))
        server.code = 429; server.headers = ""   // no time given: an hour
        Updates.check(ctx, force = true)
        val now = System.currentTimeMillis()
        assertFalse(Updates.due(ctx, start = true, now = now + 50 * 60_000L))
        assertTrue(Updates.due(ctx, start = true, now = now + 61 * 60_000L))
        server.code = 200
        assertNull(Updates.check(ctx, force = true))
        assertTrue("an answer ends the wait", Updates.due(ctx, start = true))
    }

    @Test fun badAnswersAreIgnored() {
        for (bad in listOf("<html>", "{}", """{"tag_name":"latest"}""", "", """{"tag_name":"v99.1.0"}""", answer("99.1.0", asset = "app-debug.apk"))) {
            prefs.edit().clear().commit()
            server.reply = bad
            Updates.check(ctx)
            assertNull(bad, Updates.available(ctx))
        }
    }

    @Test fun laterHidesTheCardForThatVersionOnly() {
        Updates.check(ctx)
        assertEquals("99.1.0", Updates.forCard(ctx))
        Updates.later(ctx, "99.1.0")
        assertNull(Updates.forCard(ctx))
        assertEquals("About still shows it", "99.1.0", Updates.available(ctx))
        server.reply = answer("99.2.0"); assertNull(Updates.check(ctx, force = true))
        assertEquals("99.2.0", Updates.forCard(ctx))
    }

    @Test fun oneNotificationPerVersionThatOpensSettings() {
        Updates.check(ctx)
        Updates.notifyIfNew(ctx)
        val n = shadowOf(nm).allNotifications.single()
        assertEquals(SettingsActivity::class.java.name, shadowOf(n.contentIntent).savedIntents.last().component!!.className)
        nm.cancelAll()
        Updates.notifyIfNew(ctx)
        assertTrue(shadowOf(nm).allNotifications.isEmpty())
    }

    @Test fun noNotificationWithoutPermission() {
        shadowOf(ctx as Application).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        Updates.check(ctx)
        Updates.notifyIfNew(ctx)
        assertTrue(shadowOf(nm).allNotifications.isEmpty())
        assertTrue("asked once", Updates.shouldAskPermission(ctx))
        assertFalse(Updates.shouldAskPermission(ctx))
    }

    @Test fun offMeansNoRequestNoCardNoJob() {
        fun jobs() = WorkManager.getInstance(ctx).getWorkInfosForUniqueWork(Updates.WORK).get().filter { !it.state.isFinished }
        Updates.schedule(ctx); Updates.schedule(ctx)
        assertEquals(1, jobs().size)
        prefs.edit().putString("version", "99.1.0").commit()
        prefs.edit().clear().commit()
        Updates.setEnabled(ctx, false)
        assertTrue(jobs().isEmpty())
        Updates.check(ctx); Updates.check(ctx, start = true)
        assertTrue(server.bodies.isEmpty())
        assertNull(Updates.available(ctx))
        assertNull("Check now still works", Updates.check(ctx, force = true))
        assertEquals("99.1.0", Updates.newer(ctx)!!.version)
        assertEquals("the dot shows what the user found", "99.1.0", Updates.available(ctx))
        Updates.notifyIfNew(ctx)
        assertTrue("but no notification", shadowOf(nm).allNotifications.isEmpty())
    }

    @Test fun theReleaseHasTheFilesSizeDigestAndShortNotes() {
        val r = Updates.release(answer("99.1.0"))
        assertEquals(123L, r.size)
        assertEquals(sha, r.sha256)
        assertEquals("• First thing\n• Second", r.notes)
        assertNull(Updates.release(answer("99.1.0", digest = "md5:1")).sha256)
        assertEquals("• See the page\n• b\n• c\n• d\n• e", Updates.shortNotes("- See [the page](https://x.example/a)\n- https://x.example\n- `b`\n- c\n- d\n- e\n- f\n| file | size |"))
    }

    @Test fun theTimeToTryAgainComesFromGitHub() {
        val now = 1798057842_000L
        assertEquals(now + 90_000, Updates.retryAt("90", "1798058073", now))
        assertEquals(1798058073_000L, Updates.retryAt(null, "1798058073", now))
        for (bad in listOf(null, "", "soon", "-5", "1", "99999999999999999")) assertNull(bad, Updates.retryAt(null, bad, now))
        val utc = java.time.ZoneId.of("UTC")
        assertTrue(Updates.busyText(1798058073_000L, utc).endsWith("Try again at 20:35."))   // 20:34:33, rounded up
        assertTrue(Updates.busyText(null, utc).endsWith("Try again later."))
    }

    /** The dot follows [Updates.available]: only installing the newest version takes it away. */
    @Test fun theDotStaysAfterAFailedCheckAndARestartAndGoesWithTheUpdate() {
        Updates.check(ctx)
        server.code = 500
        assertTrue(Updates.check(ctx, force = true)!!.startsWith("Check the connection"))
        assertEquals("99.1.0", Updates.available(ctx))
        // A new process reads the same file; everything the dot needs is in it.
        assertEquals(setOf("tried", "answered", "version", "size", "sha256", "notes"), prefs.all.keys)
        shadowOf(ctx.packageManager).getInternalMutablePackageInfo(ctx.packageName).versionName = "99.1.0"
        assertNull(Updates.available(ctx))
    }

    @Test fun tooManyQuestionsIsSaidAndIsNotUpToDate() {
        val reset = System.currentTimeMillis() / 1000 + 600
        server.code = 403; server.headers = "X-RateLimit-Remaining: 0\r\nX-RateLimit-Reset: $reset\r\n"
        assertEquals(Updates.busyText(reset * 1000), Updates.check(ctx))
        assertNull(Updates.lastAnswer(ctx))
    }
}
