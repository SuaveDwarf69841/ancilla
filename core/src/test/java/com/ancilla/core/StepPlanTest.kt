package com.ancilla.core

import com.ancilla.core.CoreDb.Goal
import com.ancilla.core.StepPlan.DayKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

class StepPlanTest {
    private val zone = ZoneId.of("Australia/Perth")
    private val today = LocalDate.of(2027, 1, 13) // a Wednesday
    private fun ms(d: LocalDate, h: Int = 17, m: Int = 0) = d.atTime(h, m).atZone(zone).toInstant().toEpochMilli()

    private val stone = Goal(1, null, "year", "Cut and set my first faceted stone")
    private val practice = Goal(2, 1, "month", "Finish three practice cabochons")
    private val sort = Goal(3, 2, "day", "Sort the rough into cut and keep", minutes = 10)
    private val dop = Goal(4, 2, "week", "Dop and preform the jasper blank")
    private val market = Goal(5, null, "year", "Sell at three new markets")
    private val ring = Goal(6, 5, "week", "Ring the market organiser")
    private val ladder = listOf(stone, practice, sort, dop, market, ring)

    private fun plan(all: List<Goal>, day: LocalDate = today, kind: DayKind = DayKind()) = StepPlan.after(all, StepPlan.plan(all, day, kind, zone))
    private fun on(all: List<Goal>, day: LocalDate = today) = StepPlan.on(all, day).map { it.id }
    private fun List<Goal>.with(id: Long, change: (Goal) -> Goal) = map { if (it.id == id) change(it) else it }

    /** [perDay] steps finished on each of [days], as history. */
    private fun done(days: List<LocalDate>, perDay: Int = 1, h: Int = 17) =
        days.flatMapIndexed { i, d -> (0 until perDay).map { Goal(1000L + i * 10 + it, null, "day", "done", "done", doneAt = ms(d, h, it)) } }

    @Test fun `a goal offers its first step, and a day starts with one`() {
        assertEquals(listOf(3L), on(plan(ladder)))
        assertEquals(listOf(3L, 6L), StepPlan.waiting(ladder, emptyList(), zone).map { it.id })
    }

    @Test fun `the goal that has waited longest goes first`() {
        val worked = ladder.with(3) { it.copy(status = "done", doneAt = ms(today.minusDays(1))) }
        assertEquals(listOf(6L), on(plan(worked)))
    }

    @Test fun `a missed step moves on once, however long you were away`() {
        val left = ladder.with(3) { it.copy(day = today.minusDays(9)) }
        val now = plan(left)
        assertEquals(listOf(3L), on(now))
        assertEquals(1, now.first { it.id == 3L }.moved)
    }

    @Test fun `missed steps never pile up`() {
        var all = ladder + (10L..17L).map { Goal(it, null, "day", "Job $it", day = today.minusDays(1)) }
        for (d in 0L..6L) { all = plan(all, today.plusDays(d)); assertTrue("day $d has ${on(all, today.plusDays(d))}", on(all, today.plusDays(d)).size <= StepPlan.MOST) }
        assertEquals("nothing is lost", 6 + 8, all.count { it.status == "open" })
    }

    @Test fun `a step that keeps moving on is asked about, not planned again`() {
        var all = ladder.with(3) { it.copy(day = today) }
        for (d in 1L..3L) all = plan(all, today.plusDays(d))
        val day = today.plusDays(3)
        assertEquals(listOf(3L), StepPlan.stuck(all).map { it.id })
        assertEquals("the other goal gets its turn", listOf(6L), on(all, day))
        assertFalse("later steps of the stuck goal don't jump ahead", 4L in StepPlan.waiting(all, emptyList(), zone).map { it.id })
    }

    @Test fun `a smaller step comes first and the bigger one returns after it`() {
        val small = ladder.with(3) { it.copy(day = null) } + Goal(7, 3, "day", "Get the tray out", day = today)
        assertEquals(listOf(7L), on(small))
        assertEquals(3L, StepPlan.Tree(small.filter { it.status == "open" && it.id != 7L }).next(stone)?.id)
    }

    @Test fun `a chosen day is kept, and the goal waits for it`() {
        val all = ladder.with(3) { it.copy(day = today.plusDays(2)) }
        assertEquals(listOf(6L), on(plan(all)))
        assertEquals(listOf(3L), on(plan(all, today.plusDays(2)), today.plusDays(2)))
    }

