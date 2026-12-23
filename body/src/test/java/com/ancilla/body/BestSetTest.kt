package com.ancilla.body

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BestSetTest {
    @Test fun firstTimeIsNotABest() = assertNull(Program.bestNote(0, listOf(10, 9), "Push-ups"))
    @Test fun notBeaten() = assertNull(Program.bestNote(12, listOf(12, 11), "Push-ups"))
    @Test fun beaten() = assertEquals("A new best set for push-ups: 14, up from 12.", Program.bestNote(12, listOf(14, 11, 10), "Push-ups"))
    @Test fun timed() = assertEquals("A new best set for plank: 75 s, up from 60 s.", Program.bestNote(60, listOf(75), "Plank", " s"))
}

class SoftLowerTest {
    @org.junit.Test fun keepsCodes() {
        org.junit.Assert.assertEquals("incline push-up", Program.softLower("Incline push-up"))
        org.junit.Assert.assertEquals("L-sit", Program.softLower("L-sit"))
        org.junit.Assert.assertEquals("A new best set for L-sit: 20s, up from 15s.", Program.bestNote(15, listOf(20), "L-sit", "s"))
    }
}
