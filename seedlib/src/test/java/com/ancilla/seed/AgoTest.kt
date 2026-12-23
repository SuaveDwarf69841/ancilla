package com.ancilla.seed

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class AgoTest {
    private val perth = ZoneId.of("Australia/Perth")
    private fun at(s: String) = LocalDateTime.parse(s).atZone(perth).toInstant().toEpochMilli()
    private fun ago(then: String, now: String) = Text.ago(at(then), at(now), perth)

    @Test fun readsLikeAPersonWouldSayIt() {
        assertEquals("never", Text.ago(0))
        assertEquals("just now", ago("2026-12-23T10:00:00", "2026-12-23T10:00:30"))
        assertEquals("5 min ago", ago("2026-12-23T10:00", "2026-12-23T10:05"))
        assertEquals("1 hour ago", ago("2026-12-23T10:00", "2026-12-23T11:59"))
        assertEquals("9 hours ago", ago("2026-12-23T08:00", "2026-12-23T17:00"))
        assertEquals("3 days ago", ago("2026-12-20T23:00", "2026-12-23T01:00"))
        assertEquals("2 weeks ago", ago("2026-12-08T10:00", "2026-12-23T10:00"))
        assertEquals("3 months ago", ago("2026-09-20T10:00", "2026-12-23T10:00"))
    }

    @Test fun lateLastNightIsStillHoursUntilMorning() {
        assertEquals("2 hours ago", ago("2026-12-22T23:00", "2026-12-23T01:00"))
        assertEquals("yesterday", ago("2026-12-22T23:00", "2026-12-23T07:00"))
    }
}
