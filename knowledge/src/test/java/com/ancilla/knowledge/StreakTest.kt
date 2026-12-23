package com.ancilla.knowledge

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class StreakTest {
    private val t = LocalDate.of(2026, 12, 23)

    @Test fun counts() {
        assertEquals(3, Tutor.streak(listOf(t.minusDays(2), t.minusDays(1), t), t))
        assertEquals(2, Tutor.streak(listOf(t.minusDays(2), t.minusDays(1)), t)) // not yet today, still alive
        assertEquals(0, Tutor.streak(listOf(t.minusDays(3)), t))
        assertEquals(null, Tutor.streakLine(1, true))
        assertEquals("Review streak: 2 days. A couple of cards before bed keeps it going.", Tutor.streakLine(2, false))
    }
}
