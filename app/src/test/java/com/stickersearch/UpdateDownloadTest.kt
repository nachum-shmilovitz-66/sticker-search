package com.stickersearch

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.stickersearch.ApkCheck.Problem
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.net.URL
import java.security.MessageDigest

/** Downloading an update and every check before Android is asked, against a server on this machine. */
@RunWith(RobolectricTestRunner::class)
class UpdateDownloadTest {
    private lateinit var ctx: Context
    private lateinit var server: FakeServer
    private val apk = ByteArray(200_000) { (it * 7).toByte() }
    private val sha = MessageDigest.getInstance("SHA-256").digest(apk).joinToString("") { "%02x".format(it) }
    private val release = Updates.Release("9.0.0", apk.size.toLong(), sha, "")
    private val mine = PackageFacts("com.stickersearch", "0.6.0", 17, setOf("key"))
    private val good = PackageFacts("com.stickersearch", "9.0.0", 18, setOf("key"))
    private val folder get() = File(ctx.cacheDir, "updates")

    @Before fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        server = FakeServer().apply { bytes = apk }
        UpdateDownload.cancel()
        UpdateDownload.cleanup(ctx)
        UpdateDownload.source = { server.url }
        UpdateDownload.allowed = { it.host == "127.0.0.1" }
        UpdateDownload.check = { _, f, r -> ApkCheck.problem(f, r, mine) { good } }
    }

    @After fun tearDown() { server.close(); UpdateDownload.cancel() }

    private fun run(r: Updates.Release = release): UpdateDownload.State {
        UpdateDownload.start(ctx, r)!!.join(20_000)
        return UpdateDownload.state
    }
    private fun failure(r: Updates.Release = release) = (run(r) as UpdateDownload.State.Failed).reason

    @Test fun aGoodDownloadIsReadyAndSharedReadOnlyWithTheInstaller() {
        val ready = run() as UpdateDownload.State.Ready
        assertArrayEquals(apk, ready.file.readBytes())
        assertEquals(folder, ready.file.parentFile)
        UpdateDownload.cleanup(ctx)
        assertTrue("kept while it waits for the install", ready.file.exists())
    }

    @Test fun everythingWrongIsRefusedAndDeleted() {
        assertEquals(Problem.WRONG_SIZE.text, failure(Updates.Release("9.0.0", apk.size + 1L, sha, "")))
        assertEquals(Problem.WRONG_SIZE.text, failure(Updates.Release("9.0.0", apk.size - 1L, sha, "")))
        assertEquals(Problem.WRONG_DIGEST.text, failure(Updates.Release("9.0.0", apk.size.toLong(), "0".repeat(64), "")))
        val asked = server.bodies.size
        assertEquals(Problem.NO_DIGEST.text, failure(Updates.Release("9.0.0", apk.size.toLong(), null, "")))
        assertEquals("not even downloaded", asked, server.bodies.size)
        server.code = 404
        assertTrue(failure().contains("404"))
        assertEquals(0, folder.listFiles()!!.size)
    }

    @Test fun packageSignerVersionAndDowngradeAreChecked() {
        val f = File(ctx.cacheDir, "x.apk").apply { writeBytes(apk) }
        fun p(facts: PackageFacts?) = ApkCheck.problem(f, release, mine) { facts }
        assertNull(p(good))
        assertEquals(Problem.UNREADABLE, p(null))
        assertEquals(Problem.WRONG_PACKAGE, p(good.copy(packageName = "com.evil")))
        assertEquals(Problem.OTHER_SIGNER, p(good.copy(signers = setOf("other"))))
        assertEquals(Problem.OTHER_SIGNER, p(good.copy(signers = setOf("key", "other"))))
        assertEquals(Problem.UNREADABLE, p(good.copy(signers = emptySet())))
        assertEquals(Problem.WRONG_VERSION, p(good.copy(versionName = "8.0.0")))
        assertEquals(Problem.DOWNGRADE, p(good.copy(versionCode = 17)))
        assertEquals(Problem.DOWNGRADE, p(good.copy(versionCode = 3)))
    }

    @Test fun onlyGitHubsOwnHostsOverHttps() {
        for (ok in listOf("https://github.com/a/b", "https://release-assets.githubusercontent.com/x?sig=1", "https://objects.githubusercontent.com:443/x"))
            assertTrue(ok, UpdateDownload.isGitHub(URL(ok)))
        for (bad in listOf("http://github.com/a", "https://github.com.evil.example/a", "https://evil.example/github.com", "https://github.com@evil.example/",
            "https://x@github.com/", "https://github.com:8443/", "https://raw.githubusercontent.com/x"))
            assertFalse(bad, UpdateDownload.isGitHub(URL(bad)))
        assertTrue(UpdateDownload.isGitHub(URL(Updates.apkUrl("9.0.0"))))
    }

    @Test fun aRedirectIsFollowedOnlyToAnAllowedHost() {
        val first = FakeServer(code = 302, headers = "Location: ${server.url}\r\n")
        UpdateDownload.source = { first.url }
        assertTrue(run() is UpdateDownload.State.Ready)
        UpdateDownload.cancel()
        first.headers = "Location: https://evil.example/x.apk\r\n"
        assertTrue(failure().contains("unexpected address"))
        first.headers = "Location: ${first.url}\r\n"
        assertTrue(failure().contains("redirected too often"))
        first.close()
    }

    @Test fun cancelGoesBackToTheButtonAndLeavesNoFile() {
        val t = UpdateDownload.start(ctx, release)!!
        UpdateDownload.cancel()
        t.join(20_000)
        assertEquals(UpdateDownload.State.Idle, UpdateDownload.state)
        assertEquals(0, folder.listFiles().orEmpty().size)
    }

    @Test fun oldDownloadsAreRemovedAtStart() {
        folder.mkdirs(); File(folder, "old.apk").writeText("x")
        UpdateDownload.cleanup(ctx)
        assertEquals(0, folder.listFiles()!!.size)
    }

    @Test fun theFileProviderSharesTheUpdatesFolder() {
        val paths = ctx.resources.getXml(R.xml.feedback_paths)
        val shared = mutableListOf<String>()
        while (paths.next() != org.xmlpull.v1.XmlPullParser.END_DOCUMENT)
            if (paths.eventType == org.xmlpull.v1.XmlPullParser.START_TAG && paths.name != "paths") shared += paths.name + ":" + paths.getAttributeValue(null, "path")
        assertEquals(listOf("cache-path:feedback/", "cache-path:updates/"), shared)
    }
}
