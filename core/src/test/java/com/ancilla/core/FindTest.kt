package com.ancilla.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FindTest {
    @Test fun matchesAsYouType() {
        assertTrue(Find.match("fac sto", "Cut and set my first faceted stone"))
        assertTrue(Find.match("STONE faceted", "Cut and set my first faceted stone"))
        assertFalse(Find.match("tone", "Cut and set my first faceted stone"))
        assertFalse(Find.match("faceted ruby", "Cut and set my first faceted stone"))
        assertFalse(Find.match("  ", "anything"))
    }

    @Test fun pagesByNameThenByWhatTheyDo() {
        assertEquals("Backup", Find.pages("backup").first().name)
        assertEquals("Privacy", Find.pages("fingerprint").single().name)
        assertEquals("Memory", Find.pages("mem").first().name)
        assertTrue(Find.pages("rest").map { it.name }.containsAll(listOf("Training", "Backup")))
        assertEquals(emptyList<String>(), Find.pages("zebra").map { it.name })
    }
}
