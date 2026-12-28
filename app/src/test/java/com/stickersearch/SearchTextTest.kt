package com.stickersearch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchTextTest {
    @Test fun lowercases() = assertEquals("angry cat", SearchText.normalize("Angry CAT"))

    @Test fun foldsHebrewFinalLetters() = assertEquals("כמנפצ", SearchText.normalize("ךםןףץ"))

    @Test fun dropsQuoteMarks() {
        assertEquals("צהל", SearchText.normalize("צה\"ל"))
        assertEquals("צהל", SearchText.normalize("צה״ל"))
        assertEquals("dont", SearchText.normalize("don't"))
        assertEquals("dont", SearchText.normalize("don’t"))
        assertEquals("גבר", SearchText.normalize("ג׳בר"))
    }

    @Test fun punctuationBecomesSpace() =
        assertEquals("a b c d e f g", SearchText.normalize("a,b.c·d?e!f/g"))

    @Test fun wordsSplitsAndDropsEmpties() {
        assertEquals(listOf("בוקר", "טוב"), SearchText.words("  בוקר,  טוב! "))
        assertEquals(emptyList<String>(), SearchText.words("  ?! "))
    }

    @Test fun emptyQueryMatchesEverything() = assertTrue(SearchText.matches("anything", emptyList()))

    @Test fun everyWordMustAppear() {
        val d = "בוקר טוב, שלום · good morning, hello"
        assertTrue(SearchText.matches(d, SearchText.words("good בוקר")))
        assertFalse(SearchText.matches(d, SearchText.words("good night")))
    }

    @Test fun partialWordsAndAnyOrder() {
        val d = "angry cat facepalm"
        assertTrue(SearchText.matches(d, SearchText.words("face ang")))
        assertTrue(SearchText.matches(d, SearchText.words("cat angry")))
    }

    @Test fun finalLetterTypedMidWordStillMatches() {
        // Typing ם where the description has מ mid-word (or the reverse) still finds it.
        assertTrue(SearchText.matches("חתולים", SearchText.words("חתולימ")))
        assertTrue(SearchText.matches("שלומי", SearchText.words("שלום")))
    }

    @Test fun caseInsensitiveMatch() = assertTrue(SearchText.matches("GOOD Morning", SearchText.words("good morning")))

    @Test fun quotesInDescriptionDontBlockMatch() =
        assertTrue(SearchText.matches("צה\"ל, soldier", SearchText.words("צהל")))

    @Test fun wholeWordScoresAboveBeginningAboveInside() {
        val w = SearchText.words("אמן")
        assertEquals(2, SearchText.score("אמן ואמן, ברכה", w))
        assertEquals(2, SearchText.score("נאמן, אמן!", w)) // the best place counts, not the first
        assertEquals(1, SearchText.score("אמנות", w))
        assertEquals(0, SearchText.score("אוהד נאמן", w))
        assertEquals(null, SearchText.score("כדורגל", w))
    }

    @Test fun scoreAddsUpWordsAndNeedsThemAll() {
        assertEquals(3, SearchText.score("good morning", SearchText.words("good morn")))
        assertEquals(null, SearchText.score("good morning", SearchText.words("good night")))
        assertEquals(0, SearchText.score("anything", emptyList()))
    }
}
