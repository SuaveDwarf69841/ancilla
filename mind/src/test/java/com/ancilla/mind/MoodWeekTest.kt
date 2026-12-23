package com.ancilla.mind

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MoodWeekTest {
    @Test fun needsThreeDays() = assertNull(MindBrain.moodWeekLine(listOf(4.0, 3.0), listOf(3.0, 3.0, 3.0)))
    @Test fun noLastWeek() = assertEquals("Mood this week: 3.5 out of 5 over 4 days.", MindBrain.moodWeekLine(listOf(3.0, 4.0, 3.0, 4.0), listOf(2.0)))
    @Test fun up() = assertEquals("Mood this week: 4.0 out of 5 over 3 days, up from 3.0.", MindBrain.moodWeekLine(listOf(4.0, 4.0, 4.0), listOf(3.0, 3.0, 3.0)))
    @Test fun same() = assertEquals("Mood this week: 3.0 out of 5 over 3 days, about the same as last week.", MindBrain.moodWeekLine(listOf(3.0, 3.0, 3.0), listOf(3.0, 3.0, 2.8)))
}
