package com.ancilla.body

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StepsTest {
    @Test fun targetGrowsFromYourNormal() {
        assertNull(Steps.target(listOf(5000.0, 6000.0)))
        assertEquals(7000, Steps.target(listOf(6000.0, 6500.0, 6700.0, 6800.0, 7000.0, 7200.0, 9000.0)))
        assertEquals(4000, Steps.target(List(10) { 1500.0 }))
        assertEquals(15000, Steps.target(List(10) { 25000.0 }))
    }

    @Test fun eveningWording() {
        assertEquals("Steps today: 6,200 of your 7,000 target. About 10 minutes of walking would cover it.", Steps.eveningLine(6200.0, 7000))
        assertEquals("Steps today: 7,400, past your 7,000 target.", Steps.eveningLine(7400.0, 7000))
        assertEquals("Steps today: 2,000 of your 7,000 target.", Steps.eveningLine(2000.0, 7000))
        assertEquals("Steps today: 2,000.", Steps.eveningLine(2000.0, null))
        assertNull(Steps.eveningLine(null, 7000))
    }

    @Test fun weekly() {
        assertEquals("Steps target (7,000) met on 2 of 3 days.", Steps.weekLine(listOf(8000.0, 7000.0, 3000.0), 7000))
    }
}

class BestDayEmptyTest {
    @Test fun phoneLeftHomeDoesNotMakeABusyDay() {
        val mon = java.time.LocalDate.of(2026, 12, 14)
        val days = (0L..6L).associate { mon.plusDays(it) to if (it < 2) 0.0 else 8000.0 } + (mon.plusDays(2) to 9000.0)
        org.junit.Assert.assertNull(Steps.bestDayLine(days))
    }
}
