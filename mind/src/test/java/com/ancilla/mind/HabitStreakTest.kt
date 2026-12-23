package com.ancilla.mind

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class HabitStreakTest {
    private val t = LocalDate.of(2026, 12, 23)

    @Test fun streaks() {
        assertEquals(3, Routines.streak(listOf(t, t.minusDays(1), t.minusDays(2), t.minusDays(4)), t))
        assertEquals(2, Routines.streak(listOf(t.minusDays(1), t.minusDays(2)), t))
        assertEquals(null, Routines.streakLine(listOf("read" to 2)))
        assertEquals("On a roll: stretch 6 days, read 3 days.", Routines.streakLine(listOf("read" to 3, "stretch" to 6, "walk" to 1)))
    }
}
