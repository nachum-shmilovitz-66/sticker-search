package com.stickersearch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LabelsTest {
    private fun sticker(id: String, vararg names: String) = Sticker(id, "", "", false, 0, 0, 0, "", labels = names.toList())

    @Test fun typedNamesAreTidied() {
        assertEquals(listOf("Captain Flint", "סדרה"), Labels.parse("  Captain   Flint , סדרה,, \n captain flint ,?!"))
        assertTrue(Labels.parse(" , \n").isEmpty())
    }

    @Test fun theSameNameInAnotherSpelling() {
        assertTrue(Labels.same("Flint", "flint"))
        assertTrue("quote marks", Labels.same("צה\"ל", "צהל"))
        assertTrue("final letters", Labels.same("אדם", "אדמ"))
        assertFalse(Labels.same("Flint", "Flint Jr"))
    }

    @Test fun mergeKeepsTheOldOnesFirst() =
        assertEquals(listOf("Silver", "Flint", "Pew"), Labels.merge(listOf("Silver", "Flint"), listOf("FLINT", "Pew")))

    @Test fun tooLongAndTooManyAreCut() {
        assertEquals(60, Labels.parse("x".repeat(500)).single().length)
        assertEquals(30, Labels.merge(emptyList(), (1..100).map { "name $it" }).size)
    }

    @Test fun countPutsTheMostUsedFirst() = assertEquals(
        listOf("Silver" to 3, "Flint" to 1, "Pew" to 1),
        Labels.count(listOf(sticker("a", "Pew", "Silver"), sticker("b", "silver"), sticker("c", "Silver", "Flint"))),
    )
}
