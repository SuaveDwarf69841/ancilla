package com.ancilla.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DecisionTest {
    private val day = 86_400_000L

    @Test fun survivesBeingSaved() {
        val d = Decision(4, 9, "Stall or \"online\"?\nBoth?", "**Stall**: early starts", "Stall first", 100, "well")
        assertEquals(d, Decision.read(4, 9, d.toText()))
        assertEquals(null, Decision.read(1, 1, "Good morning. You slept well."))
    }

    @Test fun asksHowItWentOnceItHasSettled() {
        val d = Decision(1, 0, "Which saw?", chose = "The trim saw", choseAt = day)
        assertFalse(d.askHow(14 * day))
        assertTrue(d.askHow(15 * day))
        assertFalse(d.copy(went = "mixed").askHow(99 * day))
        assertFalse(d.copy(chose = "").askHow(99 * day))
    }

    @Test fun keepingInTouchInWords() {
        assertEquals("every 2 weeks", Touch.every(14))
        assertEquals("every month", Touch.every(30))
        assertEquals("every 3 months", Touch.every(90))
        assertEquals("every 10 days", Touch.every(10))
        assertEquals("1 day since you were in touch", Touch.since(0, day + 5))
        assertEquals("Say hello in 4 days", Touch.next(0, 14, 10 * day))
        assertEquals("Say hello tomorrow", Touch.next(0, 14, 13 * day))
        assertEquals("Time to say hello", Touch.next(0, 14, 14 * day))
    }
}
