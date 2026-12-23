package com.ancilla.mind

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FocusTodayTest {
    @Test fun none() = assertNull(MindBrain.focusTodayLine(0, listOf(30, 40)))
    @Test fun plain() = assertEquals("Focused for 30 minutes today.", MindBrain.focusTodayLine(30, listOf(45, 20, 0, 0, 0, 0)))
    @Test fun best() = assertEquals("Focused for 95 minutes today, your most this week.", MindBrain.focusTodayLine(95, listOf(45, 20, 0, 60, 0, 0)))
    @Test fun notEnoughHistory() = assertEquals("Focused for 95 minutes today.", MindBrain.focusTodayLine(95, listOf(45, 0, 0, 0, 0, 0)))
}
