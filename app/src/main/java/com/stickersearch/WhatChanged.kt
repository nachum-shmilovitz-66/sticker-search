package com.stickersearch

import android.content.Context
import androidx.core.content.edit

/**
 * Tells once, after an update, what changed since the version this person had. Nothing else in the app shows
 * these texts: there is no list of versions.
 */
object WhatChanged {
    class Version(val number: String, val lines: List<String>)
    /** What the card shows. [since] is the version that ran before, null when an older app didn't remember it. */
    class News(val since: String?, val versions: List<Version>)

    /**
     * Newest first, at most five short lines each; add one with every release. It begins with 0.6.4, the first
     * version that remembers which one ran before: nobody can be shown an older one.
     */
    internal val VERSIONS = listOf(
        Version("0.8.1", listOf(
            "Search shows stickers with the whole word first. Stickers where it is only part of another word come last.",
        )),
        Version("0.8.0", listOf(
            "New: Find characters and series, in the ⋮ menu. Your AI suggests names from captions, costumes and the names you already use.",
            "You review the names first: change them, take out wrong stickers, then add or skip.",
        )),
        Version("0.7.1", listOf(
            "Describe now does only the stickers without a description. Describe all, in the ⋮ menu, shows how many and asks first.",
            "Restore from backup opens in Download, where backups usually are.",
        )),
        Version("0.7.0", listOf(
            "Name several stickers at once: hold one, tap the others or Select all, then Add name. Good for a character or a series.",
            "The keyboard finds stickers by these names. A new AI description never removes them, and backups keep them.",
        )),
        Version("0.6.4", listOf(
            "After an update, a card like this one shows once what changed since the version you had.",
            "Settings has a Theme choice: System, Light or Dark.",
            "How to use no longer lists old versions, and Send feedback is above it in the ⋮ menu.",
        )),
    )

    private const val RAN = "ran"
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("changed", Context.MODE_PRIVATE)

    /**
     * What to show at this start, or null. Call it before anything else is saved at a start: an app updated from
     * a version that didn't remember this is known by its stickers or an earlier look for updates. The running
     * version is remembered right away, or, when there is something to show, once it is [shown].
     */
    fun atStart(ctx: Context, now: String = Updates.installed(ctx), all: List<Version> = VERSIONS): News? {
        val last = prefs(ctx).getString(RAN, null)
        val versions = when {
            last != null -> all.filter { Updates.isNewer(it.number, last) && !Updates.isNewer(it.number, now) }
            usedBefore(ctx) -> all.filter { it.number == now }
            else -> emptyList()   // a first install
        }.filter { it.lines.isNotEmpty() }
        if (versions.isNotEmpty()) return News(last, versions)
        shown(ctx, now)
        return null
    }

    /** Remembers [now], so its card doesn't come back. */
    fun shown(ctx: Context, now: String = Updates.installed(ctx)) = prefs(ctx).edit { putString(RAN, now) }

    /** The same card again after the phone was turned. */
    fun again(since: String?, numbers: List<String>): News? =
        VERSIONS.filter { it.number in numbers }.takeIf { it.isNotEmpty() }?.let { News(since, it) }

    private fun usedBefore(ctx: Context) =
        ctx.getSharedPreferences("updates", Context.MODE_PRIVATE).contains("tried") || StickerStore.all(ctx).isNotEmpty()
}
