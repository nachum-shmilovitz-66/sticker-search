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
    fun matches(description: String, words: List<String>): Boolean = score(description, words) != null

    /**
     * How well a description matches, or null when a word is missing. Each word adds 2 when it is there
     * as a whole word, 1 when a word begins with it, and 0 when it is only inside one (אמן in נאמן).
     */
    fun score(description: String, words: List<String>): Int? {
        val d = normalize(description)
        return words.sumOf { wordScore(d, it) ?: return null }
    }

    private fun wordScore(d: String, word: String): Int? {
        var best: Int? = null
        var at = d.indexOf(word)
        while (at >= 0) {
            val end = at + word.length
            val begins = at == 0 || !d[at - 1].isLetterOrDigit()
            val ends = end == d.length || !d[end].isLetterOrDigit()
            if (begins && ends) return 2
            best = maxOf(best ?: 0, if (begins) 1 else 0)
            at = d.indexOf(word, at + 1)
        }
        return best
    }
}
