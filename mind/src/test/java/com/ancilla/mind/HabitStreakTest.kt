package com.ancilla.mind

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class HabitStreakTest {
    private val t = LocalDate.of(2026, 12, 23)

    @Test fun fillingInForgottenDays() {
        val kept = listOf(t.minusDays(60), t.minusDays(3))
        assertEquals(listOf(t.minusDays(3), t.minusDays(2)), Routines.marked(kept, t.minusDays(2), true, t))
        assertEquals(listOf(t.minusDays(3)), Routines.marked(kept, t.minusDays(3), true, t))
        assertEquals(emptyList<LocalDate>(), Routines.marked(kept, t.minusDays(3), false, t))
        assertEquals(emptyList<LocalDate>(), Routines.marked(emptyList(), t.plusDays(1), true, t))
    }

    @Test fun streaks() {
        assertEquals(3, Routines.streak(listOf(t, t.minusDays(1), t.minusDays(2), t.minusDays(4)), t))
        assertEquals(2, Routines.streak(listOf(t.minusDays(1), t.minusDays(2)), t))
        assertEquals(null, Routines.streakLine(listOf("read" to 2)))
        assertEquals("On a roll: stretch 6 days, read 3 days.", Routines.streakLine(listOf("read" to 3, "stretch" to 6, "walk" to 1)))
    }
}
