package com.ancilla.mind

import org.junit.Assert.assertEquals
import org.junit.Test

class FocusWeekTest {
    @Test fun lines() {
        assertEquals("Focus this week: 180 minutes, up from 120.", MindBrain.focusWeekLine(180, 120))
        assertEquals("Focus this week: 60 minutes, down from 120.", MindBrain.focusWeekLine(60, 120))
        assertEquals("Focus this week: 110 minutes, about the same as last week.", MindBrain.focusWeekLine(110, 120))
        assertEquals("Focus this week: 50 minutes.", MindBrain.focusWeekLine(50, 0))
    }
}