    @Test fun `field trips and low rest make the day lighter`() {
        val mine = Goal(8, null, "day", "Pay the rego", day = today.minusDays(1))
        val busy = done((1L..10L).map { today.minusDays(it) }, perDay = 2)
        assertEquals(emptyList<Long>(), on(plan(ladder, kind = DayKind(trip = true))))
        assertEquals("what you wrote for yourself still comes along", listOf(8L), on(plan(ladder + mine, kind = DayKind(trip = true))))
        assertEquals(2, on(plan(ladder + busy)).size)
        assertEquals(1, on(plan(ladder + busy, kind = DayKind(rest = 30))).size)
        assertEquals(listOf(3L), on(plan(ladder.with(3) { it.copy(day = today) }, kind = DayKind(trip = true))))
    }

    @Test fun `weekdays that never work are left free once there is a month to go on`() {
        val month = (1L..42L).map { today.minusDays(it) }.filter { it.dayOfWeek != DayOfWeek.WEDNESDAY && it.toEpochDay() % 2 == 0L }
        val h = StepPlan.finished(done(month), zone)
        assertEquals(setOf(DayOfWeek.WEDNESDAY), StepPlan.offDays(h, today))
        assertEquals(emptyList<Long>(), on(plan(ladder + done(month))))
        assertEquals("a week of good days says nothing yet", emptySet<DayOfWeek>(), StepPlan.offDays(StepPlan.finished(done((1L..5L).map { today.minusDays(it) }), zone), today))
    }

    @Test fun `a day holds what you usually finish`() {
        fun room(perDay: Int, days: Long) = StepPlan.room(StepPlan.finished(done((1L..days).map { today.minusDays(it) }, perDay), zone), today)
        assertEquals(1, room(2, 4)); assertEquals(2, room(2, 5)); assertEquals(3, room(6, 10))
    }

    @Test fun `the usual time, and only when there is one`() {
        fun at(vararg h: Int) = h.mapIndexed { i, x -> today.minusDays(i + 1L).atTime(x, 10) }
        assertEquals(LocalTime.of(17, 0), StepPlan.usualTime(at(16, 17, 17, 17, 18, 17), today))
        assertNull(StepPlan.usualTime(at(7, 21, 9, 18, 12, 22), today))
        assertNull(StepPlan.usualTime(at(17, 17, 17), today))
        assertEquals("5 pm", StepPlan.clock(LocalTime.of(17, 0))); assertEquals("5:30 pm", StepPlan.clock(LocalTime.of(17, 30)))
    }

    @Test fun `a late night belongs to the day before`() {
        assertEquals(today, StepPlan.dayOf(LocalDateTime.of(2027, 1, 14, 2, 30)))
        assertEquals(today.plusDays(1), StepPlan.dayOf(LocalDateTime.of(2027, 1, 14, 5, 0)))
    }

    @Test fun `days in words, both ways`() {
        assertEquals("sort the rough", StepPlan.soft("Sort the rough")); assertEquals("ATO form", StepPlan.soft("ATO form"))
        assertEquals("Today", StepPlan.dayWord(today, today)); assertEquals("Friday", StepPlan.dayWord(today.plusDays(2), today))
        assertEquals("20 January", StepPlan.dayWord(today.plusDays(7), today)); assertEquals("tomorrow", StepPlan.dayPhrase(today.plusDays(1), today))
        assertEquals(today.plusDays(1) to true, StepPlan.dayFrom("on Thursday", today)); assertEquals(today.plusDays(7) to true, StepPlan.dayFrom("wednesday", today))
        assertEquals(null to true, StepPlan.dayFrom("later", today)); assertEquals(today.plusDays(3) to true, StepPlan.dayFrom("the weekend".removePrefix("the "), today))
        assertEquals(null to false, StepPlan.dayFrom("blue", today)); assertEquals(null to false, StepPlan.dayFrom("2020-01-01", today))
        assertEquals(StepPlan.choices(emptyList(), today).map { it.label }, listOf("Tomorrow", "Saturday", "In a week"))
    }

