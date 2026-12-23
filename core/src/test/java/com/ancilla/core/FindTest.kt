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

    @Test fun recentSearches() {
        assertEquals(listOf("stone", "flux"), Find.recent(listOf("sto", "flux"), " stone "))
        assertEquals(listOf("flux", "stone"), Find.recent(listOf("stone", "Flux"), "flux"))
        assertEquals(listOf("flux"), Find.recent(listOf("flux"), "a"))
        assertEquals(6, Find.recent(listOf("a1", "b1", "c1", "d1", "e1", "f1"), "new").size)
    }

    @Test fun talksSplitIntoSides() {
        assertEquals("What cuts jasper?" to "A diamond saw.\nGo slowly.", Find.talk("chat", "They said: What cuts jasper?\nLeaf: A diamond saw.\nGo slowly."))
        assertEquals(null, Find.talk("note", "They said: hello"))
        assertEquals("Shortened" to "", Find.talk("chat", "They said: Shortened"))
    }

    @Test fun pagesByNameThenByWhatTheyDo() {
        assertEquals("Backup", Find.pages("backup").first().name)
        assertEquals("Privacy", Find.pages("fingerprint").single().name)
        assertEquals("Memory", Find.pages("mem").first().name)
        assertTrue(Find.pages("rest").map { it.name }.containsAll(listOf("Training", "Backup")))
        assertEquals(emptyList<String>(), Find.pages("zebra").map { it.name })
    }
}
