package com.stickersearch

import java.util.Locale

/**
 * How a search query is matched against a sticker description. Plain Kotlin (no Android
 * classes), so it is covered by JVM unit tests.
 */
object SearchText {
    /**
     * Lower-case; fold Hebrew final letters (ך ם ן ף ץ) to their regular forms; drop quote
     * marks so צה"ל matches צהל and don't matches dont (the keyboard has no quotes); turn
     * punctuation into spaces.
     */
    fun normalize(s: String): String {
        val sb = StringBuilder(s.length)
        for (c in s.lowercase(Locale.ROOT)) {
            when (c) {
                '"', '\'', '׳', '״', '`', '’' -> {}
                'ך' -> sb.append('כ'); 'ם' -> sb.append('מ'); 'ן' -> sb.append('נ')
                'ף' -> sb.append('פ'); 'ץ' -> sb.append('צ')
                ',', '.', ';', ':', '#', '·', '?', '!', '(', ')', '-', '…', '/', '\n', '\t' -> sb.append(' ')
                else -> sb.append(c)
            }
        }
        return sb.toString()
    }

    /** The query's words, normalized; empty for a blank query. */
    fun words(query: String): List<String> = normalize(query).split(' ').filter { it.isNotEmpty() }

    /** Every word must appear somewhere in the description: any order, partial words count. */
    fun matches(description: String, words: List<String>): Boolean {
        if (words.isEmpty()) return true
        val d = normalize(description)
        return words.all { d.contains(it) }
    }
}
