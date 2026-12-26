package com.stickersearch

/** Names a person gives stickers (a character, a series): how typed ones are read, joined and counted. */
object Labels {
    private const val MAX_LENGTH = 60
    private const val MAX_COUNT = 30

    /** The names in [text], separated by commas or new lines. */
    fun parse(text: String): List<String> = merge(emptyList(), text.split(',', '\n'))

    /** [old] and then the names of [new] that aren't there yet, tidied; at most 30 of 60 letters. */
    fun merge(old: List<String>, new: List<String>): List<String> {
        val out = old.toMutableList()
        for (raw in new) {
            // A comma would split the name in two the next time it is edited.
            val name = raw.replace(',', ' ').trim().replace(Regex("\\s+"), " ").take(MAX_LENGTH).trim()
            if (key(name).isNotEmpty() && out.size < MAX_COUNT && out.none { same(it, name) }) out += name
        }
        return out
    }

    /** The same name for search: letter case, quote marks and Hebrew final letters don't matter. */
    fun same(a: String, b: String): Boolean = key(a) == key(b)

    private fun key(s: String) = SearchText.words(s).joinToString(" ")

    /** Every name on [stickers] with how many have it, the most used first. */
    fun count(stickers: List<Sticker>): List<Pair<String, Int>> = stickers.flatMap { it.labels }
        .groupBy(::key).values.map { it.first() to it.size }
        .sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first })
}
