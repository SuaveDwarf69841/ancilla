package com.ancilla.body

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class AskedTest {
    private val wed = LocalDate.of(2026, 12, 23)
    private fun nights(vararg h: Double?) = h.mapIndexed { i, v -> wed.minusDays(i.toLong()) to v }

    @Test fun `each night by its day, gaps included`() {
        assertEquals(
            listOf("Sleep last night: 5.4 h, and their need is 7.5 h.", "Sleep the nights before, by the day they woke: yesterday 6.8 h, Monday not recorded, Sunday 7.9 h.",
                "Average of the 3 recorded nights: 6.7 h. Longest: 7.9 h (woke Sunday). Shortest: 5.4 h (last night)."),
            Asked.sleep(nights(5.4, 6.8, null, 7.9), 7.5, wed))
    }

    @Test fun `nothing recorded is said outright`() {
        assertEquals(listOf("Sleep last night: not recorded.", "Sleep the nights before: none recorded this week."), Asked.sleep(nights(null, null, null), 7.5, wed))
        assertEquals("Water today: none logged. Their aim is 8 glasses.", Asked.water(0.0, null, 8.0))
        assertEquals("Water today: 2.4 glasses logged in Leaf, 3 in Daily Log. Their aim is 8 glasses.", Asked.water(2.4, 3.0, 8.0))
    }
}
