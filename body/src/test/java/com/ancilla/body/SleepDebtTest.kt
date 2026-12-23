package com.ancilla.body

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SleepDebtTest {
    @Test fun needDefault() = assertEquals(7.5, SleepDebt.need(listOf(6.0, 7.0)), 0.001)
    @Test fun needUpperHalf() = assertEquals(8.0, SleepDebt.need(listOf(6.0, 6.0, 6.0, 6.0, 8.0, 8.0, 8.0, 8.0)), 0.001)
    @Test fun needFloor() = assertEquals(7.0, SleepDebt.need(List(10) { 5.5 }), 0.001)
    @Test fun fine() = assertNull(SleepDebt.line(listOf(7.5, 7.0, 7.2), 7.5))
    @Test fun tooFew() = assertNull(SleepDebt.line(listOf(4.0, 4.0), 7.5))
    @Test fun short() = assertEquals("You're about 3.5 h short over the last three nights. An earlier night tonight would help more than anything else.",
        SleepDebt.line(listOf(6.0, 6.5, 6.5), 7.5))
}

class SleepDebtRealTest {
    @Test fun missedNightIsNotDebt() {
        // A night with no record (0 h) is not a night without sleep.
        org.junit.Assert.assertNull(SleepDebt.line(listOf(7.5, 0.0, 7.0), 7.5))
    }
    @Test fun needIgnoresJunk() {
        org.junit.Assert.assertEquals(8.0, SleepDebt.need(List(10) { 8.0 } + listOf(0.0, 0.5, 20.0)), 0.001)
    }
}
