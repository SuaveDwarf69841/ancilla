package com.ancilla.body

import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class MobilityTest {
    @Test fun rotatesByDay() {
        val d = LocalDate.of(2026, 12, 23)
        assertNotEquals(Mobility.forDay(d).first, Mobility.forDay(d.plusDays(1)).first)
        assertTrue(Mobility.line(d).startsWith("Rest day. Ten minutes of mobility ("))
    }
}
