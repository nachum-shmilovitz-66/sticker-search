package com.stickersearch

import android.content.Context
import android.content.res.Configuration
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** What changed shows once after an update, and never otherwise. */
@RunWith(RobolectricTestRunner::class)
class WhatChangedTest {
    private lateinit var ctx: Context
    private val all = listOf("1.10.0", "1.9.0", "1.3.0", "1.2.0").map { WhatChanged.Version(it, listOf("New in $it")) }
    private val updates get() = ctx.getSharedPreferences("updates", Context.MODE_PRIVATE)
    private val changed get() = ctx.getSharedPreferences("changed", Context.MODE_PRIVATE)
    private val ran get() = changed.getString("ran", null)

    /** The numbers shown at a start of [now], or null for no card. */
    private fun start(now: String, list: List<WhatChanged.Version> = all) = WhatChanged.atStart(ctx, now, list)?.versions?.map { it.number }

    @Before fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        for (n in listOf("changed", "updates")) ctx.getSharedPreferences(n, Context.MODE_PRIVATE).edit().clear().commit()
        ctx.filesDir.deleteRecursively(); ctx.filesDir.mkdirs()
        StickerStore.resetForTests()
        WorkManagerTestInitHelper.initializeTestWorkManager(ctx)
    }

    @After fun tearDown() = StickerStore.resetForTests()

    @Test fun showsOnceAfterAnUpdate() {
        WhatChanged.shown(ctx, "1.2.0")
        assertEquals(listOf("1.3.0"), start("1.3.0"))
        assertEquals("not seen yet, for example behind a question", listOf("1.3.0"), start("1.3.0"))
        assertEquals("1.2.0", WhatChanged.atStart(ctx, "1.3.0", all)!!.since)
        WhatChanged.shown(ctx, "1.3.0")
        assertNull("the second start", start("1.3.0"))
    }

    @Test fun skippedVersionsAreAllShownNewestFirst() {
        WhatChanged.shown(ctx, "1.2.0")
        assertEquals(listOf("1.10.0", "1.9.0", "1.3.0"), start("1.10.0"))
        assertEquals("never one newer than the app", listOf("1.9.0", "1.3.0"), start("1.9.0"))
        WhatChanged.shown(ctx, "1.9.0")
        assertEquals("1.10 is newer than 1.9", listOf("1.10.0"), start("1.10.0"))
    }

    @Test fun aFirstInstallShowsNothing() {
        assertNull(start("1.2.0"))
        updates.edit().putLong("tried", 1).commit()   // the app has looked for updates since
        assertNull("nor does its second start", start("1.2.0"))
        assertEquals(listOf("1.3.0"), start("1.3.0"))
    }

    @Test fun aFirstInstallIsKnownThroughTheActivity() {
        val server = FakeServer(reply = "{}")
        Updates.url = server.url
        try {
            Robolectric.buildActivity(MainActivity::class.java).setup()
            assertEquals(Updates.installed(ctx), ran)
        } finally { server.close() }
    }

    @Test fun anUnknownEarlierVersionShowsOnlyTheRunningOne() {
        updates.edit().putLong("tried", 1).commit()
        assertEquals(listOf("1.9.0"), start("1.9.0"))
        assertNull(WhatChanged.atStart(ctx, "1.9.0", all)!!.since)
        updates.edit().clear().commit()
        StickerStore.add(ctx, "RIFF0000WEBPVP8 a".toByteArray(), false, "webp")
        assertEquals("known by its stickers", listOf("1.9.0"), start("1.9.0"))
    }

    @Test fun anOlderVersionShowsNothing() {
        WhatChanged.shown(ctx, "1.10.0")
        assertNull(start("1.9.0"))
        assertEquals("1.9.0", ran)
    }

    @Test fun noLinesShowNothing() {
        WhatChanged.shown(ctx, "1.10.0")
        assertNull("a version that isn't in the list", start("1.11.0"))
        assertEquals("1.11.0", ran)
        assertNull(start("1.12.0", listOf(WhatChanged.Version("1.12.0", emptyList()))))
        assertEquals("1.12.0", ran)
    }

    @Test fun turningThePhoneKeepsTheCard() {
        val v = WhatChanged.VERSIONS.first().number
        assertEquals(v, WhatChanged.again("0.6.3", listOf(v))!!.versions.single().number)
        assertNull("after OK", WhatChanged.again(null, emptyList()))
    }

    @Test fun theListIsRightForThisVersion() {
        val list = WhatChanged.VERSIONS
        assertEquals("Add this version to WhatChanged", Updates.installed(ctx), list.first().number)
        assertTrue("newest first", list.zipWithNext().all { (a, b) -> Updates.isNewer(a.number, b.number) })
        for (v in list) {
            assertTrue(v.number, v.lines.size in 1..5)
            assertTrue(v.number, v.lines.all { it.isNotBlank() && "://" !in it && it.length <= 140 })
        }
    }

    @Test fun theChosenThemeIsUsedAndTheFontSizeStays() {
        val server = FakeServer(reply = "{}"); Updates.url = server.url
        try {
            fun config(t: AppTheme): Configuration {
                AppTheme.set(ctx, t)
                return Robolectric.buildActivity(SettingsActivity::class.java).setup().get().resources.configuration
            }
            fun night(c: Configuration) = c.uiMode and Configuration.UI_MODE_NIGHT_MASK
            RuntimeEnvironment.setFontScale(1.3f)
            assertEquals(Configuration.UI_MODE_NIGHT_NO, night(config(AppTheme.SYSTEM)))
            assertEquals(Configuration.UI_MODE_NIGHT_YES, night(config(AppTheme.DARK)))
            assertEquals(1.3f, config(AppTheme.DARK).fontScale)
            RuntimeEnvironment.setQualifiers("+night")
            assertEquals(Configuration.UI_MODE_NIGHT_YES, night(config(AppTheme.SYSTEM)))
            assertEquals(Configuration.UI_MODE_NIGHT_NO, night(config(AppTheme.LIGHT)))
        } finally { server.close(); AppTheme.set(ctx, AppTheme.SYSTEM) }
    }
}
