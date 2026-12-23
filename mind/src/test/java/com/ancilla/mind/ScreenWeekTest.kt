package com.ancilla.mind

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ScreenWeekTest {
    @Test fun tooFew() = assertNull(MindBrain.screenWeekLine(listOf(100.0, 120.0), listOf(100.0, 100.0, 100.0)))
    @Test fun noLast() = assertEquals("Screen time this week: 45 min a day.", MindBrain.screenWeekLine(listOf(45.0, 45.0, 45.0), emptyList()))
    @Test fun down() = assertEquals("Screen time this week: 2 h 10 min a day, down from 2 h 45 min.",
        MindBrain.screenWeekLine(listOf(130.0, 130.0, 130.0), listOf(165.0, 165.0, 165.0)))
    @Test fun same() = assertEquals("Screen time this week: 2 h 0 min a day, about the same as last week.",
        MindBrain.screenWeekLine(listOf(120.0, 120.0, 120.0), listOf(115.0, 115.0, 115.0)))
}
