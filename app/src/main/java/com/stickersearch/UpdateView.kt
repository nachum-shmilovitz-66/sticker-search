package com.stickersearch

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * What the Updates card in Settings says in each state. The words are the same in all of the developer's Android
 * apps, so change them in all of them or not at all.
 */
data class UpdateView(
    val title: String,
    val line: String? = null,
    val notes: String = "",
    val button: Button? = null,
    /** 0 to 100 while downloading, else null. */
    val percent: Int? = null,
    /** The up arrow: a new version waits for the user. */
    val arrow: Boolean = false,
    val releasePage: Boolean = false,
) {
    /** [filled] is the way forward; the others are outlined. */
    enum class Button(val label: String, val filled: Boolean) {
        DOWNLOAD("Download and install", true),
        INSTALL("Install", true),
        RETRY_DOWNLOAD("Try again", false),
        CHECK("Check now", false),
        RETRY_CHECK("Try again", false),
    }

    companion object {
        /** [problem] is why the last Check now failed, [checked] when GitHub last answered. */
        fun of(
            installed: String, newer: Updates.Release?, download: UpdateDownload.State,
            checking: Boolean, problem: String?, checked: Long?, zone: ZoneId = ZoneId.systemDefault(),
        ): UpdateView = when {
            newer != null -> when (download) {
                is UpdateDownload.State.Downloading -> UpdateView("Downloading version ${newer.version}",
                    percent = (download.done * 100 / download.total.coerceAtLeast(1)).toInt().coerceIn(0, 100))
                is UpdateDownload.State.Ready -> UpdateView("Version ${newer.version} is ready", "Android will ask you to install it.", button = Button.INSTALL)
                is UpdateDownload.State.Failed -> UpdateView("Couldn't download the update", download.reason, button = Button.RETRY_DOWNLOAD, releasePage = true)
                UpdateDownload.State.Idle -> UpdateView("Version ${newer.version} is available", "You have $installed", newer.notes, Button.DOWNLOAD, arrow = true)
            }
            checking -> UpdateView("Checking for updates…")
            problem != null -> UpdateView("Couldn't check for updates", problem, button = Button.RETRY_CHECK)
            checked == null -> UpdateView("Not checked yet", "You have $installed", button = Button.CHECK)
            else -> UpdateView("You have the newest version, $installed",
                "Last checked: " + DateTimeFormatter.ofPattern("d MMM, HH:mm", Locale.US).format(Instant.ofEpochMilli(checked).atZone(zone)), button = Button.CHECK)
        }
    }
}
