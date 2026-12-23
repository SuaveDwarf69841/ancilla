package com.ancilla.mind

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class AskedTest {
    @Test fun `moods by day, gaps said outright`() {
        val wed = LocalDate.of(2026, 12, 23)
        val days = listOf(null, "3/5 (flat)", "4/5", null, "4/5 (calm)").mapIndexed { i, v -> wed.minusDays(i.toLong()) to v }
        assertEquals(listOf("Mood today: not recorded.", "Mood yesterday: 3/5 (flat).", "Mood earlier this week: Monday 4/5, Saturday 4/5 (calm)."), Asked.mood(days, wed))
        assertEquals("Mood earlier this week: not recorded.", Asked.mood(listOf(wed to null, wed.minusDays(1) to null), wed).last())
    }
}
