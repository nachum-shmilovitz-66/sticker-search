package com.stickersearch

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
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
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** The new-version check, against a server on this machine. */
@RunWith(RobolectricTestRunner::class)
class UpdatesTest {
    private lateinit var ctx: Context
    private lateinit var server: FakeServer
    private val prefs get() = ctx.getSharedPreferences("updates", Context.MODE_PRIVATE)
    private val nm get() = ctx.getSystemService(NotificationManager::class.java)

    @Before fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        prefs.edit().clear().commit()
        WorkManagerTestInitHelper.initializeTestWorkManager(ctx)
        server = FakeServer(reply = """{"tag_name":"v99.1.0","html_url":"https://evil.example/"}""")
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
        assertEquals("https://github.com/nachum-shmilovitz-66/sticker-search/releases", Updates.pageUrl("../../evil"))
    }

    @Test fun asksOnceADayAndAfterAFailureOnceAnHour() {
        Updates.check(ctx); Updates.check(ctx)
        assertEquals(1, server.bodies.size)
        val now = System.currentTimeMillis()
        assertFalse(Updates.due(ctx, now + 23 * 3600_000L))
        assertTrue(Updates.due(ctx, now + 25 * 3600_000L))
        prefs.edit().clear().commit()
        server.code = 403
        Updates.check(ctx)
        assertNull(Updates.available(ctx))
        assertFalse(Updates.due(ctx, now + 30 * 60_000L))
        assertTrue(Updates.due(ctx, now + 2 * 3600_000L))
    }

    @Test fun badAnswersAreIgnored() {
        for (bad in listOf("<html>", "{}", """{"tag_name":"latest"}""", "")) {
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
        prefs.edit().putString("latest", "99.2.0").commit()
        assertEquals("99.2.0", Updates.forCard(ctx))
    }

    @Test fun oneNotificationPerVersionThatOpensGitHub() {
        Updates.check(ctx)
        Updates.notifyIfNew(ctx)
        val n = shadowOf(nm).allNotifications.single()
        val intent = shadowOf(n.contentIntent).savedIntent
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals(Updates.pageUrl("99.1.0"), intent.dataString)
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
        prefs.edit().putString("latest", "99.1.0").commit()
        Updates.setEnabled(ctx, false)
        assertTrue(jobs().isEmpty())
        Updates.check(ctx)
        assertTrue(server.bodies.isEmpty())
        assertNull(Updates.available(ctx))
    }
}
