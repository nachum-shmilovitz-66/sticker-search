package com.stickersearch

import android.content.Context
import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread
import java.util.Date
import java.util.zip.ZipFile

/** Send Feedback: the progress texts, the zip, the request and the service's answers. */
@RunWith(RobolectricTestRunner::class)
class FeedbackTest {
    private lateinit var ctx: Context
    private var server: ServerSocket? = null

    @Before fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        ctx.filesDir.deleteRecursively(); ctx.filesDir.mkdirs()
        ctx.cacheDir.deleteRecursively(); ctx.cacheDir.mkdirs()
    }

    @After fun tearDown() { server?.close() }

    @Test fun sizeIsKbUnderOneMbAndOneDecimalAbove() {
        assertEquals("1 KB", Feedback.sizeText(10))
        assertEquals("820 KB", Feedback.sizeText(820L * 1024))
        assertEquals("1023 KB", Feedback.sizeText(1023L * 1024))
        assertEquals("1.0 MB", Feedback.sizeText(1024L * 1024))
        assertEquals("1.2 MB", Feedback.sizeText((1.2 * 1024 * 1024).toLong()))
        assertEquals("15.5 MB", Feedback.sizeText((15.5 * 1024 * 1024).toLong()))
    }

    @Test fun progressTexts() {
        assertEquals("Step 1 of 2: Packing your report…", Feedback.stepText(1, 2, Feedback.PACKING))
        assertEquals("Step 2 of 2: Uploading 1.2 MB to the developer…",
            Feedback.stepText(2, 2, Feedback.uploadingText((1.2 * 1024 * 1024).toLong())))
        assertEquals("3 s", Feedback.elapsedText(3, uploading = false))
        assertEquals("12 s so far. On a slow connection this can take up to a minute.", Feedback.elapsedText(12, uploading = true))
    }

    @Test fun zipNamesNeverCollide() {
        val now = Date(0)
        val first = Feedback.zipName(now) { false }
        assertTrue(first, Regex("Sticker-Search-feedback-\\d{8}-\\d{6}\\.zip").matches(first))
        val taken = mutableSetOf(first)
        val second = Feedback.zipName(now) { it in taken }.also { taken += it }
        val third = Feedback.zipName(now) { it in taken }
        assertEquals(first.removeSuffix(".zip") + "-2.zip", second)
        assertEquals(first.removeSuffix(".zip") + "-3.zip", third)
    }

    @Test fun longMessageIsCutInTheBodyButWholeInTheZip() {
        val long = "x".repeat(2000)
        val body = Feedback.body(long, "a.zip", "Application: Sticker Search 0.4.0 (Android)")
        assertTrue(body.startsWith("x".repeat(1500) + "… (the whole message is in the attached zip)"))
        assertTrue(body.contains("\n\nAttached: a.zip\n\n—\nApplication: Sticker Search 0.4.0 (Android)"))

        val r = Feedback.pack(ctx, "0.4.0", "Idea", long, null)
        ZipFile(r.zip).use { z ->
            assertEquals(long, z.getInputStream(z.getEntry("message.txt")).readBytes().decodeToString())
            assertTrue(z.getInputStream(z.getEntry("info.txt")).readBytes().decodeToString().contains("Category: Idea"))
            assertEquals(null, z.getEntry("screenshot.png"))
        }
        assertEquals("Sticker Search feedback (0.4.0, Android)", r.subject)
    }

    @Test fun screenshotGoesInTheZipWhenTicked() {
        val shot = Bitmap.createBitmap(20, 20, Bitmap.Config.ARGB_8888)
        val r = Feedback.pack(ctx, "0.4.0", "Problem", "hi", shot)
        ZipFile(r.zip).use { z -> assertTrue(z.getEntry("screenshot.png") != null) }
    }

    @Test fun payloadHasEveryFieldTheServiceReads() {
        val r = Feedback.pack(ctx, "0.4.0", "Problem", "it broke \"badly\"\nreally", null)
        val j = JSONObject(Feedback.payload(r))
        assertEquals("shmilovitz-feedback-v1", j.getString("key"))
        assertEquals("Sticker Search", j.getString("app"))
        assertEquals(r.subject, j.getString("subject"))
        assertEquals(r.body, j.getString("body"))
        assertEquals(r.zipName, j.getString("zipName"))
        assertTrue(j.getString("zipBase64").isNotEmpty())
    }

    @Test fun sendsToTheCloudflareServiceWithItsZipLimit() {
        assertEquals("https://app-feedback.yuval-portfolio.workers.dev/feedback", Feedback.SERVICE_URL)
        assertEquals(12L * 1024 * 1024, Feedback.MAX_ZIP)
    }

    @Test fun oldReportZipsAreCleanedUp() {
        val r = Feedback.pack(ctx, "0.4.1", "Problem", "hi", null)
        Feedback.cleanup(ctx)
        assertTrue("a fresh zip stays for the mail app", r.zip.exists())
        r.zip.setLastModified(System.currentTimeMillis() - 2 * 3600_000)
        Feedback.cleanup(ctx)
        assertFalse(r.zip.exists())
    }

    @Test fun infoHasOneMachineLineOfAtMost100Characters() {
        val info = Feedback.info(ctx, "0.4.2", "Problem")
        val lines = info.lines().filter { it.startsWith("Machine: ") }
        assertEquals(1, lines.size)
        assertTrue(lines.single().length > "Machine: ".length)

        android.provider.Settings.Global.putString(ctx.contentResolver, android.provider.Settings.Global.DEVICE_NAME,
            "Pixel\nof\tNachum " + "x".repeat(200))
        val name = Feedback.machineName(ctx)
        assertTrue(name, name.startsWith("Pixel of Nachum"))
        assertFalse(name.any { it.isISOControl() })
        assertTrue(name.length <= 100)
        val again = Feedback.info(ctx, "0.4.2", "Problem").lines().filter { it.startsWith("Machine: ") }
        assertEquals(listOf("Machine: $name"), again)
        val r = Feedback.pack(ctx, "0.4.2", "Problem", "hi", null)
        assertTrue(r.body.contains("\nMachine: $name\n"))
        ZipFile(r.zip).use { z -> assertTrue(z.getInputStream(z.getEntry("info.txt")).readBytes().decodeToString().contains("Machine: $name")) }
    }

    @Test fun machineNameFallsBackToMakerAndModel() {
        android.provider.Settings.Global.putString(ctx.contentResolver, android.provider.Settings.Global.DEVICE_NAME, null)
        assertEquals(Feedback.oneLine("${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}"), Feedback.machineName(ctx))
    }

    @Test fun contactIsSentOnlyWhenTypedTrimmedAndCut() {
        val none = Feedback.pack(ctx, "0.4.2", "Problem", "hi", null)
        assertFalse(JSONObject(Feedback.payload(none)).has("contact"))
        val blank = Feedback.pack(ctx, "0.4.2", "Problem", "hi", null, "   ")
        assertFalse(JSONObject(Feedback.payload(blank)).has("contact"))
        val typed = Feedback.pack(ctx, "0.4.2", "Problem", "hi", null, "  dana@example.com \n")
        assertEquals("dana@example.com", JSONObject(Feedback.payload(typed)).getString("contact"))
        val long = Feedback.pack(ctx, "0.4.2", "Problem", "hi", null, "a".repeat(150))
        assertEquals("a".repeat(100), JSONObject(Feedback.payload(long)).getString("contact"))
        // The contact is a hint for the service only: never in the email body or the zip.
        assertFalse(typed.body.contains("dana@example.com"))
    }

    @Test fun contactIsRememberedAndAnEmptyFieldForgetsIt() {
        assertEquals("", Feedback.savedContact(ctx))
        Feedback.saveContact(ctx, "  Dana Levi ")
        assertEquals("Dana Levi", Feedback.savedContact(ctx))
        // Survives a reload of the settings file (a new process reads it from disk).
        val prefs = ctx.getSharedPreferences(StickerKeyboardService.PREFS, Context.MODE_PRIVATE)
        assertEquals("Dana Levi", prefs.getString("feedback_contact", null))
        Feedback.saveContact(ctx, "   ")
        assertEquals("", Feedback.savedContact(ctx))
        assertFalse(prefs.contains("feedback_contact"))
    }

    @Test fun impactIsSentOnlyWhenChosenAndOnlyAsAKnownValue() {
        assertEquals(listOf("blocked", "annoying", "idea"), Feedback.IMPACTS.map { it.second })
        assertEquals(listOf("Can't work", "Annoying", "Just an idea"), Feedback.IMPACTS.map { it.first })
        for (v in listOf("blocked", "annoying", "idea")) {
            val j = JSONObject(Feedback.payload(Feedback.pack(ctx, "0.5.1", "Problem", "hi", null, impact = v)))
            assertEquals(v, j.getString("impact"))
        }
        for (v in listOf("", "urgent", "Blocked")) {
            val j = JSONObject(Feedback.payload(Feedback.pack(ctx, "0.5.1", "Problem", "hi", null, impact = v)))
            assertFalse("impact sent for '$v'", j.has("impact"))
        }
    }

    @Test fun repliesOtherThanOkTrueAreFailures() {
        Feedback.parseReply("""{"ok":true,"message":"sent"}""")
        for (bad in listOf("""{"ok":false,"message":"unknown app"}""", "<html>error</html>", "", null, "{}", """{"ok":"true"}""")) {
            try { Feedback.parseReply(bad); fail("accepted $bad") } catch (_: Feedback.SendException) {}
        }
    }

    /** Final only when our own JSON says no without asking for a retry; a stranger's page is tried again. */
    @Test fun onlyOurOwnRefusalIsFinal() {
        fun failure(body: String?) = try { Feedback.parseReply(body); null } catch (e: Feedback.SendException) { e }!!
        assertTrue(failure("""{"ok":false,"message":"too large"}""").final)
        failure("""{"ok":false,"message":"busy","retry":true}""").let { assertFalse(it.final); assertTrue(it.busy) }
        for (page in listOf("<html>Sign in to Wi-Fi</html>", "{}", """{"error":"x"}""", null)) assertFalse(failure(page).final)
    }

    @Test fun everyReportHasItsOwnRandomId() {
        val ids = (1..50).map { Feedback.newId() }
        assertTrue(ids.all { Regex("[0-9a-f]{32}").matches(it) })
        assertEquals(50, ids.toSet().size)
        val r = Feedback.pack(ctx, "0.6.0", "Problem", "hi", null)
        assertEquals(r.id, JSONObject(Feedback.payload(r)).getString("id"))
        assertFalse(r.body.contains(r.id))
    }

    /** A one-route HTTP server on localhost (the JDK's HttpServer isn't on Android's classpath). */
    private fun serve(code: Int, reply: String, location: String? = null): String {
        val s = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        server = s
        thread(isDaemon = true) {
            while (!s.isClosed) {
                val c = runCatching { s.accept() }.getOrNull() ?: break
                c.use {
                    val input = it.getInputStream().buffered()
                    var length = 0
                    while (true) {
                        val line = StringBuilder()
                        while (true) { val b = input.read(); if (b < 0 || b == '\n'.code) break; if (b != '\r'.code) line.append(b.toChar()) }
                        if (line.isEmpty()) break
                        if (line.startsWith("Content-Length:", ignoreCase = true)) length = line.toString().substringAfter(':').trim().toInt()
                    }
                    repeat(length) { input.read() }
                    val b = reply.toByteArray()
                    val head = "HTTP/1.1 $code X\r\nContent-Length: ${b.size}\r\nConnection: close\r\n" +
                        (location?.let { l -> "Location: $l\r\n" } ?: "") + "\r\n"
                    it.getOutputStream().apply { write(head.toByteArray()); write(b); flush() }
                }
            }
        }
        return "http://127.0.0.1:${s.localPort}/exec"
    }

    @Test fun sendSucceedsOnOkAndFailsOtherwise() {
        val r = Feedback.pack(ctx, "0.4.0", "Problem", "hi", null)
        Feedback.send(r, serve(200, """{"ok":true,"message":"sent"}"""))
        server?.close()
        try { Feedback.send(r, serve(200, """{"ok":false,"message":"unknown app"}""")); fail() }
        catch (e: Feedback.SendException) { assertTrue(e.message!!.contains("unknown app")) }
        server?.close()
        try { Feedback.send(r, serve(500, "oops")); fail() } catch (_: Feedback.SendException) {}
        server?.close()
        // The service never redirects: a redirect is a failure and is not followed, wherever it points.
        for (to in listOf("https://evil.example/steal", "https://script.googleusercontent.com/macros/echo")) {
            try { Feedback.send(r, serve(302, "", to)); fail() }
            catch (e: Feedback.SendException) { assertTrue(e.message!!.contains("302")) }
            server?.close()
        }
        try { Feedback.send(r, ""); fail() } catch (_: Feedback.SendException) {}
    }

    @Test fun mailFallbackAttachesTheZip() {
        val r = Feedback.pack(ctx, "0.4.0", "Problem", "hi", null)
        val chooser = Feedback.mailIntent(ctx, r)
        @Suppress("DEPRECATION")
        val inner = chooser.getParcelableExtra<android.content.Intent>(android.content.Intent.EXTRA_INTENT)!!
        assertEquals("application/zip", inner.type)
        assertEquals(Feedback.TO, inner.getStringArrayExtra(android.content.Intent.EXTRA_EMAIL)!!.single())
        @Suppress("DEPRECATION")
        val uri = inner.getParcelableExtra<android.net.Uri>(android.content.Intent.EXTRA_STREAM)!!
        assertEquals("com.stickersearch.feedback", uri.authority)
    }
}
