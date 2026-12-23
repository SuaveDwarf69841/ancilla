package com.ancilla.mind

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HabitMorningTest {
    @Test fun none() = assertNull(Routines.morningLine(emptyList()))
    @Test fun one() = assertEquals("Habit for today: stretches.", Routines.morningLine(listOf("stretches")))
    @Test fun two() = assertEquals("Habits for today: read 20 minutes and stretches.", Routines.morningLine(listOf("read 20 minutes", "stretches")))
    @Test fun many() = assertEquals("Habits for today: a, b, c and d, and 2 more.", Routines.morningLine(listOf("a", "b", "c", "d", "e", "f")))
}
