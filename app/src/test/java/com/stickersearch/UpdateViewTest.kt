package com.stickersearch

import android.content.Context
import android.content.Intent
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.stickersearch.UpdateDownload.State
import com.stickersearch.UpdateView.Button
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.File
import java.time.ZoneId

/** The words of the Updates card, the same in all of the developer's Android apps, and Update on the first screen. */
@RunWith(RobolectricTestRunner::class)
class UpdateViewTest {
    private val new = Updates.Release("1.4.0", 200, "ab".repeat(32), "• One\n• Two")
    private val time = 1798149900_000L   // 2026-12-24 22:05 UTC
    private fun view(newer: Updates.Release? = null, download: State = State.Idle, checking: Boolean = false, problem: String? = null, checked: Long? = time) =
        UpdateView.of("1.3.2", newer, download, checking, problem, checked, ZoneId.of("Asia/Jerusalem"))

    @After fun tearDown() { UpdateDownload.cancel() }

    @Test fun aNewVersionFromKnownToInstalled() {
        assertEquals(UpdateView("Version 1.4.0 is available", "You have 1.3.2", "• One\n• Two", Button.DOWNLOAD, arrow = true), view(new))
        assertEquals(UpdateView("Downloading version 1.4.0", percent = 62), view(new, State.Downloading(125, 200)))
        assertEquals(0, view(new, State.Downloading(0, 0)).percent)
        assertEquals(UpdateView("Version 1.4.0 is ready", "Android will ask you to install it.", button = Button.INSTALL), view(new, State.Ready(File("x"), new)))
        assertEquals(UpdateView("Couldn't download the update", "Why.", button = Button.RETRY_DOWNLOAD, releasePage = true), view(new, State.Failed("Why.")))
    }

    @Test fun nothingNewCheckingAndNoAnswer() {
        assertEquals(UpdateView("You have the newest version, 1.3.2", "Last checked: 25 Dec, 00:05", button = Button.CHECK), view())
        assertEquals(UpdateView("Checking for updates…"), view(checking = true))
        assertEquals(UpdateView("Not checked yet", "You have 1.3.2", button = Button.CHECK), view(checked = null))
        assertEquals(UpdateView("Couldn't check for updates", "Check the connection and try again.", button = Button.RETRY_CHECK), view(problem = "Check the connection and try again."))
        assertNull("an old failure doesn't hide a known version", view(new, problem = "x").percent)
        assertEquals("Version 1.4.0 is available", view(new, problem = "x").title)
    }

    @Test fun onlyTheWayForwardIsFilled() {
        assertEquals(setOf(Button.DOWNLOAD, Button.INSTALL), Button.entries.filter { it.filled }.toSet())
    }

    @Test fun updateOnTheFirstScreenStartsTheDownloadOnce() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        WorkManagerTestInitHelper.initializeTestWorkManager(ctx)
        shadowOf(ctx.packageManager).setCanRequestPackageInstalls(true)
        ctx.getSharedPreferences("updates", Context.MODE_PRIVATE).edit().clear()
            .putString("version", "99.1.0").putLong("size", 200).putString("sha256", "ab".repeat(32)).commit()
        FakeServer(code = 404).use { server ->
            UpdateDownload.source = { server.url }
            UpdateDownload.allowed = { it.host == "127.0.0.1" }
            fun open(now: Boolean) = Robolectric.buildActivity(SettingsActivity::class.java,
                Intent(ctx, SettingsActivity::class.java).putExtra(SettingsActivity.UPDATE_NOW, now)).setup()
            fun settle(until: () -> Boolean) {
                val end = System.currentTimeMillis() + 5_000
                while (!until() && System.currentTimeMillis() < end) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(20) }
            }
            UpdateDownload.cancel()
            open(false)
            repeat(20) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(25) }
            assertTrue("the gear alone downloads nothing", server.bodies.isEmpty())
            val c = open(true)
            settle { UpdateDownload.state is State.Failed }
            assertEquals("GitHub answered 404.", (UpdateDownload.state as State.Failed).reason)
            c.pause().resume(); c.recreate()
            shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(300)
            assertEquals(1, server.bodies.size)
            assertFalse(UpdateDownload.state is State.Downloading)
        }
    }
}
