package com.stickersearch

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import androidx.core.content.pm.PackageInfoCompat
import java.io.File
import java.security.MessageDigest
import java.util.Locale

/** The installed app or an APK file, as Android reads it. [signers] are SHA-256 digests of its certificates. */
data class PackageFacts(val packageName: String, val versionName: String, val versionCode: Long, val signers: Set<String>)

/** Every check between a downloaded update and Android's own install question. */
object ApkCheck {
    enum class Problem(val text: String) {
        WRONG_SIZE("The download isn't complete."),
        NO_DIGEST("GitHub gives no checksum for this file, so it can't be checked."),
        WRONG_DIGEST("The downloaded file isn't the one that was published."),
        UNREADABLE("Android can't read the downloaded file."),
        WRONG_PACKAGE("The downloaded file is another app."),
        WRONG_VERSION("The downloaded file is another version than announced."),
        OTHER_SIGNER("The downloaded file isn't signed by this app's developer."),
        DOWNGRADE("The downloaded file isn't newer than the installed app."),
    }

    /** Null when everything fits. [read] is only called once the bytes are the ones GitHub announced. */
    fun problem(file: File, release: Updates.Release, installed: PackageFacts, read: (File) -> PackageFacts?): Problem? {
        if (file.length() != release.size) return Problem.WRONG_SIZE
        val expected = release.sha256 ?: return Problem.NO_DIGEST
        if (sha256(file) != expected) return Problem.WRONG_DIGEST
        val apk = read(file) ?: return Problem.UNREADABLE
        return when {
            apk.packageName != installed.packageName -> Problem.WRONG_PACKAGE
            apk.signers.isEmpty() -> Problem.UNREADABLE
            apk.signers != installed.signers -> Problem.OTHER_SIGNER
            Updates.parse(apk.versionName) != Updates.parse(release.version) -> Problem.WRONG_VERSION
            apk.versionCode <= installed.versionCode -> Problem.DOWNGRADE
            else -> null
        }
    }

    fun problem(ctx: Context, file: File, release: Updates.Release): Problem? =
        problem(file, release, installed(ctx)) { archive(ctx, it) }

    fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) { val n = input.read(buffer); if (n < 0) break; digest.update(buffer, 0, n) }
        }
        return hex(digest.digest())
    }

    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(Locale.US, it.toInt() and 0xff) }

    private fun installed(ctx: Context) = facts(ctx.packageManager.getPackageInfo(ctx.packageName, PackageManager.GET_SIGNING_CERTIFICATES))

    @Suppress("DEPRECATION") // Android 9 leaves out signingInfo for a file, but gives the old field.
    private fun archive(ctx: Context, file: File): PackageFacts? {
        val pm = ctx.packageManager
        val info = pm.getPackageArchiveInfo(file.path, PackageManager.GET_SIGNING_CERTIFICATES) ?: return null
        if (info.signingInfo != null) return facts(info)
        return facts(pm.getPackageArchiveInfo(file.path, PackageManager.GET_SIGNATURES) ?: return null)
    }

    @Suppress("DEPRECATION")
    private fun facts(info: PackageInfo) = PackageFacts(
        info.packageName, info.versionName.orEmpty(), PackageInfoCompat.getLongVersionCode(info),
        (info.signingInfo?.apkContentsSigners ?: info.signatures).orEmpty()
            .map { hex(MessageDigest.getInstance("SHA-256").digest(it.toByteArray())) }.toSet(),
    )
}
