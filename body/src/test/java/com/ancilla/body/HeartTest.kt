package com.ancilla.body

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HeartTest {
    private val usual = List(14) { 60.0 }
    @Test fun tooFew() = assertNull(Heart.weekLine(listOf(60.0, 61.0), usual))
    @Test fun noBaseline() = assertEquals("Resting heart rate this week: 61 bpm.", Heart.weekLine(listOf(60.0, 61.0, 62.0), listOf(60.0)))
    @Test fun same() = assertEquals("Resting heart rate this week: 61 bpm, close to your usual 60.", Heart.weekLine(listOf(60.0, 61.0, 62.0), usual))
    @Test fun up() = assertEquals("Resting heart rate this week: 66 bpm, 6 above your usual 60. Worth an easier few days if you feel run down.",
        Heart.weekLine(listOf(66.0, 66.0, 66.0), usual))
    @Test fun down() = assertEquals("Resting heart rate this week: 56 bpm, down from your usual 60. Your fitness is showing.",
        Heart.weekLine(listOf(56.0, 56.0, 56.0), usual))
}

class HeartPlausibleTest {
    @Test fun dropsMissedSyncs() {
        // A zero from a missed sync must not drag the week down to "your fitness is showing".
        val line = Heart.weekLine(listOf(60.0, 0.0, 61.0, 59.0), List(14) { 60.0 })!!
        org.junit.Assert.assertTrue(line, line.contains("close to your usual 60"))
    }
}
