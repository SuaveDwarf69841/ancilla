package com.ancilla.seed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/** When background work is due, late or already done, and how a night that is cut short carries on. */
class RhythmTest {
    private val d = LocalDate.of(2026, 12, 22)
    private fun at(day: LocalDate, h: Int, m: Int = 0): LocalDateTime = day.atTime(h, m)
    private fun t(h: Int, m: Int = 0): LocalTime = LocalTime.of(h, m)

    @Test fun oneNightAcrossMidnight() {
        assertEquals(d, Rhythm.nightOf(at(d, 22, 30)))
        assertEquals(d, Rhythm.nightOf(at(d.plusDays(1), 1, 30)))
        assertEquals(d, Rhythm.nightOf(at(d.plusDays(1), 14)))
        assertEquals(d.plusDays(1), Rhythm.nightOf(at(d.plusDays(1), 21)))
    }

    @Test fun missedNightsCatchUpByDayOnly() {
        assertFalse(Rhythm.canCatchUp(at(d, 23)))
        assertFalse(Rhythm.canCatchUp(at(d, 3)))
        assertTrue(Rhythm.canCatchUp(at(d, 6)))
        assertTrue(Rhythm.canCatchUp(at(d, 17, 59)))
        assertFalse(Rhythm.canCatchUp(at(d, 19)))
        for (h in 0..23) assertEquals(h in 18..20, Rhythm.betweenNights(at(d, h)))
    }

    @Test fun morningDraftOnlyWhileMorningIsAhead() {
        assertTrue(Rhythm.morningStillComing(d, at(d, 23)))
        assertTrue(Rhythm.morningStillComing(d, at(d.plusDays(1), 4)))
        assertFalse(Rhythm.morningStillComing(d, at(d.plusDays(1), 11)))
    }

    @Test fun lateEveningJobsStillRun() {
        // 22:45 plus the usual hour and a half passes midnight; that used to mean it never ran.
        assertTrue(Rhythm.due(t(22, 50), t(22, 45), 180, quiet = true))
        assertTrue(Rhythm.due(t(23, 59), t(22, 45), 180, quiet = true))
        assertFalse(Rhythm.due(t(22, 44), t(22, 45), 180, quiet = false))
    }

    @Test fun missedJobsCatchUpOutsideQuietHours() {
        assertTrue(Rhythm.due(t(10, 30), t(7), 300, quiet = false))
        assertFalse(Rhythm.due(t(10, 30), t(7), 300, quiet = true))
        assertFalse(Rhythm.due(t(12, 1), t(7), 300, quiet = false))
        assertTrue(Rhythm.due(t(8, 30), t(7), 300, quiet = true))
    }

    @Test fun remindersSayWhenTheyAreLate() {
        val z = ZoneId.of("Australia/Perth")
        val due = at(d, 14, 30).atZone(z).toInstant().toEpochMilli()
        val min = 60_000L
        assertEquals("Turn the pickle pot off", Rhythm.lateText("Turn the pickle pot off", due, due + 2 * min, z))
        assertEquals("Turn the pickle pot off (due at 2:30 pm)", Rhythm.lateText("Turn the pickle pot off", due, due + 45 * min, z))
        assertEquals("Turn the pickle pot off (due yesterday at 2:30 pm)", Rhythm.lateText("Turn the pickle pot off", due, due + 24 * 60 * min, z))
    }

    @Test fun aCutNightCarriesOnWhereItStopped() {
        var log = NightLog(d).sitDown().begin("memory").complete("memory").begin("council").pause("phone picked up")
        log = NightLog.decode(log.encode())!!
        assertEquals(setOf("memory"), log.done)
        assertFalse(log.finished)
        // Being stopped politely, however often, never counts against the step.
        repeat(5) { log = log.sitDown().begin("council"); assertEquals(0, log.closed); log = log.pause("phone picked up") }
        log = NightLog.decode(log.sitDown().begin("council").complete("council").finish(1234L).encode())!!
        assertTrue(log.finished)
        assertEquals(setOf("memory", "council"), log.done)
        assertEquals("7 sittings (paused: phone picked up ×6)", log.story())
    }

    @Test fun aStepThatKeepsClosingLeafIsNoticed() {
        var log = NightLog(d)
        val closed = (0..3).map { log = NightLog.decode(log.sitDown().begin("self-check").encode())!!; log.closed }
        assertEquals(listOf(0, 1, 2, 3), closed)
        assertEquals(0, log.complete("self-check").begin("other").closed)
    }

    @Test fun unreadableLogMeansANewNight() {
        assertNull(NightLog.decode(null))
        assertNull(NightLog.decode("2026-12-22"))
        assertEquals("1 sitting", NightLog(d).sitDown().story())
    }
}
