package com.ancilla.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class MomentTest {
    private val now = LocalDateTime.of(2026, 12, 23, 12, 40) // a Wednesday
    private val today = now.toLocalDate()

    @Test fun `how long`() {
        val want = mapOf(
            "10 minutes" to 600, "for ten minutes" to 600, "half an hour" to 1800, "an hour and a half" to 5400, "1.5 hours" to 5400, "one and a half hours" to 5400,
            "2 hours 15 min" to 8100, "45 seconds" to 45, "a 45 second timer" to 45, "a minute" to 60, "90 min" to 5400, "1h 20m" to 4800, "twenty-five minutes" to 1500,
            "a quarter of an hour" to 900, "three quarters of an hour" to 2700, "a couple of hours" to 7200, "ran 5k in 28 mins" to 1680,
        )
        for ((said, s) in want) assertEquals(said, s, Moment.seconds(said))
        for (said in listOf("set a timer", "at 5", "a glass of water", "I feel ten times better")) assertNull(said, Moment.seconds(said))
        assertEquals("1 hour 30 minutes", Moment.long(5400)); assertEquals("45 seconds", Moment.long(45)); assertEquals("1 minute", Moment.long(60))
    }

    @Test fun `how much water`() {
        val want = mapOf("two glasses of water" to 2.0, "a glass of water" to 1.0, "another glass" to 1.0, "500ml" to 2.0, "a 600 ml bottle" to 2.4, "a litre of water" to 4.0, "half a litre" to 2.0, "a couple of glasses" to 2.0)
        for ((said, n) in want) assertEquals(said, n, Moment.glasses(said)!!, 0.001)
        assertNull(Moment.glasses("drank some water"))
    }

    @Test fun `numbers they said`() {
        assertEquals(setOf(12.0, 11.0, 9.0), Moment.numbers("push ups, 12, 11 and nine"))
        assertEquals(setOf(25.0), Moment.numbers("twenty five"))
        assertEquals(emptySet<Double>(), Moment.numbers("someone and often"))
    }

    @Test fun `which day`() {
        val want = mapOf(
            "tomorrow" to 24, "on Saturday" to 26, "wednesday" to 30, "the day after tomorrow" to 25, "in 3 days" to 26, "in a week" to 30, "26 December" to 26,
            "Dec 27" to 27, "28/12" to 28, "2026-12-29" to 29, "tonight" to 23, "boxing day" to 26,
        )
        for ((said, d) in want) assertEquals(said, LocalDate.of(2026, 12, d), Moment.date(said, today))
        assertEquals(LocalDate.of(2027, 1, 4), Moment.date("4 January", today))
        assertEquals(LocalDate.of(2027, 3, 28), Moment.date("easter", today))
        assertNull(Moment.date("soon", today))
    }

    @Test fun `days named in a question are worked out for the model`() {
        assertEquals(listOf("Christmas Day is Friday 25 December, in 2 days."), Moment.mentioned("how long until Christmas?", today))
        assertEquals(listOf("Saturday: that's Saturday 26 December, in 3 days."), Moment.mentioned("what's on Saturday?", today))
        assertEquals(emptyList<String>(), Moment.mentioned("what did I do on Saturday?", today))
        assertEquals(emptyList<String>(), Moment.mentioned("what's an agate?", today))
    }

    @Test fun `when a reminder goes off`() {
        fun due(at: String, day: String, said: String) = Moment.due(at, day, said, now)
        assertEquals(LocalDateTime.of(2026, 12, 23, 17, 0), due("17:00", "today", "remind me at 5 to call"))
        assertEquals("no am or pm: the next 5 o'clock to come", LocalDateTime.of(2026, 12, 23, 17, 0), due("05:00", "", "remind me at 5 to call"))
        assertEquals(LocalDateTime.of(2026, 12, 24, 1, 0), due("01:00", "", "at 1am"))
        assertEquals("the day comes from their words, not the model's", LocalDateTime.of(2026, 12, 25, 9, 0), due("09:00", "today", "remind me friday at 9am"))
        assertEquals(LocalDateTime.of(2026, 12, 24, 9, 0), due("9:00", "", "at 9 in the morning"))
        assertNull(due("later", "", "remind me later"))
    }

    @Test fun `said back plainly`() {
        assertEquals("Now: Wednesday 23 December 2026, 12:40 pm.", Moment.now(now))
        assertEquals("at 5:00 pm today", Moment.at(now.withHour(17).withMinute(0), today))
        assertEquals("at 9:00 am tomorrow", Moment.at(now.plusDays(1).withHour(9).withMinute(0), today))
    }
}