    @Test fun `a model's plan is read whatever marks it wears`() {
        val d = StepPlan.parse("""
            Here's a plan:
            **MONTH:** Finish three practice cabochons
            MONTH: Facet one quartz in the club workshop.
            - WEEK: Order a dop wax stick | 15
            WEEK 2: Dop the jasper blank (30 min)
            3. WEEK: Read for 20 minutes
            WEEK: One too many | 5
            TODAY: "Clear the bench" | 45
            TODAY: another
        """, stone.title)
        assertEquals(listOf("Finish three practice cabochons", "Facet one quartz in the club workshop"), d.milestones)
        assertEquals(listOf("Order a dop wax stick" to 15, "Dop the jasper blank" to 30, "Read for 20 minutes" to 0), d.steps.map { it.title to it.minutes })
        assertEquals("Clear the bench" to 10, d.first?.let { it.title to it.minutes })
        assertTrue(StepPlan.parse("MONTH: …\nWEEK: … | 30\nTODAY: ${stone.title}", stone.title).empty)
        assertTrue(StepPlan.parse("I can't help with that.", stone.title).empty)
    }

    @Test fun `steps are found by what was said`() {
        fun hit(s: String) = StepPlan.match(ladder, s).map { it.id }
        assertEquals(listOf(3L), hit("sorting the rough")); assertEquals(listOf(6L), hit("ring the market organiser"))
        assertEquals("a goal is never ticked by name", emptyList<Long>(), hit("sell at three new markets"))
        assertEquals(emptyList<Long>(), hit("wash the car"))
        assertEquals(listOf(4L), hit("dopping the jasper"))
    }

    @Test fun `Talk gets each goal with the step that comes next`() {
        val all = ladder.with(3) { it.copy(day = today) } + Goal(7, null, "day", "Ring the dentist.", day = today.plusDays(1))
        assertEquals(listOf("1 step for today: Sort the rough into cut and keep.",
            "Goal for this year: Cut and set my first faceted stone. Next step: Sort the rough into cut and keep (today).",
            "Goal for this year: Sell at three new markets. Next step: Ring the market organiser.",
            "Other steps: Ring the dentist (tomorrow)."), StepPlan.facts(all, StepPlan.on(all, today), emptyList(), today))
        assertEquals(listOf("What's next for their goal \"Sell at three new markets\": Ring the market organiser."), StepPlan.named(all, "what's next for selling at the markets?", today))
        assertEquals(emptyList<String>(), StepPlan.named(all, "how did I sleep?", today))
        assertEquals("said outright", listOf("Goals: none set."), StepPlan.facts(emptyList(), emptyList(), emptyList(), today))
        assertEquals(listOf("Steps for today: none.", "Goal for life: Learn to weld. It has no next step yet."), StepPlan.facts(listOf(Goal(1, null, "life", "Learn to weld")), emptyList(), emptyList(), today))
    }

    @Test fun `the briefing leads with the step and what it's for`() {
        val all = ladder.with(3) { it.copy(day = today) }
        assertEquals(listOf("Today's step is \"Sort the rough into cut and keep\", about 10 minutes, toward \"Finish three practice cabochons\"."),
            Goals.lines(all, "morning", today, today, DayKind(rest = 80)))
        assertTrue(Goals.lines(all, "morning", today, today, DayKind(rest = 20))[0].endsWith("Ten minutes of it is plenty on a day like this."))
        assertEquals("a morning drafted the night before sees tomorrow", 1, Goals.lines(all, "morning", today.plusDays(1), today, DayKind()).size)
        assertTrue(Goals.lines(all, "evening", today, today, DayKind()).single().startsWith("Still open: \"Sort the rough"))
        assertEquals("\"Learn to weld\" has no next step yet. What could be done in ten minutes?",
            Goals.lines(listOf(Goal(1, null, "year", "Learn to weld")), "morning", today, today, DayKind()).single())
        assertEquals(emptyList<String>(), Goals.lines(emptyList(), "morning", today, today, DayKind()))
    }

    @Test fun `Sunday says what moved, without a score`() {
        val now = System.currentTimeMillis()
        val all = ladder.with(3) { it.copy(status = "done", doneAt = now - 86_400_000L) }
        assertEquals(listOf("\"Cut and set my first faceted stone\": 1 step done, next is \"Dop and preform the jasper blank\".",
            "\"Sell at three new markets\": a quiet week, next is \"Ring the market organiser\"."), Goals.lines(all, "review", LocalDate.now(), LocalDate.now(), DayKind()))
    }
}
