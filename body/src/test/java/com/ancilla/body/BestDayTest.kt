package com.ancilla.body

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class BestDayTest {
    private val mon = LocalDate.of(2026, 12, 14)
    private fun week(vararg v: Double) = v.indices.associate { mon.plusDays(it.toLong()) to v[it] }
    @Test fun even() = assertNull(Steps.bestDayLine(week(8000.0, 8200.0, 7900.0, 8100.0, 8000.0)))
    @Test fun tooFew() = assertNull(Steps.bestDayLine(week(3000.0, 12000.0)))
    @Test fun standsOut() = assertEquals("Busiest day: Thursday, 12,400 steps.", Steps.bestDayLine(week(6000.0, 6500.0, 7000.0, 12370.0, 6000.0)))
}
