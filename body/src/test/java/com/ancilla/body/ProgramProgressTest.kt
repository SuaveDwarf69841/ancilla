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
