package com.ancilla.body

import com.ancilla.body.Week.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class WeekTest {
    private val today = LocalDate.of(2026, 12, 23)

    @Test fun todaysStepsDontDragTheAverageDown() {
        val w = Week.of(Kind.STEPS, today, List(21) { 8000.0 } + List(6) { 10000.0 } + 500.0)
        assertEquals(10000.0, w.average!!, 0.01)
        assertEquals("Up from your usual 8,000.", Week.compare(Kind.STEPS, w.average, w.before))
        assertEquals(today, w.days.last().first)
        assertEquals(500.0, w.days.last().second!!, 0.01)
    }

    @Test fun heartCountsTodayAndGapsAreSkipped() {
        val w = Week.of(Kind.HEART, today, List(21) { 56.0 } + listOf(null, null, 60.0, null, null, 60.0, 63.0))
        assertEquals(61.0, w.average!!, 0.01)
        assertEquals("Up from your usual 56.", Week.compare(Kind.HEART, w.average, w.before))
    }

    @Test fun saysNothingWithoutEnoughToCompare() {
        val w = Week.of(Kind.WATER, today, List(18) { null } + List(3) { 5.0 } + List(7) { 6.0 })
        assertNull(Week.compare(Kind.WATER, w.average, w.before))
        assertNull(Week.of(Kind.STEPS, today, List(28) { null }).average)
    }

    @Test fun smallChangesAreUsual() {
        assertEquals("About your usual, 8,000.", Week.compare(Kind.STEPS, 8300.0, 8000.0))
        assertEquals("Down from your usual 30.", Week.compare(Kind.EXERCISE, 20.0, 30.0))
        assertEquals("About your usual, 0.", Week.compare(Kind.EXERCISE, 0.0, 0.0))
    }

    @Test fun words() {
        assertEquals("6.2k", Kind.STEPS.short(6240.0))
        assertEquals("840", Kind.STEPS.short(840.0))
        assertEquals("5.5 glasses a day", Kind.WATER.headline(5.5))
        assertEquals("1 glass a day", Kind.WATER.headline(1.0))
    }
}
