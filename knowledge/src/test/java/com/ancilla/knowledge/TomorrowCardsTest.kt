package com.ancilla.knowledge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TomorrowCardsTest {
    @Test fun none() = assertNull(Tutor.tomorrowLine(0, 1))
    @Test fun one() = assertEquals("Tomorrow: 1 review card (about 1 min).", Tutor.tomorrowLine(1, 1))
    @Test fun many() = assertEquals("Tomorrow: 14 review cards (about 5 min).", Tutor.tomorrowLine(14, 5))
}

class TomorrowMinutesTest {
    @org.junit.Test fun neverZeroMinutes() = org.junit.Assert.assertEquals(
        "Tomorrow: 1 review card (about 1 min).", Tutor.tomorrowLine(1, 0))
}
