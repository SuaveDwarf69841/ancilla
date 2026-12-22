package com.ancilla.knowledge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class WorkshopTest {
    private val today = LocalDate.of(2026, 12, 27)

    @Test fun exactNameBeatsPartial() {
        val names = listOf("Jasper pendant", "Jasper ring", "Silver bangle")
        assertEquals("Jasper ring", Workshop.match(names, "jasper ring"))
        assertEquals("Silver bangle", Workshop.match(names, "the bangle"))
        assertEquals(null, Workshop.match(names, ""))
    }

    @Test fun hoursAndMinutes() {
        assertEquals("40 min", Workshop.hm(40))
        assertEquals("2 h", Workshop.hm(120))
        assertEquals("1 h 30 min", Workshop.hm(90))
    }

    @Test fun weeklyLook() {
        val s = listOf(
            Workshop.Session("Jasper pendant", 60, "sanded the back", today.minusDays(1)),
            Workshop.Session("Jasper pendant", 30, "polished", today),
            Workshop.Session("Silver bangle", 20, "", today.minusDays(3)),
            Workshop.Session("Jasper pendant", 40, "", today.minusDays(9)),
            Workshop.Session("Old thing", 50, "", today.minusDays(30)),
        )
        val active = listOf("Jasper pendant" to "set the stone", "Silver bangle" to "", "Opal ring" to "cut the bezel")
        val lines = Workshop.weekLines(s, active, today)
        assertEquals("Workshop: 3 sessions on 3 days, 1 h 50 min, up from 40 min.", lines[0])
        assertEquals("  Jasper pendant: 1 h 30 min (sanded the back; polished)", lines[1])
        assertTrue(lines.contains("Next up: set the stone on Jasper pendant."))
        assertTrue(lines.contains("Not touched this week: Opal ring."))
    }

    @Test fun quietWeek() {
        assertEquals(listOf("Workshop: no bench time logged this week.", "Next up: cut the bezel on Opal ring."),
            Workshop.weekLines(emptyList(), listOf("Opal ring" to "cut the bezel"), today))
        assertTrue(Workshop.weekLines(emptyList(), emptyList(), today).isEmpty())
    }
}
