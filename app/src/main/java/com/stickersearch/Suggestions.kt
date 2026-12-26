package com.stickersearch

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Names the AI suggested ([Recognizer]) that wait for the person to add or skip them, and which stickers it has
 * looked at, so a stopped run carries on. Kept in its own file: until they are added, they aren't part of the
 * library, its search or its backups.
 */
object Suggestions {
    data class Item(val id: String, val names: List<String>, val sure: Boolean, val why: String)

    /** Stickers with the same suggested names. */
    class Group(val names: List<String>, val items: List<Item>) {
        val key get() = names.joinToString(",")
        /** The AI was sure about every one of them. */
        val sure get() = items.all { it.sure }
    }

    private fun file(ctx: Context) = File(ctx.filesDir, "suggestions.json")

    private class Data(val items: MutableList<Item>, val asked: MutableSet<String>)

    private fun load(ctx: Context): Data {
        val o = runCatching { JSONObject(file(ctx).readText()) }.getOrNull() ?: return Data(mutableListOf(), mutableSetOf())
        fun strings(a: JSONArray?) = (0 until (a?.length() ?: 0)).map { a!!.optString(it) }.filter { it.isNotEmpty() }
        val items = o.optJSONArray("items").let { a -> (0 until (a?.length() ?: 0)).mapNotNull { a!!.optJSONObject(it) } }
            .map { Item(it.optString("id"), strings(it.optJSONArray("names")), it.optBoolean("sure"), it.optString("why")) }
        // Stickers removed from the library since are forgotten here too.
        val ids = StickerStore.all(ctx).mapTo(HashSet()) { it.id }
        return Data(
            items.filterTo(mutableListOf()) { it.id in ids && it.names.isNotEmpty() },
            strings(o.optJSONArray("asked")).filterTo(LinkedHashSet()) { it in ids },
        )
    }

    private fun save(ctx: Context, d: Data) {
        val items = JSONArray()
        for (i in d.items) items.put(JSONObject().put("id", i.id).put("names", JSONArray(i.names)).put("sure", i.sure).put("why", i.why))
        val tmp = File(ctx.filesDir, "suggestions.json.tmp")
        tmp.writeText(JSONObject().put("items", items).put("asked", JSONArray(d.asked)).toString())
        if (!tmp.renameTo(file(ctx))) throw IllegalStateException("Could not save the suggested names")
    }

    @Synchronized
    fun all(ctx: Context): List<Item> = load(ctx).items

    /** The largest groups first. */
    fun groups(ctx: Context): List<Group> = all(ctx).groupBy { it.names }.map { Group(it.key, it.value) }.sortedByDescending { it.items.size }

    /** The AI has looked at [asked] and suggests [found] for some of them. */
    @Synchronized
    fun put(ctx: Context, asked: List<String>, found: List<Item>) {
        val d = load(ctx)
        val new = found.mapTo(HashSet()) { it.id }
        d.items.removeAll { it.id in new }
        d.items += found
        d.asked += asked
        save(ctx, d)
    }

    /** [ids] were decided on: their suggestions are gone. */
    @Synchronized
    fun done(ctx: Context, ids: Set<String>) {
        val d = load(ctx)
        if (d.items.removeAll { it.id in ids }) save(ctx, d)
    }

    /**
     * The stickers to look at: those without any name and without a waiting suggestion, that the AI hasn't
     * looked at yet or, with [again], also those it found nothing for.
     */
    @Synchronized
    fun todo(ctx: Context, again: Boolean = false): List<Sticker> {
        val d = load(ctx)
        val waiting = d.items.mapTo(HashSet()) { it.id }
        return StickerStore.all(ctx).filter { it.labels.isEmpty() && it.id !in waiting && (again || it.id !in d.asked) }
    }
}
