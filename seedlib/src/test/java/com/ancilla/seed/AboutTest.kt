package com.ancilla.seed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class AboutTest {
    @Test fun `a question is matched to the records that answer it`() {
        val want = mapOf(
            "how did I sleep last night?" to About.SLEEP, "How much water have I had?" to About.WATER, "what’s my weight" to About.BODY,
            "how many steps today" to About.BODY, "did I train on Monday?" to About.TRAINING, "how's my mood been" to About.MOOD,
            "how long was I on my phone" to About.SCREEN, "are any jobs overdue?" to About.BUSINESS, "what are my goals" to About.GOALS,
            "any cards due?" to About.STUDY, "when's my next trip" to About.TRIPS, "any reminders set?" to About.REMINDERS,
            "what should I do first today?" to About.DAY, "how am I doing?" to About.DAY, "what's on the shopping list" to About.LISTS,
        )
        for ((q, t) in want) assertTrue("$q -> ${About.of(q)}", t in About.of(q))
    }

    @Test fun `a question about the world asks for no records`() {
        for (q in listOf("what's an agate?", "how is quartz formed?", "tell me a joke", "thanks", "who painted Nighthawks?")) assertEquals(q, emptySet<String>(), About.of(q))
    }

    @Test fun `them or the world`() {
        assertTrue(About.them("what's my ring size?"))
        assertTrue(About.them("where did we go in May"))
        assertFalse(About.them("what's an agate?"))
    }

    @Test fun `days read the way a person says them`() {
        val wed = LocalDate.of(2026, 12, 23)
        assertEquals("today", Days.past(wed, wed))
        assertEquals("yesterday", Days.past(wed.minusDays(1), wed))
        assertEquals("Saturday", Days.past(wed.minusDays(4), wed))
        assertEquals("16 Dec", Days.past(wed.minusDays(7), wed))
        assertEquals("23 Dec 2025", Days.past(wed.minusYears(1), wed))
        assertEquals("tomorrow, Thursday 24 December", Days.ahead(wed.plusDays(1), wed))
        assertEquals("Saturday 26 December, in 3 days", Days.ahead(wed.plusDays(3), wed))
        assertEquals("yesterday 6.8 h, Monday not recorded", Days.list(listOf(wed.minusDays(1) to "6.8 h", wed.minusDays(2) to null), wed))
    }
}
