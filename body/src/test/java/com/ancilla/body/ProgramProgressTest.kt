package com.ancilla.body

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class ProgramProgressTest {
    private val today = LocalDate.of(2026, 12, 27)

    @Test fun showsOnlyPatternsThatMoved() {
        val hist = mapOf(
            "push" to listOf(today.minusDays(40) to 1, today.minusDays(20) to 2, today.minusDays(3) to 3),
            "legs" to listOf(today.minusDays(60) to 0, today.minusDays(50) to 1),
            "pull" to emptyList(),
        )
        assertEquals(listOf("Progress over the last four weeks: push: incline push-ups → push-ups."),
            Program.progressLines(hist, today))
    }

    @Test fun firstMoveCountsFromWhereItStarted() {
        val hist = mapOf("core" to listOf(today.minusDays(8) to 0, today.minusDays(7) to 1))
        assertEquals(listOf("Progress over the last four weeks: core: dead bugs → plank."), Program.progressLines(hist, today))
        assertTrue(Program.progressLines(mapOf("core" to listOf(today to 2)), today).isEmpty())
    }
}

class ProgramReturnTest {
    private val today = LocalDate.of(2026, 12, 27)

    @Test fun firstSessionBackAfterAWeekOff() {
        val days = listOf(today.minusDays(20), today.minusDays(18), today.minusDays(10))
        assertEquals(10, Program.daysOff(days, today))
        assertEquals(0, Program.daysOff(days + today, today)) // already trained today
        assertEquals(0, Program.daysOff(listOf(today.minusDays(3), today.minusDays(5), today.minusDays(7)), today))
        assertEquals(0, Program.daysOff(listOf(today.minusDays(30)), today)) // too little history to call it a return
    }
}

class VolumeTest {
    @Test fun lines() {
        assertEquals(null, Program.volumeLine(0, 0))
        assertEquals("Volume this week: 300 reps, up 20% on last week.", Program.volumeLine(300, 250))
        assertEquals("Volume this week: 400 reps, up 60% on last week. A big jump; watch your joints.", Program.volumeLine(400, 250))
        assertEquals("Volume this week: 250 reps, about the same as last week.", Program.volumeLine(250, 245))
    }
}
