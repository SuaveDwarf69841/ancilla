package com.ancilla.mind

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate

class MoodWeekdayTest {
    private val start = LocalDate.of(2026, 11, 2) // a Monday
    private fun days(n: Int, f: (LocalDate) -> Double) = (0 until n).associate { start.plusDays(it.toLong()).let { d -> d to f(d) } }

    @Test fun tooFew() = assertNull(MindBrain.moodWeekdayLine(days(14) { 3.0 }))
    @Test fun flat() = assertNull(MindBrain.moodWeekdayLine(days(28) { 3.0 }))
    @Test fun pattern() = assertEquals("Over the last two months your mood tends to be best on Saturdays and lowest on Mondays.",
        MindBrain.moodWeekdayLine(days(28) { when (it.dayOfWeek) { DayOfWeek.SATURDAY -> 4.5; DayOfWeek.MONDAY -> 2.5; else -> 3.5 } }))
}
